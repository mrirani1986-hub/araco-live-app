"""HTTP API: login/PIN lock, chat, uploads, settings, security headers."""
from fastapi.testclient import TestClient

from app import auth
from app.main import create_app

from .conftest import PASSWORD, PIN, text_response, tool_use_response

PNG = b"\x89PNG\r\n\x1a\n" + b"\x00" * 100


def make_client(settings, provider):
    from .fakes import FakeHttp
    app = create_app(settings, provider=provider, client=None, http=FakeHttp())
    auth.set_credentials(app.state.db, PASSWORD, PIN)
    c = TestClient(app, base_url="https://testserver")
    c.headers["x-trademate"] = "1"
    return c


def test_requires_login(settings, provider):
    c = make_client(settings, provider)
    assert c.get("/api/conversations").status_code == 401
    assert c.get("/api/session").json()["state"] == "none"


def test_login_needs_password_and_pin(settings, provider):
    c = make_client(settings, provider)
    assert c.post("/api/login", json={"password": PASSWORD, "pin": "0000"}).status_code == 401
    assert c.post("/api/login", json={"password": "wrong-password", "pin": PIN}).status_code == 401
    r = c.post("/api/login", json={"password": PASSWORD, "pin": PIN})
    assert r.status_code == 200
    cookie = r.headers["set-cookie"].lower()
    assert "httponly" in cookie and "secure" in cookie and "samesite=strict" in cookie


def test_login_lockout_after_failures(settings, provider):
    c = make_client(settings, provider)
    for _ in range(5):
        c.post("/api/login", json={"password": "nope-nope-nope", "pin": PIN})
    r = c.post("/api/login", json={"password": PASSWORD, "pin": PIN})
    assert r.status_code == 401 and "Too many" in r.json()["detail"]


def test_csrf_header_required(logged_in_client):
    c = logged_in_client
    r = c.post("/api/conversations", json={"mode": "analysis"}, headers={"x-trademate": ""})
    assert r.status_code == 403


def test_pin_lock_and_unlock(logged_in_client):
    c = logged_in_client
    c.post("/api/lock")
    r = c.get("/api/conversations")
    assert r.status_code == 401 and r.json()["detail"] == "locked"
    assert c.post("/api/unlock", json={"pin": "9999"}).status_code == 401
    assert c.post("/api/unlock", json={"pin": PIN}).status_code == 200
    assert c.get("/api/conversations").status_code == 200


def test_too_many_wrong_pins_ends_session(logged_in_client):
    c = logged_in_client
    c.post("/api/lock")
    for _ in range(5):
        c.post("/api/unlock", json={"pin": "9999"})
    assert c.get("/api/session").json()["state"] == "none"


def poll_job(c, job_id, timeout=5.0):
    import time
    end = time.time() + timeout
    while time.time() < end:
        j = c.get(f"/api/chat/jobs/{job_id}").json()
        if j["status"] != "running":
            return j
        time.sleep(0.02)
    raise AssertionError("job did not finish")


def test_chat_end_to_end(logged_in_client):
    """The phone starts a job, polls progress, gets the answer."""
    import time
    c = logged_in_client
    c.fake.script += [
        tool_use_response([("t1", "compute_indicators", {"symbol": "XAUUSD", "timeframe": "H1"})]),
        text_response("**الاتجاه**: صاعد"),
        text_response("تحليل الذهب", model="claude-haiku-5-5"),  # title
    ]
    r = c.post("/api/chat", data={"text": "حلل الذهب على الساعة", "mode": "analysis", "async": "true"})
    assert r.status_code == 202, r.text
    started = r.json()
    assert started["status"] == "running"
    job = poll_job(c, started["id"])
    assert job["status"] == "done", job
    assert [s["type"] for s in job["steps"]] == ["thinking", "tool", "thinking"]
    assert job["steps"][1]["name"] == "compute_indicators"
    body = job["result"]
    assert body["text"] == "**الاتجاه**: صاعد"
    assert body["tools"][0]["name"] == "compute_indicators"

    conv = c.get(f"/api/conversations/{body['conversation_id']}").json()
    assert [m["role"] for m in conv["messages"]] == ["user", "assistant"]
    for _ in range(100):  # the title is written right after the answer
        if c.get(f"/api/conversations/{body['conversation_id']}").json()["title"]:
            break
        time.sleep(0.02)
    assert c.get(f"/api/conversations/{body['conversation_id']}").json()["title"] == "تحليل الذهب"

    usage = c.get("/api/usage").json()
    assert usage["total"]["calls"] == 3 and usage["total"]["cost"] > 0
    audit_rows = c.get("/api/audit").json()
    assert any(a["name"] == "compute_indicators" for a in audit_rows)


def test_chat_job_errors_are_reported(logged_in_client):
    c = logged_in_client
    c.fake.script.append(text_response("", stop="refusal"))
    started = c.post("/api/chat", data={"text": "x", "async": "true"}).json()
    job = poll_job(c, started["id"])
    assert job["status"] == "error" and job["code"] == 422 and "declined" in job["error"]
    # the question bubble is removed again when the answer fails
    assert c.get(f"/api/conversations/{started['conversation_id']}").json()["messages"] == []
    assert c.get("/api/chat/jobs/nope").status_code == 404


def test_one_answer_at_a_time_per_chat(logged_in_client):
    import threading
    c = logged_in_client
    gate = threading.Event()
    real = c.fake.beta.messages.create

    def slow(**kw):
        gate.wait(5)
        return real(**kw)
    c.fake.beta.messages.create = slow
    c.fake.script += [text_response("one"), text_response("title")]
    first = c.post("/api/chat", data={"text": "a", "async": "true"}).json()
    # while it runs, the reopened chat already shows the question (phone reload / sleep)
    msgs = c.get(f"/api/conversations/{first['conversation_id']}").json()["messages"]
    assert [(m["role"], m["text"]) for m in msgs] == [("user", "a")]
    r = c.post("/api/chat", data={"text": "b", "conversation_id": first["conversation_id"], "async": "true"})
    assert r.status_code == 409
    gate.set()
    assert poll_job(c, first["id"])["status"] == "done"


def test_daily_ai_budget(logged_in_client):
    c = logged_in_client
    c.app_db.execute("INSERT INTO api_usage(model, purpose, input_tokens, output_tokens, cache_read_tokens, "
                     "cache_write_tokens, cost_usd) VALUES ('claude-opus-5-5','chat',0,0,0,0,5.5)")
    r = c.post("/api/chat", data={"text": "hi"})
    assert r.status_code == 429 and "budget" in r.json()["detail"]
    assert c.put("/api/settings", json={"ai_daily_budget": 0}).status_code == 200      # 0 = no cap
    c.fake.script += [text_response("ok"), text_response("t")]
    assert c.post("/api/chat", data={"text": "hi", "wait": "true"}).status_code == 200
    assert c.get("/api/settings").json()["ai_daily_budget"] == 0


def test_chat_with_screenshot(logged_in_client):
    c = logged_in_client
    c.fake.script += [text_response("I see a range."), text_response("Chart")]
    r = c.post("/api/chat", data={"text": "", "wait": "true"}, files={"image": ("c.png", PNG, "image/png")})
    assert r.status_code == 200, r.text
    conv = c.get(f"/api/conversations/{r.json()['conversation_id']}").json()
    img = conv["messages"][0]["image"]
    assert img.endswith(".png")
    assert c.get(f"/api/uploads/{img}").status_code == 200


def test_rejects_non_image_upload(logged_in_client):
    r = logged_in_client.post("/api/chat", data={"text": "x"},
                              files={"image": ("x.png", b"<script>", "image/png")})
    assert r.status_code == 400


def test_no_api_key_gives_clear_error(settings, provider):
    c = make_client(settings, provider)
    c.post("/api/login", json={"password": PASSWORD, "pin": PIN})
    r = c.post("/api/chat", data={"text": "hi"})
    assert r.status_code == 503 and "API key" in r.json()["detail"]


def test_risk_calc_and_settings(logged_in_client):
    c = logged_in_client
    # default risk (1%) may not be above the max
    assert c.put("/api/settings", json={"max_risk_percent": 0.5}).status_code == 400
    assert c.put("/api/settings", json={"paper_balance": 20000, "default_risk_percent": 0.5,
                                         "max_risk_percent": 1}).status_code == 200
    r = c.post("/api/risk/calc", json={"symbol": "XAUUSD", "entry": 2650, "stop_loss": 2640})
    assert r.status_code == 200
    data = r.json()
    assert data["balance"] == 20000 and data["lots"] == 0.1  # $100 / $1000 per lot
    s = c.get("/api/settings").json()
    assert s["market"]["mock"] is True and s["execution_enabled"] is False
    assert "api_key" not in str(s).lower()   # secrets never leave the server


def test_security_headers(logged_in_client):
    r = logged_in_client.get("/api/session")
    assert "max-age" in r.headers["strict-transport-security"]
    assert r.headers["x-frame-options"] == "DENY"
    assert "default-src 'self'" in r.headers["content-security-policy"]


def test_frontend_is_served(logged_in_client):
    r = logged_in_client.get("/")
    assert r.status_code == 200 and "TradeMate" in r.text


def test_new_conversations_use_current_agent_version(logged_in_client):
    from app.agent.tools import CURRENT_AGENT_VERSION
    cid = logged_in_client.post("/api/conversations", json={"mode": "analysis"}).json()["id"]
    row = logged_in_client.app_db.one("SELECT agent_version FROM conversations WHERE id = ?", (cid,))
    assert row["agent_version"] == CURRENT_AGENT_VERSION


def test_alerts_api_flow(logged_in_client):
    c = logged_in_client
    r = c.post("/api/alerts", json={"symbol": "gold", "kind": "price", "level": 99999, "note": "far"})
    assert r.status_code == 200, r.text
    aid = r.json()["id"]
    assert r.json()["params"]["direction"] == "above"
    r = c.post("/api/alerts", json={"symbol": "EURUSD", "kind": "rsi", "timeframe": "M15", "op": "below", "value": 30})
    assert r.status_code == 200
    assert c.post("/api/alerts", json={"symbol": "EURUSD", "kind": "rsi", "value": 500}).status_code == 400
    lst = c.get("/api/alerts").json()
    assert len(lst["active"]) == 2 and lst["triggered"] == []
    assert c.post("/api/alerts/check").json() == {"fired": []}
    assert c.delete(f"/api/alerts/{aid}").status_code == 200
    assert len(c.get("/api/alerts").json()["active"]) == 1
    assert any(a["name"] == "alert_created" for a in c.get("/api/audit").json())


def test_push_subscribe_and_test_notification(logged_in_client):
    c = logged_in_client
    key = c.get("/api/push/key").json()["public_key"]
    assert len(key) == 87  # 65 bytes, base64url
    sub = {"endpoint": "https://fcm.googleapis.com/fcm/send/xyz",
           "keys": {"p256dh": "BNcRdreALRFXTkOOUHK1EtK2wtaz5Ry4YfYCA_0QTpQtUbVlUls0VJXg7A8u-Ts1XbjhazAkj7I99e8QcYP7DkM",
                    "auth": "tBHItJI5svbpez7KI4CCXg"}}
    assert c.post("/api/push/subscribe", json=sub).json()["devices"] == 1
    r = c.post("/api/notify/test").json()
    assert r["channels"] == ["push x1"]
    assert c.http.pushes()[0]["url"] == sub["endpoint"]
    assert c.get("/api/notifications").json()[0]["channels"] == "push x1"
    s = c.get("/api/settings").json()["notifications"]
    assert s["push_devices"] == 1 and s["telegram"]["mode"] == "fallback"
    assert "token" not in str(s["telegram"]).replace("token_configured", "")  # never the token itself
    c.post("/api/push/unsubscribe", json={"endpoint": sub["endpoint"]})
    assert c.get("/api/settings").json()["notifications"]["push_devices"] == 0


def test_telegram_mode_setting(logged_in_client):
    c = logged_in_client
    assert c.put("/api/settings", json={"telegram_mode": "always"}).status_code == 200
    assert c.put("/api/settings", json={"telegram_mode": "loud"}).status_code == 400
    r = c.post("/api/telegram/connect")
    assert r.status_code == 400 and "TELEGRAM_BOT_TOKEN" in r.json()["detail"]


# --- security review (Dec 2026) ----------------------------------------------------------
def test_trading_pin_guesses_end_the_session(settings):
    """Guessing the PIN on 'turn trading ON' used to be unlimited."""
    from app.market.mock import MockAccountProvider

    from .fakes import FakeHttp
    app = create_app(settings, provider=MockAccountProvider(), client=None, http=FakeHttp())
    auth.set_credentials(app.state.db, PASSWORD, PIN)
    c = TestClient(app, base_url="https://testserver")
    c.headers["x-trademate"] = "1"
    c.post("/api/login", json={"password": PASSWORD, "pin": PIN})
    for _ in range(4):
        assert c.put("/api/execution", json={"enabled": True, "pin": "0000"}).status_code == 403
    assert c.put("/api/execution", json={"enabled": True, "pin": PIN}).status_code == 200   # resets the count
    for _ in range(4):
        c.put("/api/execution", json={"enabled": True, "pin": "0000"})
    r = c.put("/api/execution", json={"enabled": True, "pin": "0000"})
    assert r.status_code == 401 and c.get("/api/session").json()["state"] == "none"


def test_nan_and_infinity_are_rejected_not_crashing(logged_in_client):
    c = logged_in_client
    for body in ('{"symbol":"XAUUSD","entry":NaN,"stop_loss":2600}', '{"symbol":"XAUUSD","entry":2650,"stop_loss":Infinity}'):
        assert c.post("/api/risk/calc", content=body, headers={"content-type": "application/json"}).status_code == 422
    r = c.post("/api/journal", data={"symbol": "XAUUSD", "direction": "buy", "entry": "nan"})
    assert r.status_code == 400 and "must be a number" in r.json()["detail"]
    r = c.post("/api/alerts", content='{"symbol":"XAUUSD","kind":"price","level":NaN}',
               headers={"content-type": "application/json"})
    assert r.status_code == 422


def test_push_only_to_real_push_services(logged_in_client):
    c = logged_in_client
    keys = {"p256dh": "BNcRdreALRFXTkOOUHK1EtK2wtaz5Ry4YfYCA_0QTpQtUbVlUls0VJXg7A8u-Ts1XbjhazAkj7I99e8QcYP7DkM",
            "auth": "tBHItJI5svbpez7KI4CCXg"}
    for bad in ("https://192.168.1.1/admin", "https://evil.example/fcm.googleapis.com",
                "https://fcm.googleapis.com.evil.example/x", "https://fcm.googleapis.com:8443/x",
                "http://fcm.googleapis.com/x"):
        assert c.post("/api/push/subscribe", json={"endpoint": bad, "keys": keys}).status_code == 400, bad
    for good in ("https://fcm.googleapis.com/fcm/send/abc", "https://wns2-par02p.notify.windows.com/w/?token=x",
                 "https://web.push.apple.com/abc", "https://updates.push.services.mozilla.com/wpush/v2/x"):
        assert c.post("/api/push/subscribe", json={"endpoint": good, "keys": keys}).status_code == 200, good


def test_http_request_urls_are_not_logged():
    """Telegram puts the bot token in the URL; run.py silences the HTTP libraries' INFO logs."""
    import logging
    import runpy
    import sys
    from unittest import mock
    with mock.patch.object(sys, "argv", ["run.py"]), mock.patch("uvicorn.run"), \
            mock.patch("app.main.create_app"), mock.patch("app.config.load_settings"):
        runpy.run_path(str(__import__("pathlib").Path(__file__).resolve().parents[1] / "run.py"), run_name="__main__")
    for name in ("httpx", "httpx2"):
        assert logging.getLogger(name).getEffectiveLevel() >= logging.WARNING


def test_old_app_pages_still_get_the_answer_directly(logged_in_client):
    """Live bug: a page opened before the update showed an empty bubble (it got a job id)."""
    c = logged_in_client
    c.fake.script += [text_response("answer"), text_response("title")]
    r = c.post("/api/chat", data={"text": "hi"})            # no async flag = old app code
    assert r.status_code == 200 and r.json()["text"] == "answer"


def test_server_and_app_versions_match(logged_in_client):
    import re
    from pathlib import Path

    from app import VERSION
    js = (Path(__file__).resolve().parents[2] / "frontend" / "js" / "app.js").read_text(encoding="utf-8")
    assert re.search(r'const APP_VERSION = "([^"]+)"', js).group(1) == VERSION
    assert logged_in_client.get("/api/session").headers["x-trademate-version"] == VERSION


def test_old_chats_say_they_are_older(logged_in_client):
    from app.agent.tools import CURRENT_AGENT_VERSION
    client, db = logged_in_client, logged_in_client.app.state.db
    db.execute("INSERT INTO conversations(mode, model, agent_version) VALUES ('analysis', 'm', 6)")
    old = db.one("SELECT max(id) AS id FROM conversations")["id"]
    r = client.get(f"/api/conversations/{old}").json()
    assert r["agent_version"] == 6 and r["latest_agent_version"] == CURRENT_AGENT_VERSION > 6
