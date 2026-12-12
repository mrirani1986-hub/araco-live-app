"""
Order execution with confirmation (Phase 5). OFF by default.

How an order happens - and how it can't happen by accident:

 1. PROPOSE  You (Account tab) or the AI (propose_order tool) create an ORDER TICKET.
             Every hard limit is checked in code. A ticket that breaks any limit is
             stored as "rejected" with the reasons - it can never be confirmed.
 2. CONFIRM  Only YOU can confirm, by tapping Confirm on the ticket in the app, within
             2 minutes. The AI has no way to confirm. All checks run AGAIN with fresh
             prices just before sending (the market may have moved).
             A REAL account also needs ALLOW_REAL_TRADING=true in .env AND your PIN.
 3. SEND     The order goes to MT5 (market order with your stop-loss) via trader.py.

Hard limits (Settings): trading switch, allowed symbols, stop-loss required, max risk per
trade %, max total open risk %, max open positions, max daily loss %, market open,
broker volume rules. The AI cannot change any of them.

KILL SWITCH: closes every open position and turns trading OFF. Always allowed.
Everything is written to the audit log.
"""
from __future__ import annotations

import json
import math
import time
from datetime import datetime, timedelta, timezone

from . import audit, risk, risk_monitor
from .db import Database
from .market import MarketDataError
from .market.aliases import canonical

DEFAULT_ALLOWED = ["XAUUSD", "EURUSD", "GBPUSD", "USDJPY"]

# How often to try reading positions again when MT5 doesn't answer (kill switch, order check)
POSITION_READ_TRIES = 3
POSITION_READ_PAUSE = 1.0   # seconds between tries
_sleep = time.sleep          # replaced in tests


class ExecutionError(ValueError):
    pass


def _utc() -> datetime:
    return datetime.now(timezone.utc).replace(microsecond=0)


def _iso(dt: datetime) -> str:
    return dt.strftime("%Y-%m-%d %H:%M:%S")


# --- settings --------------------------------------------------------------------------------
def enabled(db: Database) -> bool:
    return bool(db.get_setting("execution_enabled", False))


def allowed_symbols(db: Database) -> list[str]:
    return db.get_setting("allowed_symbols", DEFAULT_ALLOWED)


def set_enabled(db: Database, value: bool, by: str = "user") -> None:
    db.set_setting("execution_enabled", bool(value))
    audit.log(db, "execution", "execution_enabled" if value else "execution_disabled", {"by": by})


def set_allowed(db: Database, symbols: list[str]) -> list[str]:
    clean: list[str] = []
    for s in symbols:
        c = canonical(s)
        if c and c not in clean:
            clean.append(c)
    db.set_setting("allowed_symbols", clean)
    audit.log(db, "execution", "allowed_symbols", clean)
    return clean


def _symbol_allowed(broker_symbol: str, allowed: list[str]) -> bool:
    s = broker_symbol.upper()
    return any(s == a or (s.startswith(a) and not s[len(a):len(a) + 1].isalnum()) for a in allowed)


# --- the checks -------------------------------------------------------------------------------
def _check(name: str, ok: bool, detail: str) -> dict:
    return {"name": name, "ok": bool(ok), "detail": detail}


def evaluate(db: Database, provider, trader, settings, symbol: str, direction: str, sl: float | None,
             tp: float | None, volume: float | None, risk_percent: float | None) -> dict:
    """Run every hard check. Returns the computed order + list of checks. Never sends anything."""
    if direction not in ("buy", "sell"):
        raise ExecutionError("direction must be buy or sell")
    checks: list[dict] = []
    lim = risk_monitor.limits(db)
    out = {"symbol": canonical(symbol), "direction": direction, "sl": sl, "tp": tp, "volume": volume,
           "price": None, "risk_money": None, "risk_percent": None, "rr": None, "account_type": None}

    checks.append(_check("trading_enabled", enabled(db), "Trading switch is ON" if enabled(db)
                         else "Trading is OFF (Account tab → Trading)"))
    if trader is None or not provider.supports_account:
        checks.append(_check("account", False, "No trading account (needs MARKET_PROVIDER=mt5)"))
        return {**out, "checks": checks, "ok": False}

    try:
        snap = risk_monitor.snapshot(db, provider)
        spec = provider.symbol_spec(symbol)
        price = provider.get_price(symbol)
    except MarketDataError as e:
        checks.append(_check("market_data", False, str(e)))
        return {**out, "checks": checks, "ok": False}

    acc = snap["account"]
    out["symbol"], out["account_type"] = spec.symbol, acc["account_type"]
    real = acc["account_type"] != "demo"
    checks.append(_check("account_type", (not real) or settings.allow_real_trading,
                         "Demo account" if not real else
                         ("REAL account (allowed in .env)" if settings.allow_real_trading
                          else "REAL account - blocked. Needs ALLOW_REAL_TRADING=true in .env")))
    allowed = allowed_symbols(db)
    checks.append(_check("symbol_allowed", _symbol_allowed(spec.symbol, allowed),
                         f"{spec.symbol} {'is' if _symbol_allowed(spec.symbol, allowed) else 'is NOT'} in your "
                         f"allowed list ({', '.join(allowed)})"))
    market_open = price.get("market_open", True) and price["bid"] > 0
    checks.append(_check("market_open", market_open, "Market open" if market_open else
                         "Market closed (no live price)"))
    perms = getattr(provider, "trading_permissions", None)
    if perms:  # MT5's own switches - checked before you're asked to confirm
        try:
            pm = perms()
            checks.append(_check("mt5_algo_trading", pm["algo_trading"],
                                 "MT5 'Algo Trading' is ON" if pm["algo_trading"] else
                                 "MT5 'Algo Trading' button is OFF - click it in the MT5 toolbar (it turns green)"))
            checks.append(_check("mt5_account_trading", pm["account_trade_allowed"] and pm["expert_allowed"],
                                 "Account allows trading" if pm["account_trade_allowed"] and pm["expert_allowed"]
                                 else "This MT5 account does not allow (automated) trading - ask the broker"))
        except MarketDataError as e:
            checks.append(_check("mt5_algo_trading", False, str(e)))

    entry = price["ask"] if direction == "buy" else price["bid"]
    out["price"] = entry
    # stop-loss: required and on the losing side of the entry
    if sl is None:
        checks.append(_check("stop_loss", False, "Stop-loss is required"))
    else:
        side_ok = sl < entry if direction == "buy" else sl > entry
        checks.append(_check("stop_loss", side_ok, f"SL {sl} {'below' if direction == 'buy' else 'above'} "
                             f"entry {entry}" if side_ok else f"SL {sl} is on the wrong side of entry {entry}"))
    if tp is not None:
        tp_ok = tp > entry if direction == "buy" else tp < entry
        checks.append(_check("take_profit", tp_ok, f"TP {tp} ok" if tp_ok else f"TP {tp} is on the wrong side"))
        if sl is not None and tp_ok:
            out["rr"] = risk.risk_reward(entry, sl, tp)

    balance = acc["balance"] or 0.0
    if sl is not None and sl != entry:
        dist = abs(entry - sl)
        per_lot = dist / spec.tick_size * spec.tick_value
        if volume is None:  # size it from risk %
            pct = min(risk_percent or float(db.get_setting("default_risk_percent", 1.0)), lim["max_risk_percent"])
            sized = risk.position_size(spec, balance, pct, entry, sl)
            volume = sized["lots"]
        out["volume"] = volume
        if volume:
            out["risk_money"] = round(per_lot * volume, 2)
            out["risk_percent"] = round(out["risk_money"] / balance * 100, 2) if balance else None

    # volume rules
    vol_ok = bool(volume) and spec.volume_min <= volume <= spec.volume_max and \
        abs(volume / spec.volume_step - round(volume / spec.volume_step)) < 1e-6
    checks.append(_check("volume", vol_ok, f"{volume} lots" if vol_ok else
                         f"Invalid volume {volume} (min {spec.volume_min}, max {spec.volume_max}, step {spec.volume_step})"))

    # limits
    rp = out["risk_percent"]
    checks.append(_check("risk_per_trade", rp is not None and rp <= lim["max_risk_percent"] + 1e-9,
                         f"Risk {rp}% (limit {lim['max_risk_percent']}%)"))
    totals = snap["totals"]
    if totals["has_unprotected"]:
        checks.append(_check("total_risk", False, "An open position has no stop-loss - protect or close it first"))
    else:
        new_total = (totals["open_risk_percent"] or 0) + (rp or 0)
        checks.append(_check("total_risk", new_total <= lim["max_total_risk_percent"] + 1e-9,
                             f"Total open risk would be {round(new_total, 2)}% (limit {lim['max_total_risk_percent']}%)"))
    n = len(snap["positions"])
    checks.append(_check("open_positions", n < lim["max_open_positions"],
                         f"{n} open now (limit {lim['max_open_positions']})"))
    day = snap["daily"]["percent"] or 0
    checks.append(_check("daily_loss", day > -lim["max_daily_loss_percent"],
                         f"Today {day}% (stop at -{lim['max_daily_loss_percent']}%)"))
    if acc.get("free_margin") is not None:
        checks.append(_check("margin", acc["free_margin"] > 0, f"Free margin {acc['free_margin']}"))

    return {**out, "checks": checks, "ok": all(c["ok"] for c in checks)}


# --- tickets ----------------------------------------------------------------------------------------
def _row(r: dict | None) -> dict | None:
    if not r:
        return None
    r["checks"] = json.loads(r.pop("checks_json") or "[]")
    r["result"] = json.loads(r.pop("result_json") or "null")
    return r


def get(db: Database, ticket_id: int) -> dict | None:
    expire_old(db)
    return _row(db.one("SELECT * FROM order_tickets WHERE id = ?", (ticket_id,)))


def recent(db: Database, limit: int = 30) -> list[dict]:
    expire_old(db)
    return [_row(r) for r in db.all("SELECT * FROM order_tickets ORDER BY id DESC LIMIT ?", (limit,))]


def expire_old(db: Database) -> None:
    db.execute("UPDATE order_tickets SET status='expired' WHERE status='proposed' AND expires_at < ?",
               (_iso(_utc()),))


def propose(db: Database, provider, trader, settings, data: dict, by: str = "user",
            conversation_id: int | None = None) -> dict:
    def num(k):
        v = data.get(k)
        if v in (None, ""):
            return None
        try:
            x = float(v)
            if not math.isfinite(x):  # 'nan' / 'inf' parse as floats but are not numbers
                raise ExecutionError(f"'{k}' must be a number")
            return x
        except (TypeError, ValueError):
            raise ExecutionError(f"'{k}' must be a number") from None
    if not data.get("symbol"):
        raise ExecutionError("'symbol' is required")
    ev = evaluate(db, provider, trader, settings, data["symbol"], str(data.get("direction", "")).lower(),
                  num("stop_loss"), num("take_profit"), num("volume"), num("risk_percent"))
    status = "proposed" if ev["ok"] else "rejected"
    cur = db.execute(
        "INSERT INTO order_tickets(created_by, conversation_id, symbol, direction, volume, price_ref, sl, tp, "
        "risk_money, risk_percent, rr, reason, account_type, status, checks_json, expires_at) "
        "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
        (by, conversation_id, ev["symbol"], ev["direction"], ev["volume"], ev["price"], ev["sl"], ev["tp"],
         ev["risk_money"], ev["risk_percent"], ev["rr"], (data.get("reason") or "")[:500], ev["account_type"],
         status, json.dumps(ev["checks"]),
         _iso(_utc() + timedelta(seconds=settings.order_ticket_seconds))))
    t = get(db, cur.lastrowid)
    audit.log(db, "order", "order_proposed" if ev["ok"] else "order_rejected",
              {**data, "by": by}, {"ticket": t["id"], "failed": [c["detail"] for c in ev["checks"] if not c["ok"]]},
              ok=ev["ok"], conversation_id=conversation_id)
    return t


def cancel(db: Database, ticket_id: int) -> dict:
    db.execute("UPDATE order_tickets SET status='cancelled' WHERE id=? AND status='proposed'", (ticket_id,))
    audit.log(db, "order", "order_cancelled", {"ticket": ticket_id})
    return get(db, ticket_id)


def confirm(db: Database, provider, trader, settings, notifier, ticket_id: int, pin_ok: bool = False) -> dict:
    """The ONLY path to send an order. Called from the app when YOU tap Confirm."""
    t = get(db, ticket_id)
    if not t:
        raise ExecutionError("Ticket not found")
    if t["status"] != "proposed":
        raise ExecutionError(f"This ticket is {t['status']} and can't be confirmed")
    # Fresh re-check with the same order (price may have moved, limits may have changed)
    ev = evaluate(db, provider, trader, settings, t["symbol"], t["direction"], t["sl"], t["tp"], t["volume"], None)
    if ev["account_type"] != "demo" and not pin_ok:
        ev["checks"].append(_check("pin", False, "REAL account: enter your PIN to confirm"))
        ev["ok"] = False
    if not ev["ok"]:
        db.execute("UPDATE order_tickets SET status='rejected', checks_json=? WHERE id=?",
                   (json.dumps(ev["checks"]), ticket_id))
        audit.log(db, "order", "order_rejected_on_confirm", {"ticket": ticket_id},
                  [c["detail"] for c in ev["checks"] if not c["ok"]], ok=False)
        return get(db, ticket_id)

    # Atomic claim: only ONE confirm can move proposed -> sending (double-tap / two phones)
    claimed = db.execute("UPDATE order_tickets SET status='sending' WHERE id=? AND status='proposed'",
                         (ticket_id,)).rowcount
    if claimed != 1:
        raise ExecutionError("This ticket is already being sent or was changed")
    audit.log(db, "order", "order_confirmed", {"ticket": ticket_id})
    before = _position_tickets(provider)   # to recognise the new position if MT5's reply is lost
    try:
        res = trader.market_order(t["symbol"], t["direction"], t["volume"], t["sl"], t["tp"])
    except Exception as e:  # never leave a ticket stuck in "sending"
        res = None
        err = f"{type(e).__name__}: {e}"
    if res and res.ok:
        status = "executed"
        result = {"message": res.message, "ticket": res.ticket, "price": res.price, "volume": res.volume,
                  "raw": res.raw}
    elif res is not None and not res.uncertain:
        # The broker or MT5's own check clearly said no: nothing was opened.
        status = "failed"
        result = {"message": res.message, "ticket": res.ticket, "price": res.price, "volume": res.volume,
                  "raw": res.raw}
    else:
        # No clear answer (error or no reply): the order MAY be open at the broker.
        # Never call it "failed" without looking - a second try would double the trade.
        status, result = _settle_uncertain(provider, t, before, err if res is None else res.message)
    db.execute("UPDATE order_tickets SET status=?, result_json=?, executed_at=? WHERE id=?",
               (status, json.dumps(result, default=str), _iso(_utc()), ticket_id))
    audit.log(db, "order", f"order_{status}", {"ticket": ticket_id, **{k: t[k] for k in ("symbol", "direction", "volume", "sl", "tp")}},
              result, ok=status == "executed")
    ar = db.get_setting("language", "ar") == "ar"
    side = ("شراء" if t["direction"] == "buy" else "بيع") if ar else t["direction"].upper()
    if status == "executed":
        notifier.notify("✅ " + ("تم تنفيذ الأمر" if ar else "Order executed"),
                        f"{side} {t['volume']} {t['symbol']} @ {result.get('price')} · SL {t['sl']}",
                        url="/#market", tag="order")
    elif status == "unknown":
        notifier.notify("⚠️ " + ("الأمر غير مؤكد - افتح MT5" if ar else "Order NOT confirmed - check MT5"),
                        ("لم يرد MT5. قد يكون المركز مفتوحاً. تحقق في MT5 قبل أن تحاول مرة ثانية."
                         if ar else "MT5 did not answer. The position may be open. Check MT5 before trying again."),
                        url="/#market", tag="order")
    else:
        notifier.notify("❌ " + ("فشل الأمر" if ar else "Order failed"), result["message"], url="/#market", tag="order")
    return get(db, ticket_id)


def kill_switch(db: Database, provider, trader, notifier) -> dict:
    """Turn trading OFF, cancel open tickets, close EVERY open position. Always allowed.
    If MT5 can't list the positions (after a few tries), trading still goes OFF and you are
    told plainly to close them in MT5 yourself - the kill switch never fails silently."""
    set_enabled(db, False, by="kill_switch")
    db.execute("UPDATE order_tickets SET status='cancelled' WHERE status='proposed'")
    closed, failed, read_error = [], [], None
    if trader is not None and provider.supports_account:
        positions, read_error = _read_positions(provider)
        for p in positions or []:
            try:
                r = trader.close_position(p["ticket"])
                ok, message = r.ok, r.message
            except Exception as e:  # one bad position must not stop the others
                ok, message = False, f"{type(e).__name__}: {e}"
            (closed if ok else failed).append({"ticket": p["ticket"], "symbol": p["symbol"], "message": message})
    audit.log(db, "execution", "kill_switch", None,
              {"closed": closed, "failed": failed, "positions_error": read_error},
              ok=not failed and read_error is None)
    ar = db.get_setting("language", "ar") == "ar"
    if read_error:
        msg = ("تم إيقاف التداول، لكن تعذّرت قراءة المراكز من MT5 ولم يُغلق أي مركز. أغلقها في MT5 الآن."
               if ar else "Trading is OFF, but MT5 could not list your positions, so NOTHING was closed. "
                          "Close them in MT5 now.")
    else:
        msg = (f"أُغلق {len(closed)} مركز، وتم إيقاف التداول." if ar else
               f"Closed {len(closed)} position(s); trading is OFF.")
    if failed:
        msg += (" فشل إغلاق: " if ar else " FAILED to close: ") + ", ".join(f["symbol"] for f in failed)
    notifier.notify("🛑 " + ("زر الطوارئ" if ar else "Kill switch"), msg, url="/#market", tag="kill")
    return {"closed": closed, "failed": failed, "trading_enabled": False,
            "positions_error": read_error, "message": msg}


# --- reading positions safely -------------------------------------------------------------------
def _read_positions(provider) -> tuple[list[dict] | None, str | None]:
    """Open positions, trying again when MT5 doesn't answer. Returns (positions, None) or (None, error)."""
    error = None
    for attempt in range(POSITION_READ_TRIES):
        if attempt:
            _sleep(POSITION_READ_PAUSE)
        try:
            return provider.positions(), None
        except Exception as e:  # MarketDataError, or the MT5 bridge itself failing
            error = str(e) or type(e).__name__
    return None, error


def _position_tickets(provider) -> set | None:
    if not getattr(provider, "supports_account", False):
        return None
    try:
        return {p["ticket"] for p in provider.positions()}
    except Exception:
        return None


def _settle_uncertain(provider, t: dict, before: set | None, error: str) -> tuple[str, dict]:
    """MT5 gave no clear answer to the order. Look at the open positions to see what happened:
    a NEW position with this symbol, direction and volume -> executed; positions readable and
    none new -> failed; can't tell -> "unknown" (the app tells you to check MT5 first)."""
    positions, read_error = _read_positions(provider)
    if positions is not None and before is not None:
        for p in positions:
            if (p["ticket"] not in before and p["direction"] == t["direction"]
                    and _symbol_allowed(p["symbol"], [canonical(t["symbol"])])
                    and abs((p["volume"] or 0) - (t["volume"] or 0)) < 1e-9):
                return "executed", {"message": f"Executed (MT5's reply was lost; found the new position): {error}",
                                    "ticket": p["ticket"], "price": p.get("price_open"), "volume": p["volume"],
                                    "raw": None}
        return "failed", {"message": f"{error} - MT5 shows no new position, so nothing was opened."}
    return "unknown", {"message": f"{error} - MT5 did not answer and the positions could not be read. "
                                  "The position MAY be open: check MT5 before trying again."
                                  + (f" ({read_error})" if read_error else "")}


def status(db: Database, provider, trader, settings) -> dict:
    acc_type = None
    if provider.supports_account:
        try:
            acc_type = provider.account_info()["account_type"]
        except MarketDataError:
            pass
    return {"enabled": enabled(db), "allowed_symbols": allowed_symbols(db), "can_trade": trader is not None,
            "account_type": acc_type, "real_trading_allowed": settings.allow_real_trading,
            "ticket_seconds": settings.order_ticket_seconds, "limits": risk_monitor.limits(db),
            "tickets": recent(db, 20)}


__all__ = ["propose", "confirm", "cancel", "kill_switch", "evaluate", "status", "ExecutionError"]
