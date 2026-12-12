"""The agent loop, tools and audit log - with a fake Claude, so no API key or cost."""
import json

import pytest

from app import costs
from app.agent.loop import Agent, AgentError, load_history, user_content
from app.agent.prompts import SYSTEM_PROMPT, SYSTEM_PROMPT_V1
from app.agent.tools import AGENT_VERSIONS, CURRENT_AGENT_VERSION, TOOL_DEFINITIONS, ToolContext, run_tool

from .conftest import FakeClient, text_response, tool_use_response


def new_conv(db, model="claude-opus-5-5", mode="analysis", version=CURRENT_AGENT_VERSION):
    return db.execute("INSERT INTO conversations(mode, model, agent_version) VALUES (?, ?, ?)",
                      (mode, model, version)).lastrowid


def test_tool_schemas_are_strict_and_closed():
    names = {t["name"] for t in TOOL_DEFINITIONS}
    assert names == {"get_price", "get_candles", "compute_indicators", "calc_position_size"}
    v2 = {t["name"] for t in AGENT_VERSIONS[2][0]}
    assert v2 == names | {"create_alert", "list_alerts"}
    for t in AGENT_VERSIONS[2][0]:
        assert t["strict"] is True
        assert t["input_schema"]["additionalProperties"] is False


def test_tools_return_source_and_are_audited(db, provider, settings):
    ctx = ToolContext(db, provider, settings, conversation_id=None)
    out, err = run_tool(ctx, "compute_indicators", {"symbol": "gold", "timeframe": "H1"})
    data = json.loads(out)
    assert not err and data["source"] == "MOCK" and data["symbol"] == "XAUUSD"
    out, err = run_tool(ctx, "get_price", {"symbol": "NOPE"})
    assert err and "Unknown symbol" in json.loads(out)["error"]
    rows = db.all("SELECT name, ok FROM audit_log ORDER BY id")
    assert rows == [{"name": "compute_indicators", "ok": 1}, {"name": "get_price", "ok": 0}]


def test_position_size_tool_uses_settings_and_limit(db, provider, settings):
    db.set_setting("max_risk_percent", 1.5)
    ctx = ToolContext(db, provider, settings)
    out, err = run_tool(ctx, "calc_position_size",
                        {"symbol": "XAUUSD", "entry": 2650, "stop_loss": 2645, "take_profit": 2665,
                         "risk_percent": 3})
    data = json.loads(out)
    assert not err
    assert data["risk_percent_used"] == 1.5           # capped by the user's limit
    assert data["balance"] == settings.paper_balance
    assert data["risk_reward"] == 3.0


def test_full_turn_runs_tools_and_saves_history(db, provider, settings):
    cid = new_conv(db)
    fake = FakeClient([
        tool_use_response([("tu_1", "get_price", {"symbol": "XAUUSD"}),
                           ("tu_2", "compute_indicators", {"symbol": "XAUUSD", "timeframe": "H1"})]),
        text_response("**Trend**: up. Decision is yours."),
    ])
    agent = Agent(db, fake, settings, provider)
    res = agent.run_turn(cid, user_content("حلل الذهب على الساعة", None, None))

    assert res.text.startswith("**Trend**")
    assert [t["name"] for t in res.tools] == ["get_price", "compute_indicators"]
    assert res.cost_usd > 0

    # Strong model goes through the beta endpoint with automatic safety fallback
    first = fake.calls[0]
    assert first["beta"] and first["fallbacks"] == "default"
    assert first["system"] == SYSTEM_PROMPT and first["tools"] == AGENT_VERSIONS[CURRENT_AGENT_VERSION][0]
    assert first["cache_control"] == {"type": "ephemeral"}
    # Both tool results are sent back together in ONE user message
    results_msg = fake.calls[1]["messages"][-1]
    assert results_msg["role"] == "user"
    assert [b["tool_use_id"] for b in results_msg["content"]] == ["tu_1", "tu_2"]

    hist = load_history(db, cid)
    assert [m["role"] for m in hist] == ["user", "assistant", "user", "assistant"]
    # thinking block kept exactly as returned (Claude requires this)
    assert hist[1]["content"][0] == {"type": "thinking", "thinking": "", "signature": "sig-abc"}
    assert db.one("SELECT COUNT(*) AS n FROM api_usage")["n"] == 2


def test_second_turn_replays_history_unchanged(db, provider, settings):
    cid = new_conv(db)
    fake = FakeClient([text_response("first"), text_response("second")])
    agent = Agent(db, fake, settings, provider)
    agent.run_turn(cid, user_content("hi", None, None))
    agent.run_turn(cid, user_content("again", None, None))
    sent = fake.calls[1]["messages"]
    assert sent[:2] == fake.calls[0]["messages"] + [load_history(db, cid)[1]]
    assert sent[-1]["content"][-2]["text"] == "again"
    assert sent[-1]["content"][-1]["text"].startswith("[context: user's local time")


def test_refusal_saves_nothing(db, provider, settings):
    cid = new_conv(db)
    agent = Agent(db, FakeClient([text_response("", stop="refusal")]), settings, provider)
    with pytest.raises(AgentError):
        agent.run_turn(cid, user_content("x", None, None))
    assert load_history(db, cid) == []


def test_failure_midway_saves_nothing(db, provider, settings):
    cid = new_conv(db)
    # Tool round then the fake runs out of responses -> exception
    agent = Agent(db, FakeClient([tool_use_response([("t", "get_price", {"symbol": "EURUSD"})])]),
                  settings, provider)
    with pytest.raises(AssertionError):
        agent.run_turn(cid, user_content("x", None, None))
    assert load_history(db, cid) == []


def test_tool_round_limit_forces_final_answer(db, provider, settings, monkeypatch):
    import app.agent.loop as loop
    monkeypatch.setattr(loop, "MAX_STEPS", 2)
    cid = new_conv(db)
    script = [tool_use_response([(f"t{i}", "get_price", {"symbol": "EURUSD"})]) for i in range(2)]
    fake = FakeClient(script + [text_response("done")])
    res = Agent(db, fake, settings, provider).run_turn(cid, user_content("x", None, None))
    assert res.text == "done"
    assert fake.calls[-1]["tool_choice"] == {"type": "none"}


def test_quick_mode_uses_cheap_model(db, provider, settings):
    cid = new_conv(db, model=settings.model_routine, mode="quick")
    fake = FakeClient([text_response("1.08", model=settings.model_routine)])
    Agent(db, fake, settings, provider).run_turn(cid, user_content("eurusd price", None, None))
    call = fake.calls[0]
    assert call["model"] == "claude-haiku-5-5" and call["output_config"] == {"effort": "low"}
    assert "fallbacks" not in call                                   # server fallback is for the strong model
    assert call["betas"] == ["context-management-2025-06-27"]         # v6: long-chat trimming


def test_context_editing_only_for_v6_conversations(db, provider, settings):
    from app.agent.loop import CONTEXT_MANAGEMENT
    v6 = new_conv(db)
    v5 = new_conv(db, version=5)
    q5 = new_conv(db, model=settings.model_routine, mode="quick", version=5)
    fake = FakeClient([text_response("a"), text_response("b"), text_response("c", model=settings.model_routine)])
    agent = Agent(db, fake, settings, provider)
    for cid in (v6, v5, q5):
        agent.run_turn(cid, user_content("hi", None, None))
    new, old, old_quick = fake.calls
    assert new["context_management"] == CONTEXT_MANAGEMENT
    assert new["betas"] == ["server-side-fallback-2026-07-01", "context-management-2025-06-27"]
    edit = new["context_management"]["edits"][0]
    assert edit["type"] == "clear_tool_uses_20250919" and edit["keep"] == {"type": "tool_uses", "value": 6}
    assert "context_management" not in old and old["betas"] == ["server-side-fallback-2026-07-01"]
    assert not old_quick["beta"] and "context_management" not in old_quick   # v5 keeps its exact request shape


def test_progress_events(db, provider, settings):
    cid = new_conv(db)
    fake = FakeClient([tool_use_response([("t1", "get_price", {"symbol": "XAUUSD"})]), text_response("done")])
    events = []
    Agent(db, fake, settings, provider).run_turn(cid, user_content("x", None, None), on_step=events.append)
    assert [e["type"] for e in events] == ["thinking", "tool", "thinking"]
    assert events[1] == {"type": "tool", "name": "get_price", "input": {"symbol": "XAUUSD"}}


def test_time_context_in_user_message():
    from datetime import datetime, timedelta, timezone
    now = datetime(2026, 12, 11, 9, 30, tzinfo=timezone(timedelta(hours=2)))
    blocks = user_content("حلل الذهب", None, None, now=now)
    assert blocks[0]["text"] == "حلل الذهب"
    assert blocks[1]["text"] == "[context: user's local time Friday 2026-12-11 09:30 (UTC+02:00)]"


def test_scan_market(db, provider, settings):
    ctx = ToolContext(db, provider, settings)
    out, err = run_tool(ctx, "scan_market", {})
    data = json.loads(out)
    assert not err and data["timeframe"] == "H1" and data["source"] == "MOCK"
    assert [r["symbol"] for r in data["symbols"]] == ["XAUUSD", "EURUSD", "GBPUSD", "USDJPY"]   # allowed list
    row = data["symbols"][0]
    assert {"trend", "rsi14", "atr_percent", "nearest_support", "support_atr_away"} <= set(row)
    out, _ = run_tool(ctx, "scan_market", {"symbols": ["gold", "XAUUSD", "NOPE"], "timeframe": "H4"})
    rows = json.loads(out)["symbols"]
    assert [r["symbol"] for r in rows] == ["XAUUSD", "NOPE"] and "error" in rows[1]           # deduped, errors kept


def test_image_is_stored_as_reference_and_expanded(db, provider, settings):
    (settings.uploads_dir / "abc.png").write_bytes(b"\x89PNG\r\n\x1a\nfake")
    cid = new_conv(db)
    fake = FakeClient([text_response("chart looks bullish")])
    Agent(db, fake, settings, provider).run_turn(cid, user_content("", "abc.png", "image/png"))
    sent_img = fake.calls[0]["messages"][0]["content"][0]
    assert sent_img["source"]["data"] != "@upload:abc.png"       # real bytes sent to Claude
    stored_img = load_history(db, cid)[0]["content"][0]
    assert stored_img["source"]["data"] == "@upload:abc.png"     # small reference in the DB


def test_cost_math():
    # 1M input + 1M output on Opus 5.5 = $4 + $20
    assert costs.cost_of("claude-opus-5-5", 1_000_000, 1_000_000) == pytest.approx(24.0)
    assert costs.cost_of("claude-haiku-5-5", 1_000_000, 0, cache_read=1_000_000) == pytest.approx(0.11)
    assert costs.cost_of("claude-opus-5-5", 0, 0, cache_write=1_000_000) == pytest.approx(5.0)


def test_phase1_conversation_keeps_its_prompt_and_tools(db, provider, settings):
    """Changing tools/prompt mid-chat breaks Claude's saved reasoning, so old chats keep v1."""
    cid = new_conv(db, version=1)
    fake = FakeClient([tool_use_response([("t", "create_alert", {"symbol": "XAUUSD", "kind": "price",
                                                                  "level": 9999})]),
                       text_response("ok")])
    Agent(db, fake, settings, provider).run_turn(cid, user_content("x", None, None))
    assert fake.calls[0]["system"] == SYSTEM_PROMPT_V1
    assert fake.calls[0]["tools"] == TOOL_DEFINITIONS
    result = fake.calls[1]["messages"][-1]["content"][0]
    assert result["is_error"] and "not available" in result["content"]
    assert db.one("SELECT COUNT(*) AS n FROM alerts")["n"] == 0


def test_agent_creates_alert(db, provider, settings):
    cid = new_conv(db)
    fake = FakeClient([tool_use_response([("t", "create_alert", {"symbol": "gold", "kind": "rsi",
                                                                  "timeframe": "H1", "op": "above",
                                                                  "value": 70, "note": "check"})]),
                       text_response("Alert set.")])
    res = Agent(db, fake, settings, provider).run_turn(cid, user_content("alert me", None, None))
    assert res.tools == [{"name": "create_alert", "input": {"symbol": "gold", "kind": "rsi", "timeframe": "H1",
                                                            "op": "above", "value": 70, "note": "check"},
                          "ok": True}]
    row = db.one("SELECT symbol, kind, created_by, description FROM alerts")
    assert row == {"symbol": "XAUUSD", "kind": "rsi", "created_by": "agent", "description": "XAUUSD H1 RSI above 70"}


def test_agent_deletes_alerts(db, provider, settings):
    from app import alerts
    old = alerts.create(db, provider, "XAUUSD", "rsi", {"timeframe": "H1", "op": "above", "value": 70})
    keep = alerts.create(db, provider, "EURUSD", "rsi", {"timeframe": "H1", "op": "below", "value": 30})
    cid = new_conv(db)
    fake = FakeClient([tool_use_response([("t", "delete_alerts", {"alert_ids": [old["id"], 999]})]),
                       text_response("Deleted the gold alert.")])
    res = Agent(db, fake, settings, provider).run_turn(cid, user_content("delete the gold alert", None, None))
    assert res.tools[0]["name"] == "delete_alerts" and res.tools[0]["ok"]
    assert [a["id"] for a in alerts.list_alerts(db)["active"]] == [keep["id"]]
    result = fake.calls[1]["messages"][-1]["content"][0]["content"]
    assert '"not_found": [999]' in result and '"active_left": 1' in result
    entry = db.one("SELECT input_json FROM audit_log WHERE name = 'alert_deleted'")
    assert entry and '"agent"' in entry["input_json"]


def test_delete_alerts_only_in_new_chats(db, provider, settings):
    """v6 chats keep their frozen tool list; the tool can't be smuggled in there."""
    from app import alerts
    a = alerts.create(db, provider, "XAUUSD", "price", {"level": 99999})
    cid = new_conv(db, version=6)
    fake = FakeClient([tool_use_response([("t", "delete_alerts", {"alert_ids": [a["id"]]})]),
                       text_response("ok")])
    Agent(db, fake, settings, provider).run_turn(cid, user_content("delete", None, None))
    assert alerts.get(db, a["id"])                       # still there
    assert "delete_alerts" not in {t["name"] for t in fake.calls[0]["tools"]}


def test_phase1_database_is_upgraded(tmp_path):
    """A database created by Phase 1 (no agent_version column) opens fine; old chats become v1."""
    import sqlite3

    from app.db import Database
    path = tmp_path / "old.db"
    con = sqlite3.connect(path)
    con.execute("CREATE TABLE conversations (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL DEFAULT '', "
                "mode TEXT NOT NULL DEFAULT 'analysis', model TEXT NOT NULL, created_at TEXT NOT NULL DEFAULT "
                "(datetime('now')), updated_at TEXT NOT NULL DEFAULT (datetime('now')))")
    con.execute("INSERT INTO conversations(model) VALUES ('claude-opus-5-5')")
    con.commit()
    con.close()
    d = Database(path)
    assert d.one("SELECT agent_version FROM conversations")["agent_version"] == 1
    assert d.one("SELECT COUNT(*) AS n FROM alerts")["n"] == 0


def test_friendly_error_for_no_credit():
    import anthropic
    import httpx

    from app.agent.loop import friendly_api_error
    req = httpx.Request("POST", "https://api.anthropic.com/v1/messages")
    resp = httpx.Response(400, request=req)
    err = anthropic.BadRequestError("Your credit balance is too low to access the Anthropic API.",
                                    response=resp, body=None)
    msg = friendly_api_error(err)
    assert "Add funds" in msg and "Billing" in msg


def test_strict_tools_stay_within_the_api_optional_parameter_limit():
    """The Claude API rejects a request whose strict tools have more than 24 optional
    parameters in total (found live in Phase 5: 25 -> HTTP 400 on every chat)."""
    from app.agent.tools import STRICT_OPTIONAL_LIMIT
    for version, (tools, _) in AGENT_VERSIONS.items():
        optional = sum(len(set(t["input_schema"]["properties"]) - set(t["input_schema"]["required"]))
                       for t in tools if t.get("strict"))
        assert optional <= STRICT_OPTIONAL_LIMIT, f"agent version {version}: {optional} optional strict params"


def test_context_editing_falls_back_if_the_api_rejects_it(db, provider, settings, monkeypatch):
    import anthropic
    import httpx

    from app.agent import loop
    monkeypatch.setattr(loop.Agent, "trimming_ok", True)
    cid = new_conv(db)
    fake = FakeClient([text_response("answer"), text_response("second")])
    real = fake.beta.messages.create

    def picky(**kw):
        if "context_management" in kw:
            fake.calls.append({"beta": True, **kw})
            raise anthropic.BadRequestError("context_management: unknown field", body=None,
                                            response=httpx.Response(400, request=httpx.Request("POST", "https://x")))
        return real(**kw)
    fake.beta.messages.create = picky
    agent = Agent(db, fake, settings, provider)
    assert agent.run_turn(cid, user_content("hi", None, None)).text == "answer"
    assert "context_management" in fake.calls[0] and "context_management" not in fake.calls[1]
    assert loop.Agent.trimming_ok is False                     # remembered: no second failing call
    agent.run_turn(cid, user_content("again", None, None))
    assert "context_management" not in fake.calls[-1] and len(fake.calls) == 3
