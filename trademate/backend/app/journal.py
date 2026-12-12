"""
Trade journal (Phase 3): log trades, compute R and P&L, and the statistics.

Terms used everywhere:
  R          = the result measured in "risk units". If you risked $50 (entry to
               stop-loss) and made $100, that trade is +2R. Losing the full stop = -1R.
  Expectancy = average R per trade. Above 0 means the method makes money over time.
  Profit factor = total money won / total money lost. Above 1 is profitable.
  Max drawdown  = the biggest drop from a peak of your running result to a later low.

All numbers are computed here in code - the AI only reads them.
"""
from __future__ import annotations

import math

from datetime import datetime, timedelta

from . import audit
from .db import Database
from .market import MarketDataError, MarketDataProvider

DEFAULT_SETUPS = ["Breakout", "Pullback", "Range bounce", "Trend continuation", "Reversal"]
FIELDS = ("symbol", "direction", "entry", "stop_loss", "take_profit", "exit_price", "lots",
          "opened_at", "closed_at", "setup", "notes", "screenshot", "pnl_money")
PERIODS = ("week", "month", "all")
TIME_FMT = "%Y-%m-%d %H:%M"


class JournalError(ValueError):
    pass


def now_local() -> str:
    return datetime.now().strftime(TIME_FMT)


def setups(db: Database) -> list[str]:
    return db.get_setting("journal_setups", DEFAULT_SETUPS)


def _num(v, name: str, required: bool = False) -> float | None:
    if v is None or v == "":
        if required:
            raise JournalError(f"'{name}' is required")
        return None
    try:
        x = float(v)
        if not math.isfinite(x):  # 'nan' / 'inf' parse as floats but are not numbers
            raise JournalError(f"'{name}' must be a number")
        return x
    except (TypeError, ValueError):
        raise JournalError(f"'{name}' must be a number") from None


def _time(v, name: str) -> str | None:
    if not v:
        return None
    text = str(v).replace("T", " ")[:16]
    try:
        datetime.strptime(text, TIME_FMT)
    except ValueError:
        raise JournalError(f"'{name}' must look like 2026-12-05 14:30") from None
    return text


def calculate(t: dict, spec=None) -> dict:
    """Fill in risk, R and P&L for one trade (works for open trades too)."""
    sign = 1 if t["direction"] == "buy" else -1
    out = {"risk_money": None, "r_multiple": None, "pnl_calc": None}
    if t.get("stop_loss") is not None:
        dist = abs(t["entry"] - t["stop_loss"])
        if dist > 0 and t.get("exit_price") is not None:
            out["r_multiple"] = round(sign * (t["exit_price"] - t["entry"]) / dist, 2)
        if dist > 0 and spec and t.get("lots"):
            out["risk_money"] = round(dist / spec.tick_size * spec.tick_value * t["lots"], 2)
    if spec and t.get("lots") and t.get("exit_price") is not None:
        move = sign * (t["exit_price"] - t["entry"])
        out["pnl_calc"] = round(move / spec.tick_size * spec.tick_value * t["lots"], 2)
    return out


def _clean(db: Database, provider: MarketDataProvider, raw: dict, partial: dict | None = None) -> dict:
    """Validate input. `partial` = existing trade when editing."""
    t = dict(partial or {})
    for k in FIELDS:
        if k in raw:
            t[k] = raw[k]
    if not t.get("symbol"):
        raise JournalError("'symbol' is required")
    try:
        t["symbol"] = provider.resolve_symbol(t["symbol"])
    except MarketDataError:
        t["symbol"] = str(t["symbol"]).upper().strip()[:20]  # keep it even if the broker doesn't list it
    t["direction"] = str(t.get("direction") or "").lower()
    if t["direction"] not in ("buy", "sell"):
        raise JournalError("direction must be buy or sell")
    for k in ("entry", "stop_loss", "take_profit", "exit_price", "lots", "pnl_money"):
        t[k] = _num(t.get(k), k, required=(k == "entry"))
    if t["lots"] is not None and t["lots"] <= 0:
        raise JournalError("lots must be above 0")
    if t["stop_loss"] is not None:
        if t["stop_loss"] == t["entry"]:
            raise JournalError("stop-loss must differ from entry")
        wrong = t["stop_loss"] > t["entry"] if t["direction"] == "buy" else t["stop_loss"] < t["entry"]
        if wrong:
            raise JournalError(f"stop-loss is on the wrong side of the entry for a {t['direction']}")
    t["opened_at"] = _time(t.get("opened_at"), "opened_at") or now_local()
    t["closed_at"] = _time(t.get("closed_at"), "closed_at")
    if t["exit_price"] is not None and not t["closed_at"]:
        t["closed_at"] = now_local()
    if t["closed_at"] and t["exit_price"] is None and t["pnl_money"] is None:
        raise JournalError("a closed trade needs an exit price (or a P&L amount)")
    if t["closed_at"] and t["closed_at"] < t["opened_at"]:
        raise JournalError("close time is before open time")
    t["setup"] = (t.get("setup") or "").strip()[:60]
    t["notes"] = (t.get("notes") or "").strip()[:4000]
    return t


def _spec(provider, symbol):
    try:
        return provider.symbol_spec(symbol)
    except Exception:
        return None


def _save_values(t: dict, provider) -> dict:
    calc = calculate(t, _spec(provider, t["symbol"]))
    status = "closed" if t["closed_at"] else "open"
    # Real P&L typed by the user (incl. commission/swap) beats the calculation.
    pnl = t["pnl_money"] if t["pnl_money"] is not None else calc["pnl_calc"]
    return {**t, "status": status, "risk_money": calc["risk_money"], "r_multiple": calc["r_multiple"],
            "pnl": pnl}


_COLS = ("symbol", "direction", "entry", "stop_loss", "take_profit", "exit_price", "lots", "opened_at",
         "closed_at", "setup", "notes", "screenshot", "pnl_money", "status", "risk_money", "r_multiple", "pnl")


def add(db: Database, provider: MarketDataProvider, raw: dict, source: str = "user") -> dict:
    v = _save_values(_clean(db, provider, raw), provider)
    cur = db.execute(
        f"INSERT INTO journal_trades({', '.join(_COLS)}, source) VALUES ({', '.join('?' * len(_COLS))}, ?)",
        tuple(v.get(c) for c in _COLS) + (source,))
    trade = get(db, cur.lastrowid)
    audit.log(db, "journal", "journal_add", raw, {"id": trade["id"], "r": trade["r_multiple"],
                                                    "pnl": trade["pnl"], "by": source})
    return trade


def update(db: Database, provider: MarketDataProvider, trade_id: int, raw: dict) -> dict:
    old = get(db, trade_id)
    if not old:
        raise JournalError("Trade not found")
    v = _save_values(_clean(db, provider, raw, old), provider)
    db.execute(f"UPDATE journal_trades SET {', '.join(c + '=?' for c in _COLS)}, "
               "updated_at=datetime('now') WHERE id=?", tuple(v.get(c) for c in _COLS) + (trade_id,))
    audit.log(db, "journal", "journal_update", {"id": trade_id, **raw}, None)
    return get(db, trade_id)


def delete(db: Database, trade_id: int) -> None:
    db.execute("DELETE FROM journal_trades WHERE id = ?", (trade_id,))
    audit.log(db, "journal", "journal_delete", {"id": trade_id})


def get(db: Database, trade_id: int) -> dict | None:
    return db.one("SELECT * FROM journal_trades WHERE id = ?", (trade_id,))


def period_start(period: str, now: datetime | None = None) -> str | None:
    now = now or datetime.now()
    if period == "week":
        return (now - timedelta(days=7)).strftime(TIME_FMT)
    if period == "month":
        return (now - timedelta(days=30)).strftime(TIME_FMT)
    return None


def list_trades(db: Database, period: str = "all", now: datetime | None = None) -> list[dict]:
    start = period_start(period, now)
    if start:  # open trades always show; closed ones by close time
        return db.all("SELECT * FROM journal_trades WHERE status='open' OR closed_at >= ? "
                      "ORDER BY COALESCE(closed_at, opened_at) DESC, id DESC", (start,))
    return db.all("SELECT * FROM journal_trades ORDER BY COALESCE(closed_at, opened_at) DESC, id DESC")


# --- statistics ------------------------------------------------------------------------------
def _group(trades: list[dict], key) -> list[dict]:
    groups: dict[str, list[dict]] = {}
    for t in trades:
        groups.setdefault(key(t) or "—", []).append(t)
    out = []
    for name, ts in groups.items():
        rs = [t["r_multiple"] for t in ts if t["r_multiple"] is not None]
        wins = sum(1 for t in ts if _result(t) > 0)
        out.append({"name": name, "trades": len(ts), "win_rate": round(wins / len(ts) * 100, 1),
                    "avg_r": round(sum(rs) / len(rs), 2) if rs else None,
                    "total_r": round(sum(rs), 2) if rs else None,
                    "pnl": round(sum(t["pnl"] or 0 for t in ts), 2)})
    return sorted(out, key=lambda g: (g["total_r"] if g["total_r"] is not None else g["pnl"]), reverse=True)


def _result(t: dict) -> float:
    """Sign of the trade: R if known, otherwise money."""
    if t["r_multiple"] is not None:
        return t["r_multiple"]
    return t["pnl"] or 0.0


def _max_drawdown(values: list[float]) -> float:
    peak, cum, worst = 0.0, 0.0, 0.0
    for v in values:
        cum += v
        peak = max(peak, cum)
        worst = max(worst, peak - cum)
    return round(worst, 2)


WEEKDAYS = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]


def stats(trades: list[dict]) -> dict:
    closed = sorted([t for t in trades if t["status"] == "closed"], key=lambda t: (t["closed_at"], t["id"]))
    open_ = [t for t in trades if t["status"] == "open"]
    base = {"closed_trades": len(closed), "open_trades": len(open_)}
    if not closed:
        return {**base, "message": "No closed trades in this period."}

    results = [_result(t) for t in closed]
    wins = [t for t, r in zip(closed, results) if r > 0]
    losses = [t for t, r in zip(closed, results) if r < 0]
    rs = [t["r_multiple"] for t in closed if t["r_multiple"] is not None]
    pnls = [t["pnl"] for t in closed if t["pnl"] is not None]
    won = sum(p for p in pnls if p > 0)
    lost = -sum(p for p in pnls if p < 0)

    # longest losing streak
    streak = best_streak = 0
    for r in results:
        streak = streak + 1 if r < 0 else 0
        best_streak = max(best_streak, streak)

    cum_r = cum_p = 0.0
    curve = []
    for t in closed:
        cum_r += t["r_multiple"] or 0
        cum_p += t["pnl"] or 0
        curve.append({"date": t["closed_at"], "symbol": t["symbol"], "cum_r": round(cum_r, 2),
                      "cum_pnl": round(cum_p, 2)})

    by_setup = _group(closed, lambda t: t["setup"])
    # Ranking: named setups with at least 2 trades (one trade proves nothing; "no setup"
    # is not a setup). "Best" only if it made money, "weakest" only if it lost money.
    ranked = [g for g in by_setup if g["trades"] >= 2 and g["name"] != "—"]
    score = lambda g: g["total_r"] if g["total_r"] is not None else g["pnl"]  # noqa: E731
    best = ranked[0]["name"] if ranked and score(ranked[0]) > 0 else None
    worst = ranked[-1]["name"] if ranked and score(ranked[-1]) < 0 and ranked[-1]["name"] != best else None
    return {
        **base,
        "wins": len(wins), "losses": len(losses), "breakeven": len(closed) - len(wins) - len(losses),
        "win_rate": round(len(wins) / len(closed) * 100, 1),
        "trades_with_r": len(rs),
        "avg_r": round(sum(rs) / len(rs), 2) if rs else None,
        "total_r": round(sum(rs), 2) if rs else None,
        "avg_win_r": round(sum(r for r in rs if r > 0) / max(1, sum(1 for r in rs if r > 0)), 2) if rs else None,
        "avg_loss_r": round(sum(r for r in rs if r < 0) / max(1, sum(1 for r in rs if r < 0)), 2) if rs else None,
        "total_pnl": round(sum(pnls), 2) if pnls else None,
        "profit_factor": round(won / lost, 2) if lost > 0 else None,
        "max_drawdown_r": _max_drawdown(rs) if rs else None,
        "max_drawdown_money": _max_drawdown(pnls) if pnls else None,
        "best_trade_r": max(rs) if rs else None,
        "worst_trade_r": min(rs) if rs else None,
        "longest_losing_streak": best_streak,
        "by_setup": by_setup,
        "best_setup": best,
        "worst_setup": worst,
        "by_symbol": _group(closed, lambda t: t["symbol"]),
        "by_weekday": _group(closed, lambda t: WEEKDAYS[datetime.strptime(t["opened_at"], TIME_FMT).weekday()]),
        "by_hour": _group(closed, lambda t: t["opened_at"][11:13] + ":00"),
        "equity_curve": curve,
    }


def period_stats(db: Database, period: str = "all", now: datetime | None = None) -> dict:
    if period not in PERIODS:
        raise JournalError(f"period must be one of {', '.join(PERIODS)}")
    return {"period": period, **stats(list_trades(db, period, now))}


# --- import from MT5 (Phase 4) -------------------------------------------------------------
def import_closed(db: Database, provider: MarketDataProvider, days: int = 30) -> int:
    """Copy closed MT5 positions into the journal (each one only once). Returns how many
    were added. P&L is MT5's real figure incl. commission and swap; R is computed when
    the opening order had a stop-loss on the loss side. Times are broker server time."""
    if not provider.supports_account:
        raise JournalError("Connect MT5 first (MARKET_PROVIDER=mt5 in .env).")
    added = 0
    for c in provider.closed_positions(days=days):
        if db.one("SELECT 1 AS x FROM journal_trades WHERE mt5_position_id = ?", (c["position_id"],)):
            continue
        sign = 1 if c["direction"] == "buy" else -1
        sl = c.get("stop_loss")
        r = risk_money = None
        if sl and sign * (c["entry"] - sl) > 0:  # a real stop on the loss side
            dist = abs(c["entry"] - sl)
            r = round(sign * (c["exit"] - c["entry"]) / dist, 2)
            spec = _spec(provider, c["symbol"])
            if spec:
                risk_money = round(dist / spec.tick_size * spec.tick_value * c["volume"], 2)
        else:
            sl = None
        spec = _spec(provider, c["symbol"])
        digits = spec.digits if spec else 5
        db.execute(
            "INSERT INTO journal_trades(symbol, direction, entry, stop_loss, take_profit, exit_price, lots, "
            "opened_at, closed_at, setup, notes, pnl_money, status, risk_money, r_multiple, pnl, source, "
            "mt5_position_id) VALUES (?,?,?,?,?,?,?,?,?,'','',?, 'closed', ?,?,?, 'mt5', ?)",
            (c["symbol"], c["direction"], round(c["entry"], digits), sl, c.get("take_profit"),
             round(c["exit"], digits), c["volume"], c["opened_at"], c["closed_at"], c["profit"],
             risk_money, r, c["profit"], c["position_id"]))
        added += 1
    if added:
        audit.log(db, "journal", "mt5_import", {"days": days}, {"added": added})
    return added
