"""
Tools the agent can call. Each tool = a JSON schema (what Claude sees) + a Python
function (what actually runs). Every call is written to the audit log.

Phase 1 tools: get_price, get_candles, compute_indicators, calc_position_size.
Phase 2 adds:  create_alert, list_alerts.
Phase 3 adds:  journal_add, journal_stats.
Phase 4 adds:  get_account, get_positions (read-only).
Later phases add journal, account/positions and order tools.

The tool list (and system prompt) must stay the same for the whole life of a
conversation - changing them mid-chat makes Claude reject the earlier reasoning it
saved. So each phase adds a new AGENT_VERSION; a conversation remembers the
version it started with.
"""
from __future__ import annotations

import json
from dataclasses import dataclass
from typing import Any, Callable

from .. import alerts, audit, indicators, journal, risk, risk_monitor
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

# Strict mode: Claude's tool inputs always match these schemas exactly.
for _t in TOOL_DEFINITIONS + ALERT_TOOLS + JOURNAL_TOOLS + ACCOUNT_TOOLS:
    _t["strict"] = True

# Each version = (tools, system prompt). Never edit an existing version.
from .prompts import SYSTEM_PROMPT_V1, SYSTEM_PROMPT_V2, SYSTEM_PROMPT_V3, SYSTEM_PROMPT_V4  # noqa: E402

AGENT_VERSIONS: dict[int, tuple[list[dict], str]] = {
    1: (TOOL_DEFINITIONS, SYSTEM_PROMPT_V1),
    2: (TOOL_DEFINITIONS + ALERT_TOOLS, SYSTEM_PROMPT_V2),
    3: (TOOL_DEFINITIONS + ALERT_TOOLS + JOURNAL_TOOLS, SYSTEM_PROMPT_V3),
    4: (TOOL_DEFINITIONS + ALERT_TOOLS + JOURNAL_TOOLS + ACCOUNT_TOOLS, SYSTEM_PROMPT_V4),
}
CURRENT_AGENT_VERSION = 4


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
        return float(v)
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
    return {"symbol": symbol, "timeframe": tf, "columns": ["time", "open", "high", "low", "close"],
            "candles": rows, "source": ctx.source}


def t_compute_indicators(ctx: ToolContext, inp: dict) -> dict:
    tf = normalize_timeframe(inp["timeframe"])
    spec = ctx.provider.symbol_spec(inp["symbol"])
    df = ctx.provider.get_candles(spec.symbol, tf, 300)
    return {"symbol": spec.symbol, "timeframe": tf, **indicators.compute_all(df, spec.digits),
            "source": ctx.source}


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


def t_list_alerts(ctx: ToolContext, inp: dict) -> dict:
    data = alerts.list_alerts(ctx.db)
    slim = lambda a: {k: a[k] for k in ("id", "description", "note", "created_at",  # noqa: E731
                                        "triggered_at", "trigger_value", "last_error") if a.get(k)}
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


TOOL_FUNCTIONS: dict[str, Callable[[ToolContext, dict], dict]] = {
    "get_price": t_get_price,
    "get_candles": t_get_candles,
    "compute_indicators": t_compute_indicators,
    "calc_position_size": t_calc_position_size,
    "create_alert": t_create_alert,
    "list_alerts": t_list_alerts,
    "journal_add": t_journal_add,
    "journal_stats": t_journal_stats,
    "get_account": t_get_account,
    "get_positions": t_get_positions,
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
    except (MarketDataError, ToolInputError, risk.RiskError, alerts.AlertError, journal.JournalError, ValueError, KeyError) as e:
        output, ok = {"error": str(e)}, False
    except Exception as e:  # unexpected: report it to the model instead of crashing the chat
        output, ok = {"error": f"Internal error in {name}: {type(e).__name__}: {e}"}, False
    audit.log(ctx.db, "tool_call", name, inp, output, ok, ctx.conversation_id)
    return json.dumps(output, ensure_ascii=False, default=str), not ok
