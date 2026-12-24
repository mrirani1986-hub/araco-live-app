"""
External alerts: let something outside the app (for example Claude) add a PRICE alert.

    POST /api/external/alerts
    Authorization: Bearer <your external key>
    x-trademate: 1
    {"text": "XAU/USD above 3725"}            or
    {"symbol": "XAU/USD", "op": "below", "level": 3610, "note": "optional"}

Safety:
- Off until you make a key on the PC:  python -m app.cli external-key
  The key is shown once; only its SHA-256 hash is stored. Running the command again
  replaces it (the old key stops working). `external-key-off` switches it off.
- The key can ONLY create price alerts. It can't log in, read anything else, delete
  alerts or trade.
- Too many wrong keys -> every external call is refused for a while; at most
  MAX_PER_HOUR external alerts per hour; the normal 100-active-alerts limit applies.
- Every call is written to the audit log. Alerts made this way are marked "external".
"""
from __future__ import annotations

import hashlib
import hmac
import re
import secrets
import threading
import time

from . import alerts, audit
from .db import Database

SETTING = "external_key_hash"
MAX_PER_HOUR = 30
MAX_FAILURES = 10
FAILURE_WINDOW = 15 * 60  # seconds

_OPS = {"above": "above", "below": "below", ">": "above", "<": "below",
        "فوق": "above", "تحت": "below"}
_TEXT = re.compile(r"^\s*(?P<symbol>[^\s]+(?:\s[^\s]+)??)\s+(?P<op>above|below|>|<|فوق|تحت)\s+"
                   r"(?P<level>[0-9]+(?:\.[0-9]+)?)\s*$", re.IGNORECASE)


class ExternalError(ValueError):
    pass


class TooMany(ExternalError):
    pass


def _hash(key: str) -> str:
    return hashlib.sha256(key.encode()).hexdigest()


def new_key(db: Database) -> str:
    """Make a new key (replacing any old one). Returns it; it is not stored in plain text."""
    key = "tmx_" + secrets.token_urlsafe(32)
    db.set_setting(SETTING, _hash(key))
    audit.log(db, "external", "key_created", {}, None)
    return key


def remove_key(db: Database) -> None:
    db.set_setting(SETTING, "")
    audit.log(db, "external", "key_removed", {}, None)


def enabled(db: Database) -> bool:
    return bool(db.get_setting(SETTING, ""))


def key_ok(db: Database, key: str | None) -> bool:
    stored = db.get_setting(SETTING, "")
    if not stored or not key:
        return False
    return hmac.compare_digest(_hash(key), stored)


class FailureGate:
    """Counts wrong keys in memory. After MAX_FAILURES in FAILURE_WINDOW, refuse all calls."""

    def __init__(self, limit: int = MAX_FAILURES, window: float = FAILURE_WINDOW):
        self.limit, self.window = limit, window
        self._times: list[float] = []
        self._lock = threading.Lock()

    def _prune(self, now: float) -> None:
        self._times = [t for t in self._times if now - t < self.window]

    def blocked(self) -> bool:
        with self._lock:
            self._prune(time.monotonic())
            return len(self._times) >= self.limit

    def fail(self) -> None:
        with self._lock:
            now = time.monotonic()
            self._prune(now)
            self._times.append(now)


def parse(text: str | None, symbol: str | None, op: str | None, level: float | None) -> tuple[str, str, float]:
    """Accept either text like 'XAU/USD above 3725' or symbol + op + level."""
    if text:
        m = _TEXT.match(text)
        if not m:
            raise ExternalError("Write it like: XAU/USD above 3725  (or: below)")
        symbol, op, level = m["symbol"], m["op"], float(m["level"])
    if not symbol or level is None or not op:
        raise ExternalError("Give 'text', or 'symbol', 'op' (above/below) and 'level'")
    direction = _OPS.get(op.strip().lower())
    if not direction:
        raise ExternalError("op must be above or below")
    if not level > 0:
        raise ExternalError("level must be a positive number")
    return symbol.strip(), direction, float(level)


def create_price_alert(db: Database, provider, text: str | None = None, symbol: str | None = None,
                       op: str | None = None, level: float | None = None, note: str = "") -> dict:
    recent = db.one("SELECT COUNT(*) AS n FROM alerts WHERE created_by = 'external' "
                    "AND created_at > datetime('now', '-1 hour')")["n"]
    if recent >= MAX_PER_HOUR:
        raise TooMany(f"At most {MAX_PER_HOUR} external alerts per hour")
    sym, direction, lvl = parse(text, symbol, op, level)
    a = alerts.create(db, provider, sym, "price", {"level": lvl, "op": direction},
                      note=note, created_by="external")
    return {"id": a["id"], "symbol": a["symbol"], "description": a["description"],
            "description_ar": a["description_ar"], "created_at": a["created_at"],
            "status": a["status"], "current": a["current"], "warning": a["warning"]}
