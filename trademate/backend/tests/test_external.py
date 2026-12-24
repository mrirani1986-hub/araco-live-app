"""External alerts: a secret key lets Claude add price alerts, and nothing else."""
import pytest
from fastapi.testclient import TestClient

from app import alerts, external
from app.main import create_app



@pytest.fixture
def app_and_client(settings, provider):
    app = create_app(settings, provider=provider)
    c = TestClient(app, base_url="https://testserver")
    c.headers["x-trademate"] = "1"
    return app, c


def _post(c, key, body):
    return c.post("/api/external/alerts", json=body, headers={"authorization": f"Bearer {key}"})


@pytest.mark.parametrize("text,sym,op,level", [
    ("XAU/USD above 3725", "XAU/USD", "above", 3725.0),
    ("XAU/USD below 3610", "XAU/USD", "below", 3610.0),
    ("  xauusd BELOW 3610.5 ", "xauusd", "below", 3610.5),
    ("الذهب فوق 3700", "الذهب", "above", 3700.0),
    ("EUR USD < 1.05", "EUR USD", "below", 1.05),
])
def test_parse_text(text, sym, op, level):
    assert external.parse(text, None, None, None) == (sym, op, level)


@pytest.mark.parametrize("text", ["XAU/USD 3725", "buy gold", "XAU/USD above -5", "XAU/USD above"])
def test_parse_rejects_bad_text(text):
    with pytest.raises(external.ExternalError):
        external.parse(text, None, None, None)


def test_off_until_a_key_is_made(app_and_client):
    _, c = app_and_client
    r = _post(c, "anything", {"text": "XAU/USD above 3725"})
    assert r.status_code == 404


def test_creates_alert_shown_in_the_app_list(app_and_client):
    app, c = app_and_client
    key = external.new_key(app.state.db)
    r = _post(c, key, {"text": "XAU/USD above 3725", "note": "from Claude"})
    assert r.status_code == 200, r.text
    a = r.json()
    assert a["id"] > 0 and a["created_at"] and a["symbol"] == "XAUUSD"
    assert a["description"] == "XAUUSD price above 3725.0"
    r = _post(c, key, {"symbol": "XAU/USD", "op": "below", "level": 3610})
    assert r.status_code == 200, r.text
    listed = alerts.list_alerts(app.state.db)["active"]
    assert [x["description"] for x in listed] == ["XAUUSD price below 3610.0", "XAUUSD price above 3725.0"]
    assert all(x["created_by"] == "external" and x["created_at"] for x in listed)
    assert listed[1]["note"] == "from Claude"


def test_direction_is_what_was_asked_not_guessed(app_and_client):
    """'above' stays 'above' even when the level is below today's price."""
    app, c = app_and_client
    key = external.new_key(app.state.db)
    r = _post(c, key, {"text": "XAU/USD above 1"})
    assert r.status_code == 200
    assert r.json()["description"].endswith("above 1.0")
    assert r.json()["warning"]  # already true now: fires the next time


def test_wrong_or_missing_key_is_refused(app_and_client):
    app, c = app_and_client
    external.new_key(app.state.db)
    assert _post(c, "tmx_wrong", {"text": "XAU/USD above 3725"}).status_code == 401
    r = c.post("/api/external/alerts", json={"text": "XAU/USD above 3725"})
    assert r.status_code == 401
    assert alerts.list_alerts(app.state.db)["active"] == []


def test_new_key_replaces_old_and_off_switch(app_and_client):
    app, c = app_and_client
    old = external.new_key(app.state.db)
    new = external.new_key(app.state.db)
    assert _post(c, old, {"text": "XAU/USD above 3725"}).status_code == 401
    assert _post(c, new, {"text": "XAU/USD above 3725"}).status_code == 200
    external.remove_key(app.state.db)
    assert _post(c, new, {"text": "XAU/USD above 3725"}).status_code == 404


def test_key_is_not_stored_in_plain_text(app_and_client):
    app, _ = app_and_client
    key = external.new_key(app.state.db)
    assert app.state.db.get_setting(external.SETTING) != key
    assert key not in str(app.state.db.all("SELECT * FROM settings"))


def test_too_many_wrong_keys_blocks_everyone_for_a_while(app_and_client):
    app, c = app_and_client
    key = external.new_key(app.state.db)
    for _ in range(external.MAX_FAILURES):
        assert _post(c, "bad", {"text": "XAU/USD above 3725"}).status_code == 401
    assert _post(c, key, {"text": "XAU/USD above 3725"}).status_code == 429


def test_hourly_cap(app_and_client, monkeypatch):
    app, c = app_and_client
    monkeypatch.setattr(external, "MAX_PER_HOUR", 2)
    key = external.new_key(app.state.db)
    assert _post(c, key, {"text": "XAU/USD above 3725"}).status_code == 200
    assert _post(c, key, {"text": "XAU/USD above 3726"}).status_code == 200
    assert _post(c, key, {"text": "XAU/USD above 3727"}).status_code == 429


def test_bad_input_gives_400(app_and_client):
    app, c = app_and_client
    key = external.new_key(app.state.db)
    assert _post(c, key, {"text": "please buy gold"}).status_code == 400
    assert _post(c, key, {"symbol": "XAUUSD", "op": "sideways", "level": 3700}).status_code == 400
    assert _post(c, key, {"symbol": "XAUUSD", "op": "above"}).status_code == 400


def test_key_cannot_use_the_rest_of_the_api(app_and_client):
    app, c = app_and_client
    key = external.new_key(app.state.db)
    h = {"authorization": f"Bearer {key}"}
    assert c.get("/api/alerts", headers=h).status_code == 401
    assert c.delete("/api/alerts/1", headers=h).status_code == 401
    assert c.post("/api/orders", json={"symbol": "XAUUSD", "direction": "buy"}, headers=h).status_code == 401


def test_csrf_header_still_required(app_and_client):
    app, c = app_and_client
    key = external.new_key(app.state.db)
    del c.headers["x-trademate"]
    assert _post(c, key, {"text": "XAU/USD above 3725"}).status_code == 403
