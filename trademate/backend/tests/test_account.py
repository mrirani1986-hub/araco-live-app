"""Phase 4: read-only account, positions, risk warnings, MT5 history import."""
import json
from pathlib import Path
from types import SimpleNamespace

import pytest

from app import journal, risk_monitor
from app.agent.tools import AGENT_VERSIONS, CURRENT_AGENT_VERSION, ToolContext, run_tool
from app.market import MarketDataError
from app.market.mock import MockAccountProvider, MockProvider
from app.market.mt5 import MT5Provider

from .conftest import FIXED_NOW
from .test_market import fake_mt5


@pytest.fixture
def acct():
    return MockAccountProvider(now=FIXED_NOW)


class Controlled(MockAccountProvider):
    """Account whose positions / numbers the test sets directly."""

    def __init__(self):
        super().__init__(now=FIXED_NOW)
        self.pos = []
        self.closed = []
        self.acc = {"login": 1, "server": "T", "currency": "USD", "name": "", "balance": 10_000.0,
                    "equity": 10_000.0, "margin": 100.0, "free_margin": 9_900.0, "margin_level": 10_000.0,
                    "leverage": 100, "profit": 0.0, "account_type": "demo"}

    def positions(self):
        return [dict(p) for p in self.pos]

    def account_info(self):
        return dict(self.acc)

    def closed_positions(self, days=7):
        return list(self.closed)


def pos(ticket=1, symbol="XAUUSD", direction="buy", volume=0.1, open_=2650.0, sl=2640.0, profit=0.0):
    return {"ticket": ticket, "symbol": symbol, "direction": direction, "volume": volume, "price_open": open_,
            "sl": sl, "tp": None, "price_current": open_, "profit": profit, "swap": 0.0, "opened_at": "x"}


def keys(snap):
    return sorted(w["key"].split(":")[0] for w in snap["warnings"])


# --- risk numbers & warnings -----------------------------------------------------------------
def test_snapshot_with_mock_account(db, acct):
    s = risk_monitor.snapshot(db, acct)
    gold, eur = s["positions"]
    assert gold["risk_money"] == 200.0 and gold["risk_percent"] == 2.0    # 20$ x 0.1 lot = $200
    assert eur["risk_money"] is None                                       # no stop-loss
    assert keys(s) == ["no_sl"] and s["warnings"][0]["level"] == "critical"
    assert s["totals"]["open_risk_money"] == 200.0 and s["totals"]["has_unprotected"]
    assert {e["symbol"]: e["net_volume"] for e in s["exposure"]} == {"XAUUSD": 0.1, "EURUSD": -0.5}
    assert s["source"] == "MOCK" and s["account"]["account_type"] == "demo"


def test_trade_total_and_count_limits(db):
    c = Controlled()
    c.pos = [pos(1, sl=2620.0), pos(2, sl=2640.0), pos(3, direction="sell", open_=2650, sl=2660.0)]
    db.set_setting("max_risk_percent", 2.0)
    db.set_setting("max_total_risk_percent", 4.0)
    db.set_setting("max_open_positions", 2)
    s = risk_monitor.snapshot(db, c)
    # risks: 30$*0.1=300 (3%), 100 (1%), 100 (1%) -> total 5%
    assert [p["risk_percent"] for p in s["positions"]] == [3.0, 1.0, 1.0]
    assert keys(s) == ["max_positions", "total_risk", "trade_risk"]


def test_stop_beyond_entry_is_zero_risk(db):
    c = Controlled()
    c.pos = [pos(sl=2655.0)]  # buy with stop above entry = profit locked in
    s = risk_monitor.snapshot(db, c)
    assert s["positions"][0]["risk_money"] == 0.0 and s["warnings"] == []


def test_daily_loss_and_margin(db):
    c = Controlled()
    c.pos = [pos(profit=-150.0)]
    c.closed = [{"profit": -200.0, "closed_at": FIXED_NOW.strftime("%Y-%m-%d") + " 10:00"},
                {"profit": 999.0, "closed_at": "2000-01-01 10:00"}]          # not today: ignored
    c.acc.update(balance=9_800.0, margin_level=150.0)
    from datetime import datetime
    s = risk_monitor.snapshot(db, c, now=datetime(FIXED_NOW.year, FIXED_NOW.month, FIXED_NOW.day, 15))
    assert s["daily"]["realized"] == -200.0 and s["daily"]["total"] == -350.0
    assert s["daily"]["percent"] == -3.5                                       # of the 10,000 start
    assert keys(s) == ["daily_loss", "margin_low"]
    c.acc["margin_level"] = 80.0
    assert "margin_critical" in keys(risk_monitor.snapshot(db, c))


def test_requires_account_source(db):
    with pytest.raises(MarketDataError, match="MARKET_PROVIDER=mt5"):
        risk_monitor.snapshot(db, MockProvider())


def test_notifies_once_per_new_warning(db):
    class N:
        def __init__(self):
            self.sent = []

        def notify(self, title, body, **kw):
            self.sent.append((title, body))
    c, n = Controlled(), N()
    db.set_setting("language", "en")
    c.pos = [pos(sl=None)]
    assert len(risk_monitor.check_and_notify(db, c, n)) == 1
    assert n.sent[0][0].startswith("⛔") and "NO stop-loss" in n.sent[0][1]
    risk_monitor.check_and_notify(db, c, n)
    assert len(n.sent) == 1                       # same warning: no repeat
    c.pos = [pos(sl=2640.0)]
    risk_monitor.check_and_notify(db, c, n)        # resolved
    c.pos = [pos(sl=None)]
    risk_monitor.check_and_notify(db, c, n)        # appears again -> notify again
    assert len(n.sent) == 2
    db.set_setting("risk_notifications", False)
    c.pos = [pos(ticket=9, sl=None)]
    risk_monitor.check_and_notify(db, c, n)
    assert len(n.sent) == 2


# --- import closed trades into the journal -------------------------------------------------------
def test_import_closed_positions(db, acct):
    assert journal.import_closed(db, acct, days=7) == 3
    rows = {r["mt5_position_id"]: r for r in db.all("SELECT * FROM journal_trades")}
    assert rows[501]["r_multiple"] == 2.0 and rows[501]["pnl"] == 196.5 and rows[501]["source"] == "mt5"
    assert rows[501]["risk_money"] == 100.0
    assert rows[502]["r_multiple"] == -1.0 and rows[502]["pnl"] == -62.1
    assert rows[503]["r_multiple"] is None and rows[503]["pnl"] == 48.9      # no SL -> no R
    assert journal.import_closed(db, acct, days=7) == 0                      # never twice
    assert journal.period_stats(db, "all")["closed_trades"] == 3


def test_import_needs_account(db):
    with pytest.raises(journal.JournalError):
        journal.import_closed(db, MockProvider())


# --- MT5 adapter (fake MetaTrader5 module) --------------------------------------------------------
def mt5_with_account():
    m = fake_mt5()
    m.account_info = lambda: SimpleNamespace(login=7, server="AmanaCapital-Demo", currency="USD", name="M",
                                             balance=5000.0, equity=5100.0, margin=200.0, margin_free=4900.0,
                                             margin_level=2550.0, leverage=500, profit=100.0, trade_mode=0)
    m.positions_get = lambda: [SimpleNamespace(ticket=11, symbol="XAUUSD.m", type=1, volume=0.2, price_open=2700.0,
                                               sl=0.0, tp=2650.0, price_current=2690.0, profit=200.0, swap=-1.5,
                                               time=1764000000)]

    def deal(ticket, pid, typ, entry, vol, price, profit=0.0, t=1764000000):
        return SimpleNamespace(ticket=ticket, position_id=pid, type=typ, entry=entry, volume=vol, price=price,
                               profit=profit, commission=-0.7, swap=0.0, fee=0.0, symbol="XAUUSD.m", time=t)
    m.history_deals_get = lambda a, b: [
        SimpleNamespace(ticket=1, position_id=0, type=2, entry=0, volume=0, price=0, profit=1000, commission=0,
                        swap=0, fee=0, symbol="", time=1763990000),                 # balance deposit: skipped
        deal(2, 77, 0, 0, 0.1, 2650.0, t=1764000000),                               # buy in
        deal(3, 77, 1, 1, 0.05, 2660.0, profit=50, t=1764003600),                   # partial out
        deal(4, 77, 1, 1, 0.05, 2670.0, profit=100, t=1764007200),                  # final out
        deal(5, 88, 1, 0, 0.1, 2680.0, t=1764010000),                               # sell in, still open
    ]
    m.history_orders_get = lambda position=None: [SimpleNamespace(sl=2640.0, tp=2680.0)] if position == 77 else []
    return m


def test_mt5_account_positions_history():
    p = MT5Provider(symbol_suffix=".m", module=mt5_with_account())
    a = p.account_info()
    assert a["account_type"] == "demo" and a["free_margin"] == 4900.0 and a["leverage"] == 500
    (po,) = p.positions()
    assert po["direction"] == "sell" and po["sl"] is None and po["tp"] == 2650.0
    (c,) = p.closed_positions(7)
    assert c["position_id"] == 77 and c["direction"] == "buy" and c["volume"] == 0.1
    assert c["exit"] == pytest.approx(2665.0)                 # volume-weighted exit
    assert c["profit"] == pytest.approx(150 - 0.7 * 3)        # profit + commissions of all 3 deals
    assert c["stop_loss"] == 2640.0


def test_position_size_uses_real_balance(db, settings):
    p = MT5Provider(symbol_suffix=".m", module=mt5_with_account())
    out, err = run_tool(ToolContext(db, p, settings), "calc_position_size",
                        {"symbol": "XAUUSD", "entry": 2650, "stop_loss": 2640, "risk_percent": 1})
    data = json.loads(out)
    assert not err and data["balance"] == 5000.0 and data["balance_source"] == "MT5 account balance"
    assert data["lots"] == 0.05      # 1% of 5000 = $50; 10$ stop = 1000 ticks x $1 = $1000 per lot


# --- agent tools, API, read-only guarantee ------------------------------------------------------------
def test_agent_v4_tools(db, acct, settings):
    names = {t["name"] for t in AGENT_VERSIONS[CURRENT_AGENT_VERSION][0]}
    assert {"get_account", "get_positions"} <= names
    out, err = run_tool(ToolContext(db, acct, settings), "get_positions", {})
    data = json.loads(out)
    assert not err and len(data["positions"]) == 2 and "NO stop-loss" in data["warnings"][0]
    out, err = run_tool(ToolContext(db, acct, settings), "get_account", {})
    assert json.loads(out)["account"]["server"] == "MOCK-Demo"
    out, err = run_tool(ToolContext(db, MockProvider(), settings), "get_account", {})
    assert err and "MARKET_PROVIDER=mt5" in json.loads(out)["error"]


def test_account_api(settings):
    from fastapi.testclient import TestClient

    from app import auth
    from app.main import create_app

    from .conftest import PASSWORD, PIN
    from .fakes import FakeHttp
    app = create_app(settings, provider=MockAccountProvider(now=FIXED_NOW), client=None, http=FakeHttp())
    auth.set_credentials(app.state.db, PASSWORD, PIN)
    c = TestClient(app, base_url="https://testserver")
    c.headers["x-trademate"] = "1"
    c.post("/api/login", json={"password": PASSWORD, "pin": PIN})
    s = c.get("/api/account").json()
    assert s["account"]["balance"] == 10_000.0 and len(s["positions"]) == 2
    assert c.post("/api/journal-import?days=7").json() == {"added": 3}
    assert c.put("/api/settings", json={"max_open_positions": 1, "max_daily_loss_percent": 2.5}).status_code == 200
    st = c.get("/api/settings").json()
    assert st["limits"]["max_open_positions"] == 1 and st["account_supported"] is True
    assert "max_positions" in [w["key"] for w in c.get("/api/account").json()["warnings"]]


def test_no_order_code_exists_yet():
    """Phase 4 is read-only: no file in the app may call MT5's order_send."""
    app_dir = Path(__file__).resolve().parents[1] / "app"
    offenders = [p.name for p in app_dir.rglob("*.py") if "order_send(" in p.read_text(encoding="utf-8")]
    assert offenders == []


def test_mt5_skips_reversed_positions():
    """Netting accounts can reverse a position in one deal (entry=2). Skip it rather than guess."""
    m = mt5_with_account()
    base = m.history_deals_get(None, None)

    def deal(ticket, entry, typ, price):
        return SimpleNamespace(ticket=ticket, position_id=99, type=typ, entry=entry, volume=0.1, price=price,
                               profit=10.0, commission=0.0, swap=0.0, fee=0.0, symbol="XAUUSD.m", time=1764000000)
    m.history_deals_get = lambda a, b: base + [deal(20, 0, 0, 2600.0), deal(21, 2, 1, 2610.0), deal(22, 1, 0, 2605.0)]
    ids = [c["position_id"] for c in MT5Provider(symbol_suffix=".m", module=m).closed_positions(7)]
    assert ids == [77]
