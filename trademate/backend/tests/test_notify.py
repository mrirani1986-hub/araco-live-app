"""Notifier: Web Push first, Telegram as fallback / always / off."""
import pytest

from app.notifier import Notifier
from app.telegram import TelegramError

from .fakes import FakeHttp

SUB = {"endpoint": "https://fcm.googleapis.com/fcm/send/abc",
       "keys": {"p256dh": "BNcRdreALRFXTkOOUHK1EtK2wtaz5Ry4YfYCA_0QTpQtUbVlUls0VJXg7A8u-Ts1XbjhazAkj7I99e8QcYP7DkM",
                "auth": "tBHItJI5svbpez7KI4CCXg"}}


def make(db, settings, http, token="123:abc"):
    settings.telegram_bot_token = token
    return Notifier(db, settings, http)


def test_push_delivered_no_telegram_in_fallback_mode(db, settings):
    http = FakeHttp()
    n = make(db, settings, http)
    n.subscribe(SUB)
    db.set_setting("telegram_chat_id", 42)
    r = n.notify("t", "b")
    assert r["channels"] == ["push x1"]
    assert http.telegrams() == []
    assert db.one("SELECT channels FROM notifications")["channels"] == "push x1"


def test_telegram_used_when_push_fails(db, settings):
    http = FakeHttp(push_status=500)
    n = make(db, settings, http)
    n.subscribe(SUB)
    db.set_setting("telegram_chat_id", 42)
    r = n.notify("🔔 title", "body")
    assert r["channels"] == ["telegram"]
    assert http.telegrams()[0]["json"] == {"chat_id": 42, "text": "🔔 title\nbody", "disable_web_page_preview": True}


def test_telegram_always_and_off(db, settings):
    http = FakeHttp()
    n = make(db, settings, http)
    n.subscribe(SUB)
    db.set_setting("telegram_chat_id", 42)
    db.set_setting("telegram_mode", "always")
    assert n.notify("t", "b")["channels"] == ["push x1", "telegram"]
    db.set_setting("telegram_mode", "off")
    http.push_status = 500
    r = n.notify("t", "b")
    assert r["delivered"] is False and r["channels"] == []


def test_expired_subscription_is_removed(db, settings):
    n = make(db, settings, FakeHttp(push_status=410))
    n.subscribe(SUB)
    n.notify("t", "b")
    assert n.subscription_count() == 0


def test_rejects_bad_subscription(db, settings):
    n = make(db, settings, FakeHttp())
    with pytest.raises(ValueError):
        n.subscribe({"endpoint": "http://x", "keys": {"p256dh": "a", "auth": "b"}})


def test_connect_telegram_finds_private_chat(db, settings):
    updates = [{"message": {"chat": {"id": 7, "type": "group"}}},
               {"message": {"chat": {"id": 99, "type": "private", "first_name": "Mo"}}}]
    http = FakeHttp(telegram_updates=updates)
    n = make(db, settings, http)
    assert n.connect_telegram() == {"id": 99, "name": "Mo"}
    assert db.get_setting("telegram_chat_id") == 99
    assert http.telegrams()[0]["json"]["chat_id"] == 99   # confirmation message sent


def test_connect_telegram_errors(db, settings):
    with pytest.raises(TelegramError, match="send it 'hi'"):
        make(db, settings, FakeHttp(telegram_updates=[])).connect_telegram()
    with pytest.raises(TelegramError, match="not set"):
        make(db, settings, FakeHttp(), token="").connect_telegram()
    with pytest.raises(TelegramError, match="Unauthorized"):
        make(db, settings, FakeHttp(telegram_ok=False)).connect_telegram()
