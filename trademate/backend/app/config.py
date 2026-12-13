"""
All settings come from backend/.env (copy .env.example to .env to start).

Secrets (API keys, passwords) may be stored encrypted (ENC:...) - see secretbox.py
and `python -m app.cli encrypt-env`.
"""
from __future__ import annotations

import os
from dataclasses import dataclass, field
from pathlib import Path

from . import secretbox

BACKEND_DIR = Path(__file__).resolve().parent.parent
PROJECT_DIR = BACKEND_DIR.parent

# Values that must be encrypted at rest in .env
SECRET_NAMES = ("ANTHROPIC_API_KEY", "MT5_PASSWORD", "TELEGRAM_BOT_TOKEN")


def read_env_file(path: Path) -> dict[str, str]:
    """Tiny .env parser: KEY=value lines, # comments, optional quotes."""
    values: dict[str, str] = {}
    if not path.exists():
        return values
    for raw in path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, _, val = line.partition("=")
        val = val.strip()
        if len(val) >= 2 and val[0] == val[-1] and val[0] in "\"'":
            val = val[1:-1]
        values[key.strip()] = val
    return values


def _bool(v: str | None, default: bool) -> bool:
    if v is None or v == "":
        return default
    return v.strip().lower() in ("1", "true", "yes", "on")


@dataclass
class Settings:
    data_dir: Path
    frontend_dir: Path
    anthropic_api_key: str = ""
    # Strong model for analysis & screenshots, cheap model for routine work.
    model_analysis: str = "claude-opus-5-5"
    model_routine: str = "claude-haiku-5-5"
    analysis_effort: str = "medium"   # low | medium | high | xhigh | max
    market_provider: str = "mock"     # mock | mt5
    mt5_login: str = ""
    mt5_password: str = ""
    mt5_server: str = ""
    mt5_path: str = ""                # path to terminal64.exe (optional)
    mt5_symbol_suffix: str = ""       # e.g. "." or ".m" if your broker adds one
    mt5_server_utc_offset: float | None = None  # broker server time - UTC, hours (auto if None)
    host: str = "127.0.0.1"           # keep 127.0.0.1 - the HTTPS tunnel connects locally
    port: int = 8000
    session_days: int = 30
    pin_lock_minutes: int = 5         # ask for PIN again after this much inactivity
    paper_balance: float = 10000.0    # used by the risk calculator until a broker is connected
    telegram_bot_token: str = ""
    vapid_contact: str = "mailto:trademate@example.com"  # shown to push services, not to people
    alert_check_seconds: int = 30
    allow_real_trading: bool = False   # Phase 5: orders on a REAL account need this in .env
    order_ticket_seconds: int = 120    # how long a proposed order can be confirmed
    extra: dict[str, str] = field(default_factory=dict)

    @property
    def db_path(self) -> Path:
        return self.data_dir / "trademate.db"

    @property
    def uploads_dir(self) -> Path:
        return self.data_dir / "uploads"


def load_settings(env_path: Path | None = None, data_dir: Path | None = None) -> Settings:
    env_path = env_path or BACKEND_DIR / ".env"
    file_vals = read_env_file(env_path)

    def get(name: str, default: str = "") -> str:
        # Real environment variables win over the file (useful for tests).
        return os.environ.get(name, file_vals.get(name, default))

    data = Path(get("DATA_DIR") or (data_dir or BACKEND_DIR / "data"))
    data.mkdir(parents=True, exist_ok=True)
    key = secretbox.load_or_create_key(data / "master.key")

    def secret(name: str) -> str:
        return secretbox.decrypt(get(name), key)

    return Settings(
        data_dir=data,
        frontend_dir=Path(get("FRONTEND_DIR") or PROJECT_DIR / "frontend"),
        anthropic_api_key=secret("ANTHROPIC_API_KEY"),
        model_analysis=get("MODEL_ANALYSIS", "claude-opus-5-5"),
        model_routine=get("MODEL_ROUTINE", "claude-haiku-5-5"),
        analysis_effort=get("ANALYSIS_EFFORT", "medium"),
        market_provider=get("MARKET_PROVIDER", "mock").lower(),
        mt5_login=get("MT5_LOGIN"),
        mt5_password=secret("MT5_PASSWORD"),
        mt5_server=get("MT5_SERVER"),
        mt5_path=get("MT5_PATH"),
        mt5_symbol_suffix=get("MT5_SYMBOL_SUFFIX"),
        mt5_server_utc_offset=float(get("MT5_SERVER_UTC_OFFSET")) if get("MT5_SERVER_UTC_OFFSET") else None,
        host=get("HOST", "127.0.0.1"),
        port=int(get("PORT", "8000")),
        session_days=int(get("SESSION_DAYS", "30")),
        pin_lock_minutes=int(get("PIN_LOCK_MINUTES", "5")),
        paper_balance=float(get("PAPER_BALANCE", "10000")),
        telegram_bot_token=secret("TELEGRAM_BOT_TOKEN"),
        vapid_contact=get("VAPID_CONTACT", "mailto:trademate@example.com"),
        alert_check_seconds=max(10, int(get("ALERT_CHECK_SECONDS", "30"))),
        allow_real_trading=_bool(get("ALLOW_REAL_TRADING"), False),
        order_ticket_seconds=max(30, int(get("ORDER_TICKET_SECONDS", "120"))),
    )
