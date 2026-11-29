"""
Tools the agent can call. Each tool = a JSON schema (what Claude sees) + a Python
function (what actually runs). Every call is written to the audit log.

Phase 1 tools: get_price, get_candles, compute_indicators, calc_position_size.
Later phases add alerts, journal, account/positions and order tools.

The tool list must stay the same for the whole life of a conversation (changing it
mid-chat invalidates Claude's cache and earlier reasoning), so new phases' tools
appear in NEW conversations.
"""
from __future__ import annotations

import json
from dataclasses import dataclass
from typing import Any, Callable

from .. import audit, indicators, risk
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
# Strict mode: Claude's tool inputs always match these schemas exactly.
for _t in TOOL_DEFINITIONS:
    _t["strict"] = True


# --- risk defaults (editable in Settings) ------------------------------------------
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
    balance = _num(inp, "balance", required=False) or rs["balance"]
    risk_pct = _num(inp, "risk_percent", required=False) or rs["default_risk_percent"]
    result = risk.position_size(spec, balance, risk_pct, entry, sl, rs["max_risk_percent"])
    if tp is not None:
        if (result["direction"] == "buy" and tp <= entry) or (result["direction"] == "sell" and tp >= entry):
            result["warnings"].append("Take-profit is on the wrong side of the entry for this direction.")
        result["take_profit"] = tp
        result["risk_reward"] = risk.risk_reward(entry, sl, tp)
    result["balance_source"] = "user input" if inp.get("balance") else "paper balance from Settings"
    result["max_risk_percent_limit"] = rs["max_risk_percent"]
    result["source"] = ctx.source
    return result


TOOL_FUNCTIONS: dict[str, Callable[[ToolContext, dict], dict]] = {
    "get_price": t_get_price,
    "get_candles": t_get_candles,
    "compute_indicators": t_compute_indicators,
    "calc_position_size": t_calc_position_size,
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
    except (MarketDataError, ToolInputError, risk.RiskError, ValueError, KeyError) as e:
        output, ok = {"error": str(e)}, False
    except Exception as e:  # unexpected: report it to the model instead of crashing the chat
        output, ok = {"error": f"Internal error in {name}: {type(e).__name__}: {e}"}, False
    audit.log(ctx.db, "tool_call", name, inp, output, ok, ctx.conversation_id)
    return json.dumps(output, ensure_ascii=False, default=str), not ok
