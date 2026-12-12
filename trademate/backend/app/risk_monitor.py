"""
Account & risk monitor (Phase 4, READ-ONLY).

Reads your MT5 account and open positions and checks them against YOUR limits
(Settings -> Risk). It never changes anything at the broker - it only warns:

  no_sl          a position has no stop-loss (risk is unlimited)
  trade_risk     one position risks more than "max risk per trade %"
  total_risk     all open positions together risk more than "max total open risk %"
  max_positions  more open positions than "max open positions"
  daily_loss     today's closed + open result is worse than "max daily loss %"
  margin         margin level below 200% (warning) or 100% (critical)

The background watcher re-checks every minute and sends ONE notification when a new
warning appears (not again every minute). It also imports closed MT5 trades into
the journal every 10 minutes (can be switched off in Settings).
"""
from __future__ import annotations

import logging
import threading
from datetime import datetime

from . import audit, journal
from .db import Database
from .market import MarketDataError, MarketDataProvider

log = logging.getLogger("trademate.risk")

DEFAULT_LIMITS = {
    "max_risk_percent": 2.0,         # per trade (already used by the lot calculator)
    "max_total_risk_percent": 5.0,   # all open positions together
    "max_open_positions": 5,
    "max_daily_loss_percent": 3.0,
}


def limits(db: Database) -> dict:
    return {k: type(v)(db.get_setting(k, v)) for k, v in DEFAULT_LIMITS.items()}


def _w(key: str, level: str, en: str, ar: str) -> dict:
    return {"key": key, "level": level, "text_en": en, "text_ar": ar}


def position_risk(provider: MarketDataProvider, p: dict) -> float | None:
    """Money lost if the stop-loss is hit. None = no stop-loss. 0 = stop at/beyond entry."""
    if not p.get("sl"):
        return None
    sign = 1 if p["direction"] == "buy" else -1
    dist = sign * (p["price_open"] - p["sl"])
    if dist <= 0:
        return 0.0  # stop-loss already protects the entry (or locks in profit)
    try:
        spec = provider.symbol_spec(p["symbol"])
    except MarketDataError:
        return None
    return round(dist / spec.tick_size * spec.tick_value * p["volume"], 2)


def snapshot(db: Database, provider: MarketDataProvider, now: datetime | None = None) -> dict:
    """Everything the Account tab and the AI need, with warnings. Raises MarketDataError."""
    if not provider.supports_account:
        raise MarketDataError("No trading account: set MARKET_PROVIDER=mt5 in .env (MT5 must be open).")
    acc = provider.account_info()
    positions = provider.positions()
    lim = limits(db)
    balance = acc["balance"] or 0.0
    warnings: list[dict] = []

    total_risk = 0.0
    unlimited = False
    for p in positions:
        p["risk_money"] = position_risk(provider, p)
        p["risk_percent"] = None if p["risk_money"] is None or not balance else round(p["risk_money"] / balance * 100, 2)
        if p["risk_money"] is None:
            unlimited = True
            warnings.append(_w(f"no_sl:{p['ticket']}", "critical",
                               f"{p['symbol']} {p['direction']} {p['volume']} has NO stop-loss - risk is unlimited.",
                               f"{p['symbol']} {'شراء' if p['direction'] == 'buy' else 'بيع'} {p['volume']} بدون وقف خسارة - المخاطرة غير محدودة."))
        else:
            total_risk += p["risk_money"]
            if p["risk_percent"] is not None and p["risk_percent"] > lim["max_risk_percent"]:
                warnings.append(_w(f"trade_risk:{p['ticket']}", "warning",
                                   f"{p['symbol']} risks {p['risk_percent']}% (your limit {lim['max_risk_percent']}%).",
                                   f"{p['symbol']} يخاطر بـ {p['risk_percent']}% (حدك {lim['max_risk_percent']}%)."))

    total_pct = round(total_risk / balance * 100, 2) if balance else None
    if total_pct is not None and total_pct > lim["max_total_risk_percent"]:
        warnings.append(_w("total_risk", "warning",
                           f"Open positions risk {total_pct}% together (limit {lim['max_total_risk_percent']}%).",
                           f"مجموع مخاطرة المراكز المفتوحة {total_pct}% (الحد {lim['max_total_risk_percent']}%)."))
    if len(positions) > lim["max_open_positions"]:
        warnings.append(_w("max_positions", "warning",
                           f"{len(positions)} open positions (limit {lim['max_open_positions']}).",
                           f"{len(positions)} مراكز مفتوحة (الحد {lim['max_open_positions']})."))

    # Daily result = trades closed today + floating P&L of open positions
    today = (now or datetime.now()).strftime("%Y-%m-%d")
    try:
        realized = round(sum(c["profit"] for c in provider.closed_positions(days=2)
                             if c["closed_at"].startswith(today)), 2)
    except MarketDataError:
        realized = 0.0
    floating = round(sum(p["profit"] + (p.get("swap") or 0) for p in positions), 2)
    day_total = round(realized + floating, 2)
    start_balance = balance - realized
    day_pct = round(day_total / start_balance * 100, 2) if start_balance else None
    if day_pct is not None and day_pct <= -lim["max_daily_loss_percent"]:
        warnings.append(_w(f"daily_loss:{today}", "critical",
                           f"Daily loss {day_pct}% reached your limit of -{lim['max_daily_loss_percent']}%. Consider stopping for today.",
                           f"خسارة اليوم {day_pct}% وصلت حدك -{lim['max_daily_loss_percent']}%. فكّر في التوقف لهذا اليوم."))

    ml = acc.get("margin_level")
    if ml is not None and positions:
        if ml < 100:
            warnings.append(_w("margin_critical", "critical", f"Margin level {ml:.0f}% - stop-out risk!",
                               f"مستوى الهامش {ml:.0f}% - خطر الإغلاق القسري!"))
        elif ml < 200:
            warnings.append(_w("margin_low", "warning", f"Margin level is low: {ml:.0f}%.",
                               f"مستوى الهامش منخفض: {ml:.0f}%."))

    exposure: dict[str, dict] = {}
    for p in positions:
        e = exposure.setdefault(p["symbol"], {"symbol": p["symbol"], "net_volume": 0.0, "positions": 0, "profit": 0.0})
        e["net_volume"] = round(e["net_volume"] + (p["volume"] if p["direction"] == "buy" else -p["volume"]), 8)
        e["positions"] += 1
        e["profit"] = round(e["profit"] + p["profit"], 2)

    return {
        "account": acc,
        "positions": positions,
        "exposure": sorted(exposure.values(), key=lambda e: -abs(e["profit"])),
        "totals": {"open_risk_money": round(total_risk, 2), "open_risk_percent": total_pct,
                   "has_unprotected": unlimited, "floating": floating},
        "daily": {"date": today, "realized": realized, "floating": floating, "total": day_total,
                  "percent": day_pct, "limit_percent": -lim["max_daily_loss_percent"]},
        "limits": lim,
        "warnings": warnings,
        "source": "MOCK" if provider.is_mock else provider.name.upper(),
    }


# --- background watcher --------------------------------------------------------------------
def check_and_notify(db: Database, provider: MarketDataProvider, notifier) -> list[dict]:
    """Notify once for each NEW warning. Returns the new warnings."""
    snap = snapshot(db, provider)
    current = {w["key"]: w for w in snap["warnings"]}
    seen = set(db.get_setting("risk_warning_keys", []))
    new = [w for k, w in current.items() if k not in seen]
    db.set_setting("risk_warning_keys", sorted(current))  # resolved warnings can fire again later
    if new and db.get_setting("risk_notifications", True):
        ar = db.get_setting("language", "ar") == "ar"
        critical = any(w["level"] == "critical" for w in new)
        title = ("⛔ " if critical else "⚠️ ") + ("تحذير مخاطرة" if ar else "Risk warning")
        body = "\n".join(w["text_ar" if ar else "text_en"] for w in new)
        notifier.notify(title, body, url="/#market", tag="risk")
        audit.log(db, "risk", "risk_warning", None, [w["key"] for w in new])
    return new


class AccountWatcher:
    """Every minute: risk check. Every 10 minutes: import closed MT5 trades."""

    def __init__(self, db: Database, provider: MarketDataProvider, notifier, interval: int = 60):
        self.db, self.provider, self.notifier, self.interval = db, provider, notifier, interval
        self._stop = threading.Event()
        self._ticks = 0

    def start(self) -> None:
        if self.provider.supports_account:
            threading.Thread(target=self._run, name="account-watcher", daemon=True).start()

    def stop(self) -> None:
        self._stop.set()

    def _run(self) -> None:
        log.info("Account watcher started (risk check every %ss)", self.interval)
        while not self._stop.wait(self.interval):
            try:
                check_and_notify(self.db, self.provider, self.notifier)
            except MarketDataError as e:
                log.warning("Risk check skipped: %s", e)
            except Exception:
                log.exception("Risk check failed")
            self._ticks += 1
            if self._ticks % 10 == 1 and self.db.get_setting("auto_import_mt5", True):
                try:
                    n = journal.import_closed(self.db, self.provider, days=7)
                    if n:
                        log.info("Imported %s closed MT5 trades into the journal", n)
                except Exception:
                    log.exception("Journal import failed")
