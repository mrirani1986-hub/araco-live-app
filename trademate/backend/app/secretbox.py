"""
Encryption for secrets stored in .env.

How it works (simple version):
- A random "master key" lives in  data/master.key  (created on first use).
- Secret values in .env are stored as  ENC:<encrypted text>  instead of plain text.
- When the server starts, it decrypts them in memory. They are never sent to the phone.

Why: if your .env file is ever copied, shared, or uploaded by mistake, the keys
inside are useless without master.key. Keep master.key private and backed up
separately (e.g. on a USB stick). This does NOT protect against someone who
already controls your PC - nothing can.
"""
from __future__ import annotations

import os
from pathlib import Path

from cryptography.fernet import Fernet, InvalidToken

PREFIX = "ENC:"


def load_or_create_key(key_path: Path) -> bytes:
    """Read the master key, or create a new one the first time."""
    if key_path.exists():
        return key_path.read_bytes().strip()
    key_path.parent.mkdir(parents=True, exist_ok=True)
    key = Fernet.generate_key()
    key_path.write_bytes(key)
    try:  # owner-only permissions (works on Linux/macOS; harmless on Windows)
        os.chmod(key_path, 0o600)
    except OSError:
        pass
    return key


def encrypt(value: str, key: bytes) -> str:
    return PREFIX + Fernet(key).encrypt(value.encode()).decode()


def decrypt(value: str, key: bytes) -> str:
    """Decrypt an ENC: value. Plain values are returned unchanged."""
    if not value.startswith(PREFIX):
        return value
    try:
        return Fernet(key).decrypt(value[len(PREFIX):].encode()).decode()
    except InvalidToken as exc:
        raise RuntimeError(
            "Could not decrypt a secret in .env - is data/master.key the same key "
            "that was used to encrypt it?"
        ) from exc


def is_encrypted(value: str) -> bool:
    return value.startswith(PREFIX)
