"""Position sizing: worked examples you can check with a calculator."""
import pytest

from app.risk import RiskError, position_size, risk_reward


def test_gold_example(provider):
    # $10,000, 1% risk = $100. Gold SL $5 away = 500 ticks x $1 = $500 per lot -> 0.20 lots
    spec = provider.symbol_spec("XAUUSD")
    r = position_size(spec, 10_000, 1.0, entry=2650.0, stop_loss=2645.0)
    assert r["lots"] == pytest.approx(0.20)
    assert r["risk_money"] == 100
    assert r["actual_risk_money"] == pytest.approx(100.0)
    assert r["direction"] == "buy"


def test_eurusd_example(provider):
    # $5,000, 2% = $100. SL 25 pips = 250 ticks x $1 = $250/lot -> 0.40 lots
    spec = provider.symbol_spec("EURUSD")
    r = position_size(spec, 5_000, 2.0, entry=1.08000, stop_loss=1.08250)
    assert r["lots"] == pytest.approx(0.40)
    assert r["direction"] == "sell"


def test_rounds_down_never_over_risks(provider):
    spec = provider.symbol_spec("XAUUSD")
    r = position_size(spec, 10_000, 1.0, entry=2650.0, stop_loss=2643.0)  # $700/lot -> 0.1428
    assert r["lots"] == pytest.approx(0.14)
    assert r["actual_risk_money"] <= r["risk_money"]


def test_max_risk_limit_is_enforced(provider):
    spec = provider.symbol_spec("XAUUSD")
    r = position_size(spec, 10_000, 5.0, entry=2650, stop_loss=2645, max_risk_percent=2.0)
    assert r["risk_percent_used"] == 2.0
    assert r["lots"] == pytest.approx(0.40)
    assert any("above your limit" in w for w in r["warnings"])


def test_below_minimum_lot_returns_zero(provider):
    spec = provider.symbol_spec("XAUUSD")
    r = position_size(spec, 100, 0.5, entry=2650, stop_loss=2600)
    assert r["lots"] == 0
    assert r["warnings"]


def test_stock_whole_shares(provider):
    spec = provider.symbol_spec("AAPL")  # min 1, step 1
    r = position_size(spec, 10_000, 1.0, entry=230.0, stop_loss=225.0)  # $5/share -> 20 shares
    assert r["lots"] == 20


@pytest.mark.parametrize("kwargs", [
    dict(balance=0, risk_percent=1, entry=1, stop_loss=0.9),
    dict(balance=1000, risk_percent=0, entry=1, stop_loss=0.9),
    dict(balance=1000, risk_percent=1, entry=1, stop_loss=1),
])
def test_bad_inputs(provider, kwargs):
    with pytest.raises(RiskError):
        position_size(provider.symbol_spec("EURUSD"), **kwargs)


def test_risk_reward():
    assert risk_reward(100, 95, 110) == 2.0
    assert risk_reward(100, 100, 110) is None
