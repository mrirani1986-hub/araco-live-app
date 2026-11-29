"""Audit log: a permanent record of every tool call, login and (later) every order."""
from __future__ import annotations

import json
from typing import Any

from .db import Database

MAX_STORED = 20_000  # characters per field, keeps the database small


def _dump(value: Any) -> str | None:
    if value is None:
        return None
    text = value if isinstance(value, str) else json.dumps(value, ensure_ascii=False, default=str)
    return text[:MAX_STORED]


def log(db: Database, kind: str, name: str, input: Any = None, output: Any = None,
        ok: bool = True, conversation_id: int | None = None) -> None:
    db.execute(
        "INSERT INTO audit_log(kind, name, input_json, output_json, ok, conversation_id) "
        "VALUES (?, ?, ?, ?, ?, ?)",
        (kind, name, _dump(input), _dump(output), 1 if ok else 0, conversation_id),
    )


def recent(db: Database, limit: int = 100) -> list[dict]:
    return db.all("SELECT * FROM audit_log ORDER BY id DESC LIMIT ?", (limit,))
