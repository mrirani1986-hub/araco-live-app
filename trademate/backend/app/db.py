"""
SQLite database: one file (data/trademate.db). Back it up by copying the file.

Tables are created automatically on startup. Later phases add their own tables
here (alerts, journal, orders).
"""
from __future__ import annotations

import json
import sqlite3
import threading
from contextlib import contextmanager
from pathlib import Path
from typing import Any, Iterator

SCHEMA = """
CREATE TABLE IF NOT EXISTS user (
    id INTEGER PRIMARY KEY CHECK (id = 1),       -- single-user app
    password_hash TEXT NOT NULL,
    pin_hash TEXT NOT NULL,
    created_at TEXT NOT NULL DEFAULT (datetime('now'))
);

CREATE TABLE IF NOT EXISTS sessions (
    token_hash TEXT PRIMARY KEY,
    created_at TEXT NOT NULL DEFAULT (datetime('now')),
    expires_at TEXT NOT NULL,
    unlocked_until TEXT NOT NULL,                -- PIN lock: API refuses after this
    pin_failures INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS login_attempts (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    at TEXT NOT NULL DEFAULT (datetime('now')),
    ok INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS settings (
    key TEXT PRIMARY KEY,
    value TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS conversations (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    title TEXT NOT NULL DEFAULT '',
    mode TEXT NOT NULL DEFAULT 'analysis',       -- analysis (strong model) | quick (cheap model)
    model TEXT NOT NULL,
    created_at TEXT NOT NULL DEFAULT (datetime('now')),
    updated_at TEXT NOT NULL DEFAULT (datetime('now'))
);

-- Exact API messages, replayed unchanged on the next turn (required by Claude
-- for thinking blocks and good for prompt caching).
CREATE TABLE IF NOT EXISTS messages (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    conversation_id INTEGER NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    turn INTEGER NOT NULL,
    role TEXT NOT NULL,
    content_json TEXT NOT NULL,
    created_at TEXT NOT NULL DEFAULT (datetime('now'))
);
CREATE INDEX IF NOT EXISTS ix_messages_conv ON messages(conversation_id, id);

-- What the phone shows: one row per chat bubble.
CREATE TABLE IF NOT EXISTS chat_view (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    conversation_id INTEGER NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    role TEXT NOT NULL,                          -- user | assistant
    text TEXT NOT NULL,
    image TEXT,                                  -- uploaded screenshot file name
    tools_json TEXT,                             -- tool calls made for this answer
    cost_usd REAL NOT NULL DEFAULT 0,
    created_at TEXT NOT NULL DEFAULT (datetime('now'))
);

-- Every tool call and (later) every order proposal / execution.
CREATE TABLE IF NOT EXISTS audit_log (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    at TEXT NOT NULL DEFAULT (datetime('now')),
    kind TEXT NOT NULL,                          -- tool_call | login | order_proposed | ...
    name TEXT NOT NULL,
    input_json TEXT,
    output_json TEXT,
    ok INTEGER NOT NULL DEFAULT 1,
    conversation_id INTEGER
);

-- Phase 2: alerts. `state` is whether the condition was true at the last check;
-- an alert fires when it changes from false to true (a fresh cross, not a repeat).
CREATE TABLE IF NOT EXISTS alerts (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    symbol TEXT NOT NULL,
    kind TEXT NOT NULL,                          -- price | rsi | macd_cross | ema_cross | price_vs_ema
    params_json TEXT NOT NULL,
    description TEXT NOT NULL,
    note TEXT NOT NULL DEFAULT '',
    status TEXT NOT NULL DEFAULT 'active',       -- active | triggered
    state INTEGER,                               -- last known condition state (0/1)
    created_by TEXT NOT NULL DEFAULT 'user',     -- user | agent
    created_at TEXT NOT NULL DEFAULT (datetime('now')),
    last_checked TEXT,
    last_value REAL,
    last_detail TEXT,                            -- readable reading, e.g. "RSI 54.2"
    last_error TEXT,
    triggered_at TEXT,
    trigger_value REAL
);

-- Phase 3: trade journal. r_multiple / pnl / risk_money are computed in journal.py.
CREATE TABLE IF NOT EXISTS journal_trades (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    symbol TEXT NOT NULL,
    direction TEXT NOT NULL,                     -- buy | sell
    entry REAL NOT NULL,
    stop_loss REAL,
    take_profit REAL,
    exit_price REAL,
    lots REAL,
    opened_at TEXT NOT NULL,                     -- 'YYYY-MM-DD HH:MM', PC local time
    closed_at TEXT,
    setup TEXT NOT NULL DEFAULT '',
    notes TEXT NOT NULL DEFAULT '',
    screenshot TEXT,                             -- file in data/uploads
    pnl_money REAL,                              -- P&L typed by the user (overrides the calculation)
    status TEXT NOT NULL DEFAULT 'open',         -- open | closed
    risk_money REAL,
    r_multiple REAL,
    pnl REAL,                                    -- final P&L used in statistics
    source TEXT NOT NULL DEFAULT 'user',         -- user | agent | mt5
    mt5_position_id INTEGER,                     -- set for trades imported from MT5 (Phase 4)
    created_at TEXT NOT NULL DEFAULT (datetime('now')),
    updated_at TEXT NOT NULL DEFAULT (datetime('now'))
);
CREATE INDEX IF NOT EXISTS ix_journal_closed ON journal_trades(closed_at);

CREATE TABLE IF NOT EXISTS weekly_reviews (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    created_at TEXT NOT NULL DEFAULT (datetime('now')),
    period_start TEXT NOT NULL,
    period_end TEXT NOT NULL,
    text TEXT NOT NULL,
    stats_json TEXT,
    cost_usd REAL NOT NULL DEFAULT 0,
    auto INTEGER NOT NULL DEFAULT 0
);

-- Phase 5: order tickets. Status: proposed -> (confirmed by the user) -> sending ->
-- executed | failed ; or rejected (a limit failed) | cancelled | expired.
CREATE TABLE IF NOT EXISTS order_tickets (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    created_at TEXT NOT NULL DEFAULT (datetime('now')),
    created_by TEXT NOT NULL,                    -- user | agent
    conversation_id INTEGER,
    symbol TEXT NOT NULL,
    direction TEXT NOT NULL,
    volume REAL,
    price_ref REAL,                              -- market price when proposed
    sl REAL,
    tp REAL,
    risk_money REAL,
    risk_percent REAL,
    rr REAL,
    reason TEXT NOT NULL DEFAULT '',
    account_type TEXT,
    status TEXT NOT NULL,
    checks_json TEXT,
    expires_at TEXT NOT NULL,                    -- UTC
    executed_at TEXT,
    result_json TEXT
);

CREATE TABLE IF NOT EXISTS push_subscriptions (
    endpoint TEXT PRIMARY KEY,
    keys_json TEXT NOT NULL,
    created_at TEXT NOT NULL DEFAULT (datetime('now'))
);

CREATE TABLE IF NOT EXISTS notifications (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    at TEXT NOT NULL DEFAULT (datetime('now')),
    title TEXT NOT NULL,
    body TEXT NOT NULL,
    alert_id INTEGER,
    channels TEXT NOT NULL DEFAULT '',
    errors TEXT NOT NULL DEFAULT ''
);

-- Claude API usage, for the cost counter in Settings.
CREATE TABLE IF NOT EXISTS api_usage (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    at TEXT NOT NULL DEFAULT (datetime('now')),
    model TEXT NOT NULL,
    purpose TEXT NOT NULL,
    input_tokens INTEGER NOT NULL,
    output_tokens INTEGER NOT NULL,
    cache_read_tokens INTEGER NOT NULL,
    cache_write_tokens INTEGER NOT NULL,
    cost_usd REAL NOT NULL
);
"""


class Database:
    """Thin wrapper around sqlite3. Thread-safe enough for a single-user app."""

    def __init__(self, path: Path | str):
        self.path = str(path)
        self._lock = threading.RLock()
        self._conn = sqlite3.connect(self.path, check_same_thread=False)
        self._conn.row_factory = sqlite3.Row
        self._conn.execute("PRAGMA foreign_keys = ON")
        self._conn.execute("PRAGMA journal_mode = WAL")
        self._conn.executescript(SCHEMA)
        self._migrate()
        self._conn.commit()

    def _migrate(self) -> None:
        """Add columns introduced after Phase 1 to existing databases."""
        cols = {r[1] for r in self._conn.execute("PRAGMA table_info(conversations)")}
        if "agent_version" not in cols:
            # Conversations made before Phase 2 keep the Phase 1 prompt and tools.
            self._conn.execute(
                "ALTER TABLE conversations ADD COLUMN agent_version INTEGER NOT NULL DEFAULT 1")
        jcols = {r[1] for r in self._conn.execute("PRAGMA table_info(journal_trades)")}
        if "mt5_position_id" not in jcols:  # journal created in Phase 3
            self._conn.execute("ALTER TABLE journal_trades ADD COLUMN mt5_position_id INTEGER")
        self._conn.execute("CREATE UNIQUE INDEX IF NOT EXISTS ux_journal_mt5 "
                           "ON journal_trades(mt5_position_id) WHERE mt5_position_id IS NOT NULL")

    @contextmanager
    def tx(self) -> Iterator[sqlite3.Connection]:
        """Run several statements atomically: all succeed or none do."""
        with self._lock:
            try:
                yield self._conn
                self._conn.commit()
            except Exception:
                self._conn.rollback()
                raise

    def execute(self, sql: str, params: tuple | dict = ()) -> sqlite3.Cursor:
        with self.tx() as c:
            return c.execute(sql, params)

    def one(self, sql: str, params: tuple | dict = ()) -> dict | None:
        with self._lock:
            row = self._conn.execute(sql, params).fetchone()
        return dict(row) if row else None

    def all(self, sql: str, params: tuple | dict = ()) -> list[dict]:
        with self._lock:
            return [dict(r) for r in self._conn.execute(sql, params).fetchall()]

    # --- key/value settings -------------------------------------------------
    def get_setting(self, key: str, default: Any = None) -> Any:
        row = self.one("SELECT value FROM settings WHERE key = ?", (key,))
        return json.loads(row["value"]) if row else default

    def set_setting(self, key: str, value: Any) -> None:
        self.execute(
            "INSERT INTO settings(key, value) VALUES(?, ?) "
            "ON CONFLICT(key) DO UPDATE SET value = excluded.value",
            (key, json.dumps(value)),
        )

    def close(self) -> None:
        self._conn.close()
