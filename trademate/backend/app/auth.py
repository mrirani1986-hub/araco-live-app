"""
Login: password + PIN.

- First login needs BOTH password and PIN -> you get a session (cookie) for 30 days.
- After 5 minutes without activity the app locks; only the PIN unlocks it.
- 5 wrong PINs in a row -> the session is cancelled and the password is needed again.
- 5 failed logins within 15 minutes -> logins are blocked for 15 minutes.

Passwords and PINs are stored only as scrypt hashes, never in plain text.
"""
from __future__ import annotations

import hashlib
import hmac
import secrets
from datetime import datetime, timedelta, timezone

from .db import Database

MAX_LOGIN_FAILURES = 5
LOGIN_WINDOW_MIN = 15
MAX_PIN_FAILURES = 5


class AuthError(Exception):
    pass


# --- hashing -------------------------------------------------------------------
def hash_secret(value: str) -> str:
    salt = secrets.token_bytes(16)
    digest = hashlib.scrypt(value.encode(), salt=salt, n=2**14, r=8, p=1, dklen=32)
    return f"scrypt${salt.hex()}${digest.hex()}"


def verify_secret(value: str, stored: str) -> bool:
    try:
        _, salt_hex, digest_hex = stored.split("$")
    except ValueError:
        return False
    digest = hashlib.scrypt(value.encode(), salt=bytes.fromhex(salt_hex), n=2**14, r=8, p=1, dklen=32)
    return hmac.compare_digest(digest.hex(), digest_hex)


def _token_hash(token: str) -> str:
    return hashlib.sha256(token.encode()).hexdigest()


def _now() -> datetime:
    return datetime.now(timezone.utc).replace(microsecond=0)


def _iso(dt: datetime) -> str:
    return dt.strftime("%Y-%m-%d %H:%M:%S")


# --- user setup -----------------------------------------------------------------
def validate_new_credentials(password: str, pin: str) -> None:
    if len(password) < 10:
        raise AuthError("Password must be at least 10 characters.")
    if not (pin.isdigit() and 4 <= len(pin) <= 8):
        raise AuthError("PIN must be 4 to 8 digits.")


def set_credentials(db: Database, password: str, pin: str) -> None:
    validate_new_credentials(password, pin)
    with db.tx() as c:
        c.execute(
            "INSERT INTO user(id, password_hash, pin_hash) VALUES (1, ?, ?) "
            "ON CONFLICT(id) DO UPDATE SET password_hash = excluded.password_hash, "
            "pin_hash = excluded.pin_hash",
            (hash_secret(password), hash_secret(pin)),
        )
        c.execute("DELETE FROM sessions")  # changing credentials logs out all devices


def user_exists(db: Database) -> bool:
    return db.one("SELECT 1 AS x FROM user WHERE id = 1") is not None


# --- login / sessions --------------------------------------------------------------
def _recent_failures(db: Database) -> int:
    row = db.one(
        "SELECT COUNT(*) AS n FROM login_attempts WHERE ok = 0 AND at > datetime('now', ?)",
        (f"-{LOGIN_WINDOW_MIN} minutes",),
    )
    return row["n"]


def login(db: Database, password: str, pin: str, session_days: int, lock_minutes: int) -> str:
    """Returns a new session token, or raises AuthError."""
    user = db.one("SELECT * FROM user WHERE id = 1")
    if not user:
        raise AuthError("No user yet. Run:  python -m app.cli set-password")
    if _recent_failures(db) >= MAX_LOGIN_FAILURES:
        raise AuthError(f"Too many failed attempts. Try again in {LOGIN_WINDOW_MIN} minutes.")
    ok = verify_secret(password, user["password_hash"]) and verify_secret(pin, user["pin_hash"])
    db.execute("INSERT INTO login_attempts(ok) VALUES (?)", (1 if ok else 0,))
    if not ok:
        raise AuthError("Wrong password or PIN.")
    token = secrets.token_urlsafe(32)
    now = _now()
    db.execute(
        "INSERT INTO sessions(token_hash, expires_at, unlocked_until) VALUES (?, ?, ?)",
        (_token_hash(token), _iso(now + timedelta(days=session_days)),
         _iso(now + timedelta(minutes=lock_minutes))),
    )
    return token


def check_session(db: Database, token: str | None, lock_minutes: int, touch: bool = True) -> str:
    """
    Returns "ok", "locked" (needs PIN) or "none" (needs full login).
    Each successful call extends the PIN-lock timer (activity keeps it unlocked).
    """
    if not token:
        return "none"
    th = _token_hash(token)
    s = db.one("SELECT * FROM sessions WHERE token_hash = ?", (th,))
    now = _now()
    if not s or s["expires_at"] <= _iso(now):
        return "none"
    if s["unlocked_until"] <= _iso(now):
        return "locked"
    if touch:
        db.execute("UPDATE sessions SET unlocked_until = ? WHERE token_hash = ?",
                   (_iso(now + timedelta(minutes=lock_minutes)), th))
    return "ok"


def unlock(db: Database, token: str | None, pin: str, lock_minutes: int) -> None:
    if not token:
        raise AuthError("Please log in.")
    th = _token_hash(token)
    s = db.one("SELECT * FROM sessions WHERE token_hash = ?", (th,))
    if not s or s["expires_at"] <= _iso(_now()):
        raise AuthError("Please log in.")
    user = db.one("SELECT pin_hash FROM user WHERE id = 1")
    if user and verify_secret(pin, user["pin_hash"]):
        db.execute("UPDATE sessions SET pin_failures = 0, unlocked_until = ? WHERE token_hash = ?",
                   (_iso(_now() + timedelta(minutes=lock_minutes)), th))
        return
    failures = s["pin_failures"] + 1
    if failures >= MAX_PIN_FAILURES:
        db.execute("DELETE FROM sessions WHERE token_hash = ?", (th,))
        raise AuthError("Too many wrong PINs. Please log in with your password.")
    db.execute("UPDATE sessions SET pin_failures = ? WHERE token_hash = ?", (failures, th))
    raise AuthError(f"Wrong PIN ({MAX_PIN_FAILURES - failures} tries left).")


def lock(db: Database, token: str | None) -> None:
    if token:
        db.execute("UPDATE sessions SET unlocked_until = ? WHERE token_hash = ?",
                   (_iso(_now() - timedelta(seconds=1)), _token_hash(token)))


def logout(db: Database, token: str | None) -> None:
    if token:
        db.execute("DELETE FROM sessions WHERE token_hash = ?", (_token_hash(token),))


def check_pin(db: Database, token: str | None, pin: str | None) -> bool:
    """Extra PIN prompt inside an unlocked session (turning trading ON, real-account orders).
    Wrong PINs count toward the same limit as the lock screen: 5 -> the session ends."""
    if not token or not pin:
        return False
    th = _token_hash(token)
    s = db.one("SELECT pin_failures FROM sessions WHERE token_hash = ?", (th,))
    user = db.one("SELECT pin_hash FROM user WHERE id = 1")
    if not s or not user:
        return False
    if verify_secret(pin, user["pin_hash"]):
        db.execute("UPDATE sessions SET pin_failures = 0 WHERE token_hash = ?", (th,))
        return True
    failures = s["pin_failures"] + 1
    if failures >= MAX_PIN_FAILURES:
        db.execute("DELETE FROM sessions WHERE token_hash = ?", (th,))
        raise AuthError("Too many wrong PINs. Please log in with your password.")
    db.execute("UPDATE sessions SET pin_failures = ? WHERE token_hash = ?", (failures, th))
    return False
