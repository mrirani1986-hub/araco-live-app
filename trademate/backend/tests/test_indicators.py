"""Indicator math checked against hand-computed / textbook values."""
import numpy as np
import pandas as pd
import pytest

from app import indicators as ind


def frame(closes, spread=1.0):
    c = pd.Series(closes, dtype=float)
    return pd.DataFrame({"time": pd.date_range("2026-01-01", periods=len(c), freq="h", tz="UTC"),
                         "open": c.shift(1).fillna(c.iloc[0]), "high": c + spread,
                         "low": c - spread, "close": c, "volume": 100})


def test_ema_matches_manual_formula():
    s = pd.Series([1, 2, 3, 4, 5], dtype=float)
    alpha = 2 / (3 + 1)
    expected = [1.0]
    for x in s[1:]:
        expected.append(alpha * x + (1 - alpha) * expected[-1])
    assert np.allclose(ind.ema(s, 3), expected)


def test_rsi_extremes_and_flat():
    up = pd.Series(np.arange(1, 50, dtype=float))
    down = pd.Series(np.arange(50, 1, -1, dtype=float))
    flat = pd.Series([10.0] * 40)
    assert ind.rsi(up).iloc[-1] == pytest.approx(100.0)
    assert ind.rsi(down).iloc[-1] == pytest.approx(0.0)
    assert ind.rsi(flat).iloc[-1] == pytest.approx(50.0)


def test_rsi_wilder_reference_value():
    # Classic Wilder example series (from "New Concepts in Technical Trading Systems")
    closes = [44.34, 44.09, 44.15, 43.61, 44.33, 44.83, 45.10, 45.42, 45.84, 46.08,
              45.89, 46.03, 45.61, 46.28, 46.28, 46.00, 46.03, 46.41, 46.22, 45.64]
    r = ind.rsi(pd.Series(closes))
    assert pd.isna(r.iloc[13])                       # not enough data yet
    # Textbook values (StockCharts) are 70.53 and 66.32; inputs here are rounded to
    # 2 decimals, which moves the result by under 0.1.
    assert r.iloc[14] == pytest.approx(70.53, abs=0.1)
    assert r.iloc[15] == pytest.approx(66.32, abs=0.1)


def test_macd_positive_in_uptrend():
    m = ind.macd(pd.Series(np.linspace(100, 200, 120)))
    assert m["macd"].iloc[-1] > 0
    assert np.isclose(m["hist"].iloc[-1], m["macd"].iloc[-1] - m["signal"].iloc[-1])


def test_atr_constant_range():
    df = frame([100.0] * 50, spread=2.0)  # every bar 98-102 -> true range 4
    assert ind.atr(df).iloc[-1] == pytest.approx(4.0)


def test_support_resistance_finds_obvious_levels():
    # Oscillate between ~90 and ~110 several times, end in the middle at 100
    wave = list(np.concatenate([np.linspace(90, 110, 12), np.linspace(110, 90, 12)] * 5)) + [100.0]
    df = frame(wave, spread=0.2)
    levels = ind.support_resistance(df, atr_value=2.0)
    assert levels["support"] and levels["resistance"]
    assert levels["support"][0]["price"] == pytest.approx(89.8, abs=0.5)
    assert levels["resistance"][0]["price"] == pytest.approx(110.2, abs=0.5)
    assert levels["resistance"][0]["touches"] >= 3


def test_compute_all_on_mock_data(provider):
    df = provider.get_candles("XAUUSD", "H1", 300)
    out = ind.compute_all(df, digits=2)
    assert out["last_close"] == round(df["close"].iloc[-1], 2)
    assert 0 <= out["rsi14"] <= 100
    assert out["atr14"] > 0
    assert out["trend"] in {"strong uptrend", "strong downtrend", "uptrend", "downtrend", "range / unclear"}
    for lv in out["levels"]["support"]:
        assert lv["price"] < out["last_close"]
    for lv in out["levels"]["resistance"]:
        assert lv["price"] > out["last_close"]


def test_compute_all_needs_enough_data():
    with pytest.raises(ValueError):
        ind.compute_all(frame([1.0] * 30))


def test_trend_label_rules():
    assert ind.trend_label(110, 105, 100, 95, 1) == "strong uptrend"
    assert ind.trend_label(90, 95, 100, 105, -1) == "strong downtrend"
    assert ind.trend_label(101, 100.5, 100, None, 0) == "uptrend"
