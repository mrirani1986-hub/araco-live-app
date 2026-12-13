"""
Alerts: watch prices and indicators, notify your phone when a condition becomes true.

Alert kinds:
  price         price reaches a level. Direction (above/below) is worked out from the
                current price when you create it, so "alert me at 2700" just works.
  rsi           RSI(14) goes above / below a value         (e.g. above 70)
  macd_cross    MACD line crosses its signal line          (bullish / bearish)
  ema_cross     fast EMA crosses slow EMA                  (e.g. 20 over 50, bullish)
  price_vs_ema  candle closes above / below an EMA         (e.g. below EMA 200)

How triggering works: every check computes whether the condition is true NOW and
compares with the previous check. The alert fires only on a change from false to
true - a fresh event, not a condition that was already true when you created it.
Indicator alerts use the last CLOSED candle, so a half-formed candle can't trigger
a false alarm. Each alert fires once; you can re-arm it in the Alerts tab.
"""
from __future__ import annotations

import math

import json
import logging
import threading
from dataclasses import dataclass
from typing import Any

import pandas as pd

from . import audit, indicators
from .db import Database
from .market import MarketDataError, MarketDataProvider, normalize_timeframe

log = logging.getLogger("trademate.alerts")

KINDS = ("price", "rsi", "macd_cross", "ema_cross", "price_vs_ema")
MAX_ACTIVE = 100


class AlertError(ValueError):
    pass


@dataclass
class Evaluation:
    state: bool          # is the condition true now?
    value: float         # the number that was checked (price, RSI, ...)
    detail: str          # short human text, e.g. "RSI 71.2"


# --- validation -----------------------------------------------------------------------
def _num(params: dict, key: str, default: Any = None) -> float:
    v = params.get(key, default)
    if v is None:
        raise AlertError(f"'{key}' is required for this alert")
    try:
        x = float(v)
        if not math.isfinite(x):  # 'nan' / 'inf' parse as floats but are not numbers
            raise AlertError(f"'{key}' must be a number")
        return x
    except (TypeError, ValueError):
        raise AlertError(f"'{key}' must be a number") from None


def normalize(kind: str, raw: dict) -> dict:
    """Check the parameters for an alert kind and fill in defaults."""
    if kind not in KINDS:
        raise AlertError(f"Unknown alert kind '{kind}'. Use one of: {', '.join(KINDS)}")
    if kind == "price":
        p = {"level": _num(raw, "level")}
        if raw.get("op") in ("above", "below"):
            p["direction"] = raw["op"]
        return p
    p = {"timeframe": normalize_timeframe(raw.get("timeframe") or "H1")}
    if kind == "rsi":
        p["op"] = raw.get("op") or "above"
        p["value"] = _num(raw, "value")
        if not 0 < p["value"] < 100:
            raise AlertError("RSI value must be between 0 and 100")
    elif kind in ("macd_cross", "ema_cross"):
        p["direction"] = raw.get("direction") or "bullish"
        if p["direction"] not in ("bullish", "bearish"):
            raise AlertError("direction must be bullish or bearish")
        if kind == "ema_cross":
            p["fast"] = int(_num(raw, "fast", 20))
            p["slow"] = int(_num(raw, "slow", 50))
            if not 2 <= p["fast"] < p["slow"] <= 400:
                raise AlertError("EMA periods: fast must be smaller than slow (max 400)")
    elif kind == "price_vs_ema":
        p["op"] = raw.get("op") or "above"
        p["period"] = int(_num(raw, "period", 200))
        if not 2 <= p["period"] <= 400:
            raise AlertError("EMA period must be 2 to 400")
    if p.get("op") not in (None, "above", "below"):
        raise AlertError("op must be above or below")
    return p


AR = {"above": "فوق", "below": "تحت", "bullish": "صاعد", "bearish": "هابط"}


def describe(symbol: str, kind: str, p: dict, lang: str = "en") -> str:
    """Readable alert text. English is stored (and given to the AI); Arabic is for notifications."""
    if lang == "ar":
        w = lambda k: AR.get(p.get(k), p.get(k))  # noqa: E731
        if kind == "price":
            return f"{symbol} السعر {w('direction')} {p['level']}"
        tf = p["timeframe"]
        if kind == "rsi":
            return f"{symbol} {tf} RSI {w('op')} {p['value']:g}"
        if kind == "macd_cross":
            return f"{symbol} {tf} تقاطع MACD {w('direction')}"
        if kind == "ema_cross":
            return f"{symbol} {tf} تقاطع EMA{p['fast']}/EMA{p['slow']} {w('direction')}"
        return f"{symbol} {tf} إغلاق {w('op')} EMA{p['period']}"
    if kind == "price":
        return f"{symbol} price {p['direction']} {p['level']}"
    tf = p["timeframe"]
    if kind == "rsi":
        return f"{symbol} {tf} RSI {p['op']} {p['value']:g}"
    if kind == "macd_cross":
        return f"{symbol} {tf} MACD {p['direction']} cross"
    if kind == "ema_cross":
        return f"{symbol} {tf} EMA{p['fast']}/EMA{p['slow']} {p['direction']} cross"
    return f"{symbol} {tf} close {p['op']} EMA{p['period']}"


# --- evaluation -------------------------------------------------------------------------
def evaluate_candles(kind: str, p: dict, df: pd.DataFrame) -> Evaluation:
    """Indicator conditions on the last CLOSED candle (the newest row is still forming)."""
    closed = df.iloc[:-1]
    if len(closed) < 60:
        raise AlertError("Not enough candles to evaluate")
    close = closed["close"]
    if kind == "rsi":
        v = float(indicators.rsi(close).iloc[-1])
        state = v > p["value"] if p["op"] == "above" else v < p["value"]
        return Evaluation(state, v, f"RSI {v:.1f}")
    if kind == "macd_cross":
        m = indicators.macd(close)
        hist = float(m["hist"].iloc[-1])
        state = hist > 0 if p["direction"] == "bullish" else hist < 0
        return Evaluation(state, float(m["macd"].iloc[-1]),
                          f"MACD {float(m['macd'].iloc[-1]):.5g} / signal {float(m['signal'].iloc[-1]):.5g}")
    if kind == "ema_cross":
        fast = float(indicators.ema(close, p["fast"]).iloc[-1])
        slow = float(indicators.ema(close, p["slow"]).iloc[-1])
        state = fast > slow if p["direction"] == "bullish" else fast < slow
        return Evaluation(state, fast, f"EMA{p['fast']} {fast:.5g} / EMA{p['slow']} {slow:.5g}")
    if kind == "price_vs_ema":
        e = float(indicators.ema(close, p["period"]).iloc[-1])
        c = float(close.iloc[-1])
        state = c > e if p["op"] == "above" else c < e
        return Evaluation(state, c, f"close {c:.5g} / EMA{p['period']} {e:.5g}")
    raise AlertError(f"Unknown kind {kind}")


def evaluate(provider: MarketDataProvider, symbol: str, kind: str, p: dict,
             candle_cache: dict | None = None) -> Evaluation:
    if kind == "price":
        bid = float(provider.get_price(symbol)["bid"])
        state = bid >= p["level"] if p["direction"] == "above" else bid <= p["level"]
        return Evaluation(state, bid, f"price {bid}")
    key = (symbol, p["timeframe"])
    cache = candle_cache if candle_cache is not None else {}
    if key not in cache:
        cache[key] = provider.get_candles(symbol, p["timeframe"], 400)
    return evaluate_candles(kind, p, cache[key])


# --- create / list / delete ---------------------------------------------------------------
def create(db: Database, provider: MarketDataProvider, symbol: str, kind: str, raw: dict,
           note: str = "", created_by: str = "user") -> dict:
    active = db.one("SELECT COUNT(*) AS n FROM alerts WHERE status = 'active'")["n"]
    if active >= MAX_ACTIVE:
        raise AlertError(f"You already have {MAX_ACTIVE} active alerts. Delete some first.")
    sym = provider.resolve_symbol(symbol)
    p = normalize(kind, raw)
    warning = ""
    if kind == "price" and "direction" not in p:
        bid = float(provider.get_price(sym)["bid"])
        p["direction"] = "above" if p["level"] > bid else "below"
    ev = evaluate(provider, sym, kind, p)
    if ev.state:
        warning = ("This condition is already true now, so the alert will fire the NEXT time it "
                   "becomes true (after it turns false first).")
    desc = describe(sym, kind, p)
    cur = db.execute(
        "INSERT INTO alerts(symbol, kind, params_json, description, note, state, created_by, "
        "last_checked, last_value, last_detail) VALUES (?,?,?,?,?,?,?,datetime('now'),?,?)",
        (sym, kind, json.dumps(p), desc, (note or "")[:300], int(ev.state), created_by, ev.value, ev.detail))
    alert = get(db, cur.lastrowid)
    audit.log(db, "alert", "alert_created", {"symbol": sym, "kind": kind, "params": p, "by": created_by},
              {"id": alert["id"], "now": ev.detail})
    return {**alert, "current": ev.detail, "warning": warning}


def _row(r: dict) -> dict:
    r["params"] = json.loads(r.pop("params_json"))
    r["description_ar"] = describe(r["symbol"], r["kind"], r["params"], "ar")
    return r


def get(db: Database, alert_id: int) -> dict | None:
    r = db.one("SELECT * FROM alerts WHERE id = ?", (alert_id,))
    return _row(r) if r else None


def list_alerts(db: Database) -> dict:
    active = [_row(r) for r in db.all("SELECT * FROM alerts WHERE status = 'active' ORDER BY id DESC")]
    triggered = [_row(r) for r in db.all(
        "SELECT * FROM alerts WHERE status = 'triggered' ORDER BY triggered_at DESC LIMIT 50")]
    return {"active": active, "triggered": triggered}


def delete(db: Database, alert_id: int, by: str = "user") -> None:
    db.execute("DELETE FROM alerts WHERE id = ?", (alert_id,))
    audit.log(db, "alert", "alert_deleted", {"id": alert_id, "by": by})


def rearm(db: Database, provider: MarketDataProvider, alert_id: int) -> dict:
    a = get(db, alert_id)
    if not a:
        raise AlertError("Alert not found")
    ev = evaluate(provider, a["symbol"], a["kind"], a["params"])
    db.execute("UPDATE alerts SET status='active', state=?, triggered_at=NULL, trigger_value=NULL, "
               "last_error=NULL, last_checked=datetime('now'), last_value=?, last_detail=? WHERE id=?",
               (int(ev.state), ev.value, ev.detail, alert_id))
    return get(db, alert_id)


# --- the checker ----------------------------------------------------------------------------
MESSAGES = {
    "ar": ("🔔 تنبيه: {desc}", "الآن: {detail}"),
    "en": ("🔔 Alert: {desc}", "Now: {detail}"),
}


def check_once(db: Database, provider: MarketDataProvider, notifier) -> list[int]:
    """Check every active alert once. Returns the ids that fired."""
    fired: list[int] = []
    cache: dict = {}
    lang = db.get_setting("language", "ar")
    for a in [_row(r) for r in db.all("SELECT * FROM alerts WHERE status = 'active'")]:
        try:
            ev = evaluate(provider, a["symbol"], a["kind"], a["params"], cache)
        except (MarketDataError, AlertError, ValueError) as e:
            db.execute("UPDATE alerts SET last_error=?, last_checked=datetime('now') WHERE id=?",
                       (str(e)[:300], a["id"]))
            continue
        fires = ev.state and a["state"] == 0
        if fires:
            db.execute("UPDATE alerts SET status='triggered', state=1, triggered_at=datetime('now'), "
                       "trigger_value=?, last_value=?, last_detail=?, last_error=NULL, "
                       "last_checked=datetime('now') WHERE id=? AND status='active'",
                       (ev.value, ev.value, ev.detail, a["id"]))
            title_t, body_t = MESSAGES.get(lang, MESSAGES["en"])
            body = body_t.format(detail=ev.detail) + (f"\n📝 {a['note']}" if a["note"] else "")
            desc = describe(a["symbol"], a["kind"], a["params"], lang)
            notifier.notify(title_t.format(desc=desc), body,
                            url="/#alerts", tag=f"alert-{a['id']}", alert_id=a["id"])
            fired.append(a["id"])
        else:
            db.execute("UPDATE alerts SET state=?, last_value=?, last_detail=?, last_error=NULL, "
                       "last_checked=datetime('now') WHERE id=?", (int(ev.state), ev.value, ev.detail, a["id"]))
    return fired


class AlertChecker:
    """Runs check_once() every N seconds in a background thread."""

    def __init__(self, db: Database, provider: MarketDataProvider, notifier, interval: int = 30):
        self.db, self.provider, self.notifier, self.interval = db, provider, notifier, interval
        self._stop = threading.Event()
        self._thread: threading.Thread | None = None

    def start(self) -> None:
        self._thread = threading.Thread(target=self._run, name="alert-checker", daemon=True)
        self._thread.start()

    def stop(self) -> None:
        self._stop.set()

    def _run(self) -> None:
        log.info("Alert checker started (every %ss)", self.interval)
        while not self._stop.wait(self.interval):
            try:
                fired = check_once(self.db, self.provider, self.notifier)
                if fired:
                    log.info("Alerts fired: %s", fired)
            except Exception:  # never let the checker die
                log.exception("Alert check failed")
