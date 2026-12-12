"""Shared test fixtures: temporary database, mock market data, fake Claude client."""
from __future__ import annotations

import sys
from datetime import datetime, timezone
from pathlib import Path

import pytest
from anthropic.types import Message
from anthropic.types.beta import BetaMessage

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from app import auth  # noqa: E402
from app.config import Settings  # noqa: E402
from app.db import Database  # noqa: E402
from app.market.mock import MockProvider  # noqa: E402

FIXED_NOW = datetime(2026, 11, 27, 14, 30, tzinfo=timezone.utc)
PASSWORD, PIN = "correct-horse-battery", "4321"


@pytest.fixture
def settings(tmp_path) -> Settings:
    s = Settings(data_dir=tmp_path, frontend_dir=Path(__file__).resolve().parents[2] / "frontend")
    s.uploads_dir.mkdir(parents=True, exist_ok=True)
    return s


@pytest.fixture
def db(settings) -> Database:
    d = Database(settings.db_path)
    yield d
    d.close()


@pytest.fixture
def provider() -> MockProvider:
    return MockProvider(now=FIXED_NOW)


# --- fake Claude --------------------------------------------------------------------
def usage(inp=1000, out=200, read=0, write=0) -> dict:
    return {"input_tokens": inp, "output_tokens": out,
            "cache_read_input_tokens": read, "cache_creation_input_tokens": write}


def tool_use_response(calls: list[tuple[str, str, dict]], model="claude-opus-5-5") -> dict:
    content = [{"type": "thinking", "thinking": "", "signature": "sig-abc"}]
    content += [{"type": "tool_use", "id": cid, "name": name, "input": inp} for cid, name, inp in calls]
    return {"id": "msg_t", "type": "message", "role": "assistant", "model": model,
            "content": content, "stop_reason": "tool_use", "stop_sequence": None, "usage": usage()}


def text_response(text: str, model="claude-opus-5-5", stop="end_turn") -> dict:
    return {"id": "msg_x", "type": "message", "role": "assistant", "model": model,
            "content": [{"type": "text", "text": text}], "stop_reason": stop,
            "stop_sequence": None, "usage": usage(500, 300, read=800)}


class _Endpoint:
    def __init__(self, owner, beta: bool):
        self.owner, self.beta = owner, beta

    def create(self, **kwargs):
        self.owner.calls.append({"beta": self.beta, **kwargs})
        if not self.owner.script:
            raise AssertionError("FakeClient ran out of scripted responses")
        data = self.owner.script.pop(0)
        return (BetaMessage if self.beta else Message).model_validate(data)


class FakeClient:
    """Stands in for anthropic.Anthropic(); returns scripted responses in order."""

    def __init__(self, script: list[dict]):
        self.script = list(script)
        self.calls: list[dict] = []
        self.messages = _Endpoint(self, beta=False)

        class _Beta:  # client.beta.messages.create
            pass
        self.beta = _Beta()
        self.beta.messages = _Endpoint(self, beta=True)


@pytest.fixture
def logged_in_client(settings, provider):
    """A FastAPI TestClient that is already logged in. Use .fake to script Claude."""
    from fastapi.testclient import TestClient

    from app.main import create_app

    from .fakes import FakeHttp
    fake = FakeClient([])
    http = FakeHttp()
    app = create_app(settings, provider=provider, client=fake, http=http)
    auth.set_credentials(app.state.db, PASSWORD, PIN)
    c = TestClient(app, base_url="https://testserver")
    c.headers["x-trademate"] = "1"
    r = c.post("/api/login", json={"password": PASSWORD, "pin": PIN})
    assert r.status_code == 200, r.text
    c.fake = fake
    c.http = http
    c.app_db = app.state.db
    return c
