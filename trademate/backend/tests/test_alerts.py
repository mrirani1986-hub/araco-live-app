"""Alert conditions, firing rules and the checker - with controllable mock prices."""
import numpy as np
import pandas as pd
import pytest

from app import alerts
from app.market.mock import MockProvider

from .conftest import FIXED_NOW


class ControlledProvider(MockProvider):
    """Mock provider whose price and candles the test sets directly."""

    def __init__(self):
        super().__init__(now=FIXED_NOW)
        self.bid = 2650.0
        self.closes = None

    def get_price(self, symbol):
        s = self.resolve_symbol(symbol)
        return {"symbol": s, "bid": self.bid, "ask": self.bid + 0.3, "spread": 0.3, "time": "t"}

    def get_candles(self, symbol, timeframe, count):
        if self.closes is None:
            return super().get_candles(symbol, timeframe, count)
        c = pd.Series(self.closes, dtype=float)
        return pd.DataFrame({"time": pd.date_range("2026-01-01", periods=len(c), freq="h", tz="UTC"),
                             "open": c, "high": c + 1, "low": c - 1, "close": c, "volume": 1})


class FakeNotifier:
    def __init__(self):
        self.sent = []

    def notify(self, title, body, url="/", tag="", alert_id=None):
        self.sent.append({"title": title, "body": body, "alert_id": alert_id, "tag": tag})
        return {"delivered": True}


@pytest.fixture
def cp():
    return ControlledProvider()


def test_price_direction_is_detected(db, cp):
    up = alerts.create(db, cp, "gold", "price", {"level": 2700})
    down = alerts.create(db, cp, "XAUUSD", "price", {"level": 2600})
    assert up["params"]["direction"] == "above" and down["params"]["direction"] == "below"
    assert up["description"] == "XAUUSD price above 2700.0"
    assert up["warning"] == ""


def test_price_alert_fires_once_on_cross(db, cp):
    db.set_setting("language", "en")
    n = FakeNotifier()
    a = alerts.create(db, cp, "XAUUSD", "price", {"level": 2700}, note="breakout")
    assert alerts.check_once(db, cp, n) == []
    cp.bid = 2701.5
    assert alerts.check_once(db, cp, n) == [a["id"]]
    assert "XAUUSD price above 2700.0" in n.sent[0]["title"] and "breakout" in n.sent[0]["body"]
    cp.bid = 2705
    assert alerts.check_once(db, cp, n) == []           # fired alerts don't repeat
    assert alerts.get(db, a["id"])["status"] == "triggered"
    assert alerts.get(db, a["id"])["trigger_value"] == 2701.5


def test_already_true_condition_waits_for_fresh_event(db, cp):
    n = FakeNotifier()
    a = alerts.create(db, cp, "XAUUSD", "price", {"level": 2600, "op": "above"})  # already above
    assert a["warning"]
    assert alerts.check_once(db, cp, n) == []
    cp.bid = 2590
    alerts.check_once(db, cp, n)
    cp.bid = 2610
    assert alerts.check_once(db, cp, n) == [a["id"]]


def test_rearm(db, cp):
    n = FakeNotifier()
    a = alerts.create(db, cp, "XAUUSD", "price", {"level": 2700})
    cp.bid = 2710
    alerts.check_once(db, cp, n)
    cp.bid = 2650
    again = alerts.rearm(db, cp, a["id"])
    assert again["status"] == "active" and again["state"] == 0
    cp.bid = 2720
    assert alerts.check_once(db, cp, n) == [a["id"]]


def test_rsi_alert_uses_closed_candle(db, cp):
    n = FakeNotifier()
    cp.closes = list(np.linspace(2600, 2500, 100)) + [3000]   # forming candle spikes; closed ones fall
    a = alerts.create(db, cp, "XAUUSD", "rsi", {"timeframe": "H1", "op": "above", "value": 70})
    assert alerts.check_once(db, cp, n) == []                  # the spike is still forming -> ignored
    cp.closes = list(np.linspace(2600, 2500, 100)) + list(np.linspace(2500, 2600, 30)) + [2600]
    assert alerts.check_once(db, cp, n) == [a["id"]]
    assert "RSI" in n.sent[0]["body"]


def test_ema_and_macd_crosses(db, cp):
    n = FakeNotifier()
    falling = list(np.linspace(2700, 2500, 150))
    cp.closes = falling + [2500]
    ema = alerts.create(db, cp, "XAUUSD", "ema_cross", {"timeframe": "H4", "direction": "bullish",
                                                         "fast": 10, "slow": 30})
    macd = alerts.create(db, cp, "XAUUSD", "macd_cross", {"timeframe": "H4", "direction": "bullish"})
    below = alerts.create(db, cp, "XAUUSD", "price_vs_ema", {"timeframe": "H4", "op": "above", "period": 50})
    assert ema["description"] == "XAUUSD H4 EMA10/EMA30 bullish cross"
    assert alerts.check_once(db, cp, n) == []
    cp.closes = falling + list(np.linspace(2500, 2650, 40)) + [2650]
    assert set(alerts.check_once(db, cp, n)) == {ema["id"], macd["id"], below["id"]}


@pytest.mark.parametrize("kind,params,msg", [
    ("nope", {}, "Unknown alert kind"),
    ("price", {}, "'level' is required"),
    ("rsi", {"value": 150}, "between 0 and 100"),
    ("ema_cross", {"fast": 50, "slow": 20}, "fast must be smaller"),
    ("macd_cross", {"direction": "up"}, "bullish or bearish"),
    ("rsi", {"value": 70, "timeframe": "H7"}, "Unknown timeframe"),
])
def test_validation(db, cp, kind, params, msg):
    with pytest.raises(Exception, match=msg):
        alerts.create(db, cp, "XAUUSD", kind, params)


def test_market_error_is_recorded_not_fatal(db, cp, monkeypatch):
    n = FakeNotifier()
    a = alerts.create(db, cp, "XAUUSD", "price", {"level": 2700})
    from app.market import MarketDataError

    def boom(symbol):
        raise MarketDataError("terminal closed")
    monkeypatch.setattr(cp, "get_price", boom)
    assert alerts.check_once(db, cp, n) == []
    assert alerts.get(db, a["id"])["last_error"] == "terminal closed"


def test_alert_limit(db, cp, monkeypatch):
    monkeypatch.setattr(alerts, "MAX_ACTIVE", 2)
    alerts.create(db, cp, "XAUUSD", "price", {"level": 2700})
    alerts.create(db, cp, "XAUUSD", "price", {"level": 2800})
    with pytest.raises(alerts.AlertError, match="already have 2"):
        alerts.create(db, cp, "XAUUSD", "price", {"level": 2900})


def test_notification_in_arabic(db, cp):
    db.set_setting("language", "ar")
    n = FakeNotifier()
    a = alerts.create(db, cp, "XAUUSD", "price", {"level": 2700})
    assert a["description_ar"] == "XAUUSD السعر فوق 2700.0"
    cp.bid = 2701
    alerts.check_once(db, cp, n)
    assert n.sent[0]["title"] == "🔔 تنبيه: XAUUSD السعر فوق 2700.0"
    assert n.sent[0]["body"].startswith("الآن: price 2701")
    assert alerts.get(db, a["id"])["last_detail"] == "price 2701.0"
