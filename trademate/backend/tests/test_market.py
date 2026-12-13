"""Mock provider behaviour and the MT5 adapter (with a fake MetaTrader5 module)."""
from types import SimpleNamespace

import numpy as np
import pytest

from app.market import MarketDataError, normalize_timeframe
from app.market.mt5 import MT5Provider


def test_aliases_arabic_and_english(provider):
    assert provider.resolve_symbol("الذهب") == "XAUUSD"
    assert provider.resolve_symbol("gold") == "XAUUSD"
    assert provider.resolve_symbol("btc/usd") == "BTCUSD"
    with pytest.raises(MarketDataError):
        provider.resolve_symbol("NOPE123")


def test_timeframes():
    assert normalize_timeframe("h1") == "H1"
    assert normalize_timeframe("4H") == "H4"
    with pytest.raises(MarketDataError):
        normalize_timeframe("H7")


def test_candles_valid_and_consistent(provider):
    for tf in ("M15", "H1", "D1"):
        df = provider.get_candles("XAUUSD", tf, 200)
        assert len(df) == 200
        assert (df["high"] >= df[["open", "close"]].max(axis=1)).all()
        assert (df["low"] <= df[["open", "close"]].min(axis=1)).all()
        assert df["time"].is_monotonic_increasing
    # All timeframes end at the same current price (no contradictions for the agent)
    last = {tf: provider.get_candles("XAUUSD", tf, 50)["close"].iloc[-1] for tf in ("M5", "H1", "H4")}
    assert len(set(last.values())) == 1


def test_mock_is_deterministic(provider):
    a = provider.get_candles("EURUSD", "H1", 100)
    b = provider.get_candles("EURUSD", "H1", 100)
    assert a.equals(b)


def test_price_bid_below_ask(provider):
    p = provider.get_price("EURUSD")
    assert p["bid"] < p["ask"]


# --- MT5 adapter with a fake module (the real one only exists on Windows) -------------
def fake_mt5():
    info = SimpleNamespace(description="Gold", digits=2, trade_contract_size=100, trade_tick_size=0.01,
                           trade_tick_value=1.0, volume_min=0.01, volume_max=50, volume_step=0.01,
                           currency_profit="USD", name="XAUUSD.m")
    rates = np.array([(1764000000 + i * 3600, 2600 + i, 2602 + i, 2599 + i, 2601 + i, 50, 10, 0)
                      for i in range(60)],
                     dtype=[("time", "i8"), ("open", "f8"), ("high", "f8"), ("low", "f8"),
                            ("close", "f8"), ("tick_volume", "i8"), ("spread", "i4"), ("real_volume", "i8")])
    m = SimpleNamespace(
        TIMEFRAME_H1=16385,
        terminal_info=lambda: SimpleNamespace(connected=True),
        initialize=lambda **kw: True,
        last_error=lambda: (0, "ok"),
        account_info=lambda: SimpleNamespace(server="Amana-Demo", trade_mode=0),
        symbol_info=lambda s: info if s == "XAUUSD.m" else None,
        symbols_get=lambda pattern=None: [info],
        symbol_select=lambda s, on: True,
        symbol_info_tick=lambda s: SimpleNamespace(bid=2660.10, ask=2660.40, time=1764000000),
        copy_rates_from_pos=lambda s, tf, start, n: rates[-n:],
    )
    return m


def test_mt5_adapter_with_suffix():
    p = MT5Provider(symbol_suffix=".m", module=fake_mt5())
    assert p.resolve_symbol("gold") == "XAUUSD.m"
    price = p.get_price("XAUUSD")
    assert price["bid"] == 2660.10 and price["spread"] == pytest.approx(0.30)
    df = p.get_candles("XAUUSD", "H1", 60)
    assert list(df.columns) == ["time", "open", "high", "low", "close", "volume"]
    assert len(df) == 60
    spec = p.symbol_spec("XAUUSD")
    assert spec.contract_size == 100 and spec.tick_value == 1.0
    assert p.status()["account_type"] == "demo"


def test_mt5_adapter_searches_when_suffix_unknown():
    p = MT5Provider(module=fake_mt5())  # no suffix configured -> falls back to search
    assert p.resolve_symbol("XAUUSD") == "XAUUSD.m"


def test_different_counts_give_the_same_recent_candles(provider):
    """Regression: 100 and 300 candles used to be two different fake histories."""
    a = provider.get_candles("XAUUSD", "H1", 100)
    b = provider.get_candles("XAUUSD", "H1", 300).tail(100).reset_index(drop=True)
    assert a.equals(b)


def test_mt5_no_live_quote_uses_last_close_never_zero():
    """Weekend / fresh symbol: MT5 returns bid=ask=0. We must not hand 0 to the AI."""
    m = fake_mt5()
    m.TIMEFRAME_M1 = 1
    m.symbol_info_tick = lambda s: SimpleNamespace(bid=0.0, ask=0.0, time=0)
    p = MT5Provider(symbol_suffix=".m", module=m)
    price = p.get_price("XAUUSD")
    assert price["bid"] == 2660.0 and price["market_open"] is False   # last rate's close
    assert "LAST CLOSE" in price["note"]


def test_mt5_no_quote_and_no_history_is_an_error():
    m = fake_mt5()
    m.TIMEFRAME_M1 = 1
    m.symbol_info_tick = lambda s: None
    m.copy_rates_from_pos = lambda s, tf, start, n: None
    with pytest.raises(MarketDataError, match="no candle history"):
        MT5Provider(symbol_suffix=".m", module=m).get_price("XAUUSD")


def test_mt5_retries_until_history_is_downloaded():
    """MT5 can first return old cached candles for a timeframe (found live: H4 stuck on Friday)."""
    m = fake_mt5()
    m.TIMEFRAME_H4 = 16388
    tick_time = 1_764_400_000
    m.symbol_info_tick = lambda s: SimpleNamespace(bid=2660.1, ask=2660.4, time=tick_time)
    def rates(last):
        return np.array([(last - (59 - i) * 14400, 1, 2, 0.5, 1.5, 5, 1, 0) for i in range(60)],
                        dtype=[("time", "i8"), ("open", "f8"), ("high", "f8"), ("low", "f8"), ("close", "f8"),
                               ("tick_volume", "i8"), ("spread", "i4"), ("real_volume", "i8")])
    calls = {"n": 0}
    def copy(s, tf, start, n):
        calls["n"] += 1
        return rates(tick_time - 3 * 86400 if calls["n"] < 3 else tick_time - 600)   # stale twice, then fresh
    m.copy_rates_from_pos = copy
    slept = []
    p = MT5Provider(symbol_suffix=".m", module=m, sleep=slept.append)
    df = p.get_candles("XAUUSD", "H4", 60)
    assert calls["n"] == 3 and len(slept) == 2 and "warning" not in df.attrs
    m.copy_rates_from_pos = lambda s, tf, start, n: rates(tick_time - 3 * 86400)   # never updates
    df = p.get_candles("XAUUSD", "H4", 60)
    assert "OUTDATED" in df.attrs["warning"]
