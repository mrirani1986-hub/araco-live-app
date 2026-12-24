"""
Command-line helpers. Run from the backend folder:

    python -m app.cli set-password    # create/change your login password and PIN
    python -m app.cli encrypt-env     # encrypt the secrets inside .env
    python -m app.cli check           # test the setup (AI key, MT5 connection)
    python -m app.cli external-key    # make a key that lets Claude add price alerts
    python -m app.cli external-key-off  # switch that key off
"""
from __future__ import annotations

import getpass
import sys

from . import auth, external, secretbox
from .config import BACKEND_DIR, SECRET_NAMES, load_settings
from .db import Database


def set_password() -> None:
    s = load_settings()
    db = Database(s.db_path)
    print("Choose a password (at least 10 characters) and a PIN (4-8 digits).")
    pw = getpass.getpass("Password: ")
    if pw != getpass.getpass("Repeat password: "):
        sys.exit("Passwords do not match.")
    pin = getpass.getpass("PIN: ")
    if pin != getpass.getpass("Repeat PIN: "):
        sys.exit("PINs do not match.")
    try:
        auth.set_credentials(db, pw, pin)
    except auth.AuthError as e:
        sys.exit(str(e))
    print("Saved. All devices were logged out.")


def encrypt_env() -> None:
    env = BACKEND_DIR / ".env"
    if not env.exists():
        sys.exit("No .env file yet. Copy .env.example to .env first.")
    s = load_settings()  # creates data/master.key if needed
    key = secretbox.load_or_create_key(s.data_dir / "master.key")
    lines, changed = [], 0
    for line in env.read_text(encoding="utf-8").splitlines():
        name, sep, value = line.partition("=")
        name, value = name.strip(), value.strip().strip("\"'")
        if sep and name in SECRET_NAMES and value and not secretbox.is_encrypted(value):
            line = f"{name}={secretbox.encrypt(value, key)}"
            changed += 1
        lines.append(line)
    env.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"Encrypted {changed} secret(s). Back up {s.data_dir / 'master.key'} somewhere safe "
          "(without it the encrypted values cannot be read).")


def check() -> None:
    s = load_settings()
    print(f"Market data provider : {s.market_provider}")
    print(f"Analysis model       : {s.model_analysis} (effort {s.analysis_effort})")
    print(f"Routine model        : {s.model_routine}")
    print(f"Anthropic API key    : {'set' if s.anthropic_api_key else 'MISSING'}")
    db = Database(s.db_path)
    print(f"Login configured     : {'yes' if auth.user_exists(db) else 'NO - run set-password'}")
    from .market import make_provider
    try:
        p = make_provider(s)
        print(f"Market status        : {p.status()}")
        print(f"Gold price test      : {p.get_price('XAUUSD')}")
        df = p.get_candles("XAUUSD", "H1", 300)
        last = df.iloc[-1]
        print(f"Gold H1 candles      : {len(df)} candles, last {last['time']} close {last['close']}")
    except Exception as e:
        print(f"Market data problem  : {e}")
    if s.anthropic_api_key:
        import anthropic
        try:
            anthropic.Anthropic(api_key=s.anthropic_api_key).models.retrieve(s.model_analysis)
            print("AI connection        : OK")
        except Exception as e:
            print(f"AI connection        : FAILED - {e}")


def external_key() -> None:
    db = Database(load_settings().db_path)
    key = external.new_key(db)
    print("Your external alert key (shown ONCE - copy it now; any older key stopped working):")
    print()
    print("    " + key)
    print()
    print("It can only add price alerts. To switch it off: python -m app.cli external-key-off")


def external_key_off() -> None:
    external.remove_key(Database(load_settings().db_path))
    print("External alerts are off. The key no longer works.")


COMMANDS = {"set-password": set_password, "encrypt-env": encrypt_env, "check": check,
            "external-key": external_key, "external-key-off": external_key_off}

if __name__ == "__main__":
    if len(sys.argv) != 2 or sys.argv[1] not in COMMANDS:
        sys.exit(__doc__)
    COMMANDS[sys.argv[1]]()
