"""
Tools the agent can call. Each tool = a JSON schema (what Claude sees) + a Python
function (what actually runs). Every call is written to the audit log.

Phase 1 tools: get_price, get_candles, compute_indicators, calc_position_size.
Phase 2 adds:  create_alert, list_alerts.
Phase 3 adds:  journal_add, journal_stats.
Phase 4 adds:  get_account, get_positions (read-only).
Phase 5 adds:  propose_order (creates a ticket - only the USER can confirm it in the app),
               execute_order (reports a ticket's status; it cannot execute).
Version 6 adds: scan_market (several symbols in one call).
Later phases add journal, account/positions and order tools.

The tool list (and system prompt) must stay the same for the whole life of a
conversation - changing them mid-chat makes Claude reject the earlier reasoning it
saved. So each phase adds a new AGENT_VERSION; a conversation remembers the
version it started with.
"""
from __future__ import annotations

import math

import json
from dataclasses import dataclass
from typing import Any, Callable

from .. import alerts, audit, execution, indicators, journal, risk, risk_monitor
from ..market.trader import make_trader
from ..config import Settings
from ..db import Database
from ..market import MarketDataError, MarketDataProvider, TIMEFRAMES, normalize_timeframe

TF_ENUM = list(TIMEFRAMES)


@dataclass
class ToolContext:
    db: Database
    provider: MarketDataProvider
    settings: Settings
    conversation_id: int | None = None

    @property
    def source(self) -> str:
        return "MOCK" if self.provider.is_mock else self.provider.name.upper()


class ToolInputError(ValueError):
    pass


def _schema(props: dict, required: list[str]) -> dict:
    return {"type": "object", "properties": props, "required": required, "additionalProperties": False}


_SYMBOL = {"type": "string", "description": "Symbol, e.g. XAUUSD, EURUSD, BTCUSD, US500. Common names like 'gold' also work."}
_TF = {"type": "string", "enum": TF_ENUM, "description": "Candle timeframe."}

TOOL_DEFINITIONS: list[dict] = [
    {
        "name": "get_price",
        "description": "Current bid/ask/spread for one symbol from the market data source. "
                       "Use this for any 'what is the price' question and before proposing entries.",
        "input_schema": _schema({"symbol": _SYMBOL}, ["symbol"]),
    },
    {
        "name": "get_candles",
        "description": "Recent OHLC candles (oldest first) for price-action context such as recent "
                       "swings or candle patterns. Returns at most 100 candles. For indicators use "
                       "compute_indicators instead.",
        "input_schema": _schema({
            "symbol": _SYMBOL, "timeframe": _TF,
            "count": {"type": "integer", "description": "Number of candles, 10 to 100."},
        }, ["symbol", "timeframe", "count"]),
    },
    {
        "name": "compute_indicators",
        "description": "Computes, in code, from ~300 candles: trend label from EMA alignment, "
                       "EMA20/50/200, RSI14, MACD(12,26,9), ATR14, 50-bar range, and nearest "
                       "support/resistance levels (clustered swing points, with touch counts). "
                       "Call once per timeframe you analyse.",
        "input_schema": _schema({"symbol": _SYMBOL, "timeframe": _TF}, ["symbol", "timeframe"]),
    },
    {
        "name": "calc_position_size",
        "description": "Lot size from account balance, risk % and stop-loss distance, using the "
                       "broker's contract specs. Enforces the user's maximum risk per trade. "
                       "Leave out balance and risk_percent to use the user's saved defaults. "
                       "Include take_profit to also get risk:reward.",
        "input_schema": _schema({
            "symbol": _SYMBOL,
            "entry": {"type": "number", "description": "Planned entry price."},
            "stop_loss": {"type": "number", "description": "Stop-loss price."},
            "take_profit": {"type": "number", "description": "Optional take-profit price."},
            "risk_percent": {"type": "number", "description": "Optional % of balance to risk."},
            "balance": {"type": "number", "description": "Optional account balance."},
        }, ["symbol", "entry", "stop_loss"]),
    },
]
ALERT_TOOLS: list[dict] = [
    {
        "name": "create_alert",
        "description": "Create an alert that notifies the user's phone when a condition becomes "
                       "true. Fields by kind - price: level. rsi: timeframe, op, value. "
                       "macd_cross: timeframe, direction. ema_cross: timeframe, direction, fast, "
                       "slow (defaults 20/50). price_vs_ema: timeframe, op, period (default 200). "
                       "Only create alerts the user asked for or agreed to.",
        "input_schema": _schema({
            "symbol": _SYMBOL,
            "kind": {"type": "string", "enum": list(alerts.KINDS)},
            "level": {"type": "number", "description": "price: the price level to watch."},
            "timeframe": {**_TF, "description": "Indicator alerts: candle timeframe (default H1)."},
            "op": {"type": "string", "enum": ["above", "below"],
                   "description": "rsi / price_vs_ema: above or below. Optional for price (auto-detected)."},
            "value": {"type": "number", "description": "rsi: threshold, e.g. 70 or 30."},
            "direction": {"type": "string", "enum": ["bullish", "bearish"],
                          "description": "macd_cross / ema_cross."},
            "period": {"type": "integer", "description": "price_vs_ema: EMA period."},
            "fast": {"type": "integer", "description": "ema_cross: fast EMA period."},
            "slow": {"type": "integer", "description": "ema_cross: slow EMA period."},
            "note": {"type": "string", "description": "Short reminder shown in the notification."},
        }, ["symbol", "kind"]),
    },
    {
        "name": "list_alerts",
        "description": "The user's active alerts and the most recently triggered ones.",
        "input_schema": _schema({}, []),
    },
]

# Version 7: the agent can also delete alerts (old ones that never fired, duplicates, ...).
ALERT_MANAGE_TOOLS: list[dict] = [
    {
        "name": "delete_alerts",
        "description": "Delete alerts by id (active or already triggered). Get the ids from "
                       "list_alerts first. Only delete alerts the user asked to remove or agreed "
                       "to remove; this cannot be undone.",
        "input_schema": _schema({
            "alert_ids": {"type": "array", "items": {"type": "integer"},
                          "description": "Ids of the alerts to delete."},
        }, ["alert_ids"]),
    },
]

JOURNAL_TOOLS: list[dict] = [
    {
        "name": "journal_add",
        "description": "Log a trade in the user's trade journal. Call ONLY after the user confirmed "
                       "the details. Leave exit_price out for a trade that is still open. Times are "
                       "'YYYY-MM-DD HH:MM' (default: now).",
        "input_schema": _schema({
            "symbol": _SYMBOL,
            "direction": {"type": "string", "enum": ["buy", "sell"]},
            "entry": {"type": "number"},
            "stop_loss": {"type": "number", "description": "Needed to compute R."},
            "take_profit": {"type": "number"},
            "exit_price": {"type": "number", "description": "Omit if the trade is still open."},
            "lots": {"type": "number"},
            "setup": {"type": "string", "description": "Setup name from the user's list."},
            "notes": {"type": "string"},
            "opened_at": {"type": "string"},
            "closed_at": {"type": "string"},
            "pnl_money": {"type": "number", "description": "Real P&L incl. costs, if the user gave it."},
        }, ["symbol", "direction", "entry"]),
    },
    {
        "name": "journal_stats",
        "description": "The user's journal statistics, computed in code: win rate, average and total R, "
                       "P&L, profit factor, max drawdown, losing streak, results by setup, symbol, "
                       "weekday and hour.",
        "input_schema": _schema({"period": {"type": "string", "enum": list(journal.PERIODS)}}, ["period"]),
    },
]

ACCOUNT_TOOLS: list[dict] = [
    {
        "name": "get_account",
        "description": "The user's MT5 trading account (read-only): balance, equity, margin, free margin, "
                       "margin level, leverage, demo or real, and today's result vs the daily loss limit.",
        "input_schema": _schema({}, []),
    },
    {
        "name": "get_positions",
        "description": "Open positions (read-only) with live P&L, stop-loss, risk in money and % of balance, "
                       "net exposure per symbol, total open risk, and warnings against the user's limits.",
        "input_schema": _schema({}, []),
    },
]

ORDER_TOOLS: list[dict] = [
    {
        "name": "propose_order",
        "description": "Create a MARKET order ticket for the user to review. It does NOT trade: the user "
                       "must tap Confirm in the app. All hard limits are checked in code; the result says "
                       "'proposed' or 'rejected' with the failed checks. stop_loss is required. Give volume "
                       "OR risk_percent (default: the user's default risk). Only when the user asked to trade.",
        "input_schema": _schema({
            "symbol": _SYMBOL,
            "direction": {"type": "string", "enum": ["buy", "sell"]},
            "stop_loss": {"type": "number"},
            "take_profit": {"type": "number"},
            "volume": {"type": "number", "description": "Lots, only if the user specified them."},
            "risk_percent": {"type": "number", "description": "% of balance to risk (capped by the limit)."},
            "reason": {"type": "string", "description": "One line: the setup / why."},
        }, ["symbol", "direction", "stop_loss"]),
    },
    {
        "name": "execute_order",
        "description": "Report the status of an order ticket (proposed / executed / rejected / cancelled / "
                       "expired / failed). It CANNOT execute: only the user's tap on Confirm in the app does.",
        "input_schema": _schema({"ticket_id": {"type": "integer"}}, ["ticket_id"]),
    },
]

SCAN_TOOLS: list[dict] = [
    {
        "name": "scan_market",
        "description": "Quick overview of several symbols in ONE call: price, trend, RSI, ATR %, "
                       "distance to the nearest support/resistance (in ATRs), and any data warning. "
                       "Default symbols: the user's allowed trading list plus their open positions. "
                       "Max 12 symbols. Use it for 'what looks good?' questions, then go deeper with "
                       "compute_indicators.",
        "input_schema": _schema({
            "symbols": {"type": "array", "items": {"type": "string"},
                        "description": "Symbols to scan (optional)."},
            "timeframe": {**_TF, "description": "Timeframe for the scan (default H1)."},
        }, []),
    },
]

# Strict mode: Claude's tool inputs always match these schemas exactly.
# The API allows at most 24 OPTIONAL parameters across all strict tools in one request,
# so the order tools are not strict - execution.py validates every order input in code.
STRICT_OPTIONAL_LIMIT = 24
for _t in TOOL_DEFINITIONS + ALERT_TOOLS + ALERT_MANAGE_TOOLS + JOURNAL_TOOLS + ACCOUNT_TOOLS:
    _t["strict"] = True

# Each version = (tools, system prompt). Never edit an existing version.
from .prompts import (SYSTEM_PROMPT_V1, SYSTEM_PROMPT_V2, SYSTEM_PROMPT_V3,  # noqa: E402
                      SYSTEM_PROMPT_V4, SYSTEM_PROMPT_V5, SYSTEM_PROMPT_V6, SYSTEM_PROMPT_V7)

AGENT_VERSIONS: dict[int, tuple[list[dict], str]] = {
    1: (TOOL_DEFINITIONS, SYSTEM_PROMPT_V1),
    2: (TOOL_DEFINITIONS + ALERT_TOOLS, SYSTEM_PROMPT_V2),
    3: (TOOL_DEFINITIONS + ALERT_TOOLS + JOURNAL_TOOLS, SYSTEM_PROMPT_V3),
    4: (TOOL_DEFINITIONS + ALERT_TOOLS + JOURNAL_TOOLS + ACCOUNT_TOOLS, SYSTEM_PROMPT_V4),
    5: (TOOL_DEFINITIONS + ALERT_TOOLS + JOURNAL_TOOLS + ACCOUNT_TOOLS + ORDER_TOOLS, SYSTEM_PROMPT_V5),
    6: (TOOL_DEFINITIONS + ALERT_TOOLS + JOURNAL_TOOLS + ACCOUNT_TOOLS + ORDER_TOOLS + SCAN_TOOLS,
        SYSTEM_PROMPT_V6),
    7: (TOOL_DEFINITIONS + ALERT_TOOLS + ALERT_MANAGE_TOOLS + JOURNAL_TOOLS + ACCOUNT_TOOLS
        + ORDER_TOOLS + SCAN_TOOLS, SYSTEM_PROMPT_V7),
}
CURRENT_AGENT_VERSION = 7


# --- risk defaults (editable in Settings) ------------------------------------------
def account_balance(provider) -> float | None:
    """Real balance from MT5 when connected, else None."""
    if not getattr(provider, "supports_account", False):
        return None
    try:
        return float(provider.account_info()["balance"])
    except Exception:
        return None


def risk_settings(db: Database, settings: Settings) -> dict:
    return {
        "balance": float(db.get_setting("paper_balance", settings.paper_balance)),
        "default_risk_percent": float(db.get_setting("default_risk_percent", 1.0)),
        "max_risk_percent": float(db.get_setting("max_risk_percent", 2.0)),
    }


# --- implementations ----------------------------------------------------------------
def _num(inp: dict, key: str, required: bool = True) -> float | None:
    v = inp.get(key)
    if v is None:
        if required:
            raise ToolInputError(f"'{key}' is required")
        return None
    try:
        x = float(v)
        if not math.isfinite(x):  # 'nan' / 'inf' parse as floats but are not numbers
            raise ToolInputError(f"'{key}' must be a number")
        return x
    except (TypeError, ValueError):
        raise ToolInputError(f"'{key}' must be a number") from None


def t_get_price(ctx: ToolContext, inp: dict) -> dict:
    return {**ctx.provider.get_price(inp["symbol"]), "source": ctx.source}


def t_get_candles(ctx: ToolContext, inp: dict) -> dict:
    tf = normalize_timeframe(inp["timeframe"])
    count = int(max(10, min(int(inp.get("count", 50)), 100)))
    df = ctx.provider.get_candles(inp["symbol"], tf, count)
    symbol = ctx.provider.resolve_symbol(inp["symbol"])
    rows = [[t.strftime("%Y-%m-%d %H:%M"), o, h, l, c]
            for t, o, h, l, c in zip(df["time"], df["open"], df["high"], df["low"], df["close"])]
    out = {"symbol": symbol, "timeframe": tf, "columns": ["time", "open", "high", "low", "close"],
           "candles": rows, "source": ctx.source}
    if df.attrs.get("warning"):
        out["warning"] = df.attrs["warning"]
    return out


def t_compute_indicators(ctx: ToolContext, inp: dict) -> dict:
    tf = normalize_timeframe(inp["timeframe"])
    spec = ctx.provider.symbol_spec(inp["symbol"])
    df = ctx.provider.get_candles(spec.symbol, tf, 300)
    out = {"symbol": spec.symbol, "timeframe": tf, **indicators.compute_all(df, spec.digits),
           "source": ctx.source}
    if df.attrs.get("warning"):  # the AI must mention it (data rules in the system prompt)
        out["warning"] = df.attrs["warning"]
    return out


def t_calc_position_size(ctx: ToolContext, inp: dict) -> dict:
    rs = risk_settings(ctx.db, ctx.settings)
    spec = ctx.provider.symbol_spec(inp["symbol"])
    entry, sl = _num(inp, "entry"), _num(inp, "stop_loss")
    tp = _num(inp, "take_profit", required=False)
    real = account_balance(ctx.provider)
    balance = _num(inp, "balance", required=False) or real or rs["balance"]
    risk_pct = _num(inp, "risk_percent", required=False) or rs["default_risk_percent"]
    result = risk.position_size(spec, balance, risk_pct, entry, sl, rs["max_risk_percent"])
    if tp is not None:
        if (result["direction"] == "buy" and tp <= entry) or (result["direction"] == "sell" and tp >= entry):
            result["warnings"].append("Take-profit is on the wrong side of the entry for this direction.")
        result["take_profit"] = tp
        result["risk_reward"] = risk.risk_reward(entry, sl, tp)
    result["balance_source"] = ("user input" if inp.get("balance") else
                                "MT5 account balance" if real else "paper balance from Settings")
    result["max_risk_percent_limit"] = rs["max_risk_percent"]
    result["source"] = ctx.source
    return result


def t_create_alert(ctx: ToolContext, inp: dict) -> dict:
    params = {k: v for k, v in inp.items() if k not in ("symbol", "kind", "note")}
    a = alerts.create(ctx.db, ctx.provider, inp["symbol"], inp["kind"], params,
                      note=inp.get("note", ""), created_by="agent")
    return {"created": True, "id": a["id"], "watches": a["description"], "current": a["current"],
            "warning": a["warning"] or None, "source": ctx.source}


MAX_DELETE = 50


def t_delete_alerts(ctx: ToolContext, inp: dict) -> dict:
    ids = list(dict.fromkeys(inp.get("alert_ids") or []))
    if not ids:
        raise ToolInputError("alert_ids is empty - call list_alerts and pass the ids to delete")
    if len(ids) > MAX_DELETE:
        raise ToolInputError(f"At most {MAX_DELETE} alerts per call")
    deleted, not_found = [], []
    for raw in ids:
        if isinstance(raw, bool) or not isinstance(raw, int):
            raise ToolInputError("alert_ids must be whole numbers")
        a = alerts.get(ctx.db, raw)
        if not a:
            not_found.append(raw)
            continue
        alerts.delete(ctx.db, raw, by="agent")
        deleted.append({"id": raw, "was": a["description"], "status": a["status"]})
    return {"deleted": deleted, "not_found": not_found,
            "active_left": len(alerts.list_alerts(ctx.db)["active"])}


def t_list_alerts(ctx: ToolContext, inp: dict) -> dict:
    data = alerts.list_alerts(ctx.db)
    slim = lambda a: {k: a[k] for k in ("id", "description", "note", "created_at",  # noqa: E731
                                        "last_checked", "triggered_at", "trigger_value", "last_error")
                                        if a.get(k)}
    return {"active": [slim(a) for a in data["active"]],
            "recently_triggered": [slim(a) for a in data["triggered"][:10]]}


def t_journal_add(ctx: ToolContext, inp: dict) -> dict:
    t = journal.add(ctx.db, ctx.provider, inp, source="agent")
    return {"logged": True, "id": t["id"], "status": t["status"], "r_multiple": t["r_multiple"],
            "pnl": t["pnl"], "risk_money": t["risk_money"]}


def t_journal_stats(ctx: ToolContext, inp: dict) -> dict:
    s = journal.period_stats(ctx.db, inp.get("period", "all"))
    s.pop("equity_curve", None)
    return s


def t_get_account(ctx: ToolContext, inp: dict) -> dict:
    snap = risk_monitor.snapshot(ctx.db, ctx.provider)
    return {"account": snap["account"], "today": snap["daily"], "open_positions": len(snap["positions"]),
            "open_risk": snap["totals"], "limits": snap["limits"],
            "warnings": [w["text_en"] for w in snap["warnings"]], "source": snap["source"]}


def t_get_positions(ctx: ToolContext, inp: dict) -> dict:
    snap = risk_monitor.snapshot(ctx.db, ctx.provider)
    return {"positions": snap["positions"], "exposure": snap["exposure"], "open_risk": snap["totals"],
            "limits": snap["limits"], "warnings": [w["text_en"] for w in snap["warnings"]],
            "source": snap["source"]}


def _ticket_view(t: dict) -> dict:
    keep = ("id", "status", "symbol", "direction", "volume", "price_ref", "sl", "tp", "risk_money",
            "risk_percent", "rr", "account_type", "expires_at", "result")
    out = {k: t.get(k) for k in keep}
    out["failed_checks"] = [c["detail"] for c in t["checks"] if not c["ok"]]
    return out


def t_propose_order(ctx: ToolContext, inp: dict) -> dict:
    t = execution.propose(ctx.db, ctx.provider, make_trader(ctx.provider), ctx.settings, inp,
                          by="agent", conversation_id=ctx.conversation_id)
    v = _ticket_view(t)
    v["next_step"] = ("The user must review the ticket card in the app and tap Confirm within "
                      f"{ctx.settings.order_ticket_seconds} seconds." if t["status"] == "proposed"
                      else "Rejected by the hard limits - explain the failed checks to the user.")
    return v


def t_execute_order(ctx: ToolContext, inp: dict) -> dict:
    t = execution.get(ctx.db, int(inp["ticket_id"]))
    if not t:
        raise ToolInputError("Ticket not found")
    v = _ticket_view(t)
    if t["status"] == "proposed":
        v["note"] = "Waiting for the user to tap Confirm in the app. You cannot execute it."
    return v


SCAN_MAX = 12


def t_scan_market(ctx: ToolContext, inp: dict) -> dict:
    tf = normalize_timeframe(inp.get("timeframe") or "H1")
    symbols = [str(x) for x in (inp.get("symbols") or []) if str(x).strip()]
    if not symbols:
        symbols = list(execution.allowed_symbols(ctx.db))
        if getattr(ctx.provider, "supports_account", False):
            try:
                symbols += [p["symbol"] for p in ctx.provider.positions()]
            except MarketDataError:
                pass
    seen, rows = set(), []
    for raw in symbols:
        try:
            sym = ctx.provider.resolve_symbol(raw)
        except MarketDataError as e:
            rows.append({"symbol": raw, "error": str(e)})
            continue
        if sym in seen:
            continue
        seen.add(sym)
        if len(seen) > SCAN_MAX:
            break
        try:
            spec = ctx.provider.symbol_spec(sym)
            df = ctx.provider.get_candles(sym, tf, 300)
            ind = indicators.compute_all(df, spec.digits)
            price = ctx.provider.get_price(sym)
            last, atr = ind["last_close"], ind["atr14"] or 0
            sup = ind["levels"]["support"][0]["price"] if ind["levels"]["support"] else None
            res = ind["levels"]["resistance"][0]["price"] if ind["levels"]["resistance"] else None
            row = {"symbol": sym, "bid": price["bid"], "trend": ind["trend"], "rsi14": ind["rsi14"],
                   "rsi_state": ind["rsi_state"], "macd": ind["macd"]["momentum"], "atr_percent": ind["atr_percent"],
                   "nearest_support": sup, "nearest_resistance": res,
                   "support_atr_away": round((last - sup) / atr, 1) if sup and atr else None,
                   "resistance_atr_away": round((res - last) / atr, 1) if res and atr else None}
            note = df.attrs.get("warning") or price.get("note")
            if note:
                row["warning"] = note
            rows.append(row)
        except (MarketDataError, ValueError) as e:
            rows.append({"symbol": sym, "error": str(e)})
    return {"timeframe": tf, "symbols": rows, "source": ctx.source,
            "note": f"Scan limited to {SCAN_MAX} symbols." if len(seen) > SCAN_MAX else None}


TOOL_FUNCTIONS: dict[str, Callable[[ToolContext, dict], dict]] = {
    "get_price": t_get_price,
    "get_candles": t_get_candles,
    "compute_indicators": t_compute_indicators,
    "calc_position_size": t_calc_position_size,
    "create_alert": t_create_alert,
    "list_alerts": t_list_alerts,
    "delete_alerts": t_delete_alerts,
    "journal_add": t_journal_add,
    "journal_stats": t_journal_stats,
    "get_account": t_get_account,
    "get_positions": t_get_positions,
    "propose_order": t_propose_order,
    "execute_order": t_execute_order,
    "scan_market": t_scan_market,
}


def run_tool(ctx: ToolContext, name: str, inp: dict[str, Any]) -> tuple[str, bool]:
    """Run one tool. Returns (JSON text for Claude, is_error). Never raises."""
    fn = TOOL_FUNCTIONS.get(name)
    try:
        if fn is None:
            raise ToolInputError(f"Unknown tool '{name}'")
        if "symbol" in inp and not str(inp["symbol"]).strip():
            raise ToolInputError("'symbol' is empty")
        output = fn(ctx, inp)
        ok = True
    except (MarketDataError, ToolInputError, risk.RiskError, alerts.AlertError, journal.JournalError, execution.ExecutionError, ValueError, KeyError) as e:
        output, ok = {"error": str(e)}, False
    except Exception as e:  # unexpected: report it to the model instead of crashing the chat
        output, ok = {"error": f"Internal error in {name}: {type(e).__name__}: {e}"}, False
    audit.log(ctx.db, "tool_call", name, inp, output, ok, ctx.conversation_id)
    return json.dumps(output, ensure_ascii=False, default=str), not ok
