"""HTTP API: login/PIN lock, chat, uploads, settings, security headers."""
from fastapi.testclient import TestClient

from app import auth
from app.main import create_app

from .conftest import PASSWORD, PIN, text_response, tool_use_response

PNG = b"\x89PNG\r\n\x1a\n" + b"\x00" * 100


def make_client(settings, provider):
    app = create_app(settings, provider=provider, client=None)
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


def test_chat_end_to_end(logged_in_client):
    c = logged_in_client
    c.fake.script += [
        tool_use_response([("t1", "compute_indicators", {"symbol": "XAUUSD", "timeframe": "H1"})]),
        text_response("**الاتجاه**: صاعد"),
        text_response("تحليل الذهب", model="claude-haiku-5-5"),  # title (background task)
    ]
    r = c.post("/api/chat", data={"text": "حلل الذهب على الساعة", "mode": "analysis"})
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["text"] == "**الاتجاه**: صاعد"
    assert body["tools"][0]["name"] == "compute_indicators"

    conv = c.get(f"/api/conversations/{body['conversation_id']}").json()
    assert [m["role"] for m in conv["messages"]] == ["user", "assistant"]
    assert conv["title"] == "تحليل الذهب"

    usage = c.get("/api/usage").json()
    assert usage["total"]["calls"] == 3 and usage["total"]["cost"] > 0
    audit_rows = c.get("/api/audit").json()
    assert any(a["name"] == "compute_indicators" for a in audit_rows)


def test_chat_with_screenshot(logged_in_client):
    c = logged_in_client
    c.fake.script += [text_response("I see a range."), text_response("Chart")]
    r = c.post("/api/chat", data={"text": ""}, files={"image": ("c.png", PNG, "image/png")})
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
