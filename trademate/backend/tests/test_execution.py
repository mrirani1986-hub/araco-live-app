"""Phase 5: order tickets, hard limits, user confirmation, kill switch, MT5 order requests."""
import json
from datetime import datetime, timedelta, timezone
from types import SimpleNamespace

import pytest

from app import execution
from app.agent.tools import AGENT_VERSIONS, CURRENT_AGENT_VERSION, ToolContext, run_tool
from app.market.mock import MockAccountProvider, MockProvider
from app.market.mt5 import MT5Provider
from app.market.trader import MT5Trader, make_trader

from .conftest import FIXED_NOW
from .test_market import fake_mt5


class N:
    def __init__(self):
        self.sent = []

    def notify(self, title, body, **kw):
        self.sent.append((title, body))


@pytest.fixture
def acct():
    p = MockAccountProvider(now=FIXED_NOW)
    p.closed_samples.add(1001)   # drop the sample EURUSD position that has no stop-loss
    return p


@pytest.fixture
def on(db):
    execution.set_enabled(db, True)
    return db


def gold_price(p):
    return p.get_price("XAUUSD")


def propose(db, p, settings, **kw):
    data = {"symbol": "XAUUSD", "direction": "buy"}
    data.update(kw)
    return execution.propose(db, p, make_trader(p), settings, data)


def failed(t):
    return [c["name"] for c in t["checks"] if not c["ok"]]


# --- hard limits ----------------------------------------------------------------------------------
def test_off_by_default(db, acct, settings):
    ask = gold_price(acct)["ask"]
    t = propose(db, acct, settings, stop_loss=ask - 10)
    assert t["status"] == "rejected" and failed(t) == ["trading_enabled"]


def test_proposal_sized_from_risk(on, acct, settings):
    ask = gold_price(acct)["ask"]
    t = propose(on, acct, settings, stop_loss=round(ask - 10, 2), take_profit=round(ask + 25, 2))
    assert t["status"] == "proposed", failed(t)
    assert t["volume"] == 0.1 and t["risk_money"] == pytest.approx(100.0, abs=1)    # 1% of 10,000
    assert t["rr"] == 2.5 and t["account_type"] == "demo"


@pytest.mark.parametrize("kw,expect", [
    (dict(stop_loss=None), "stop_loss"),
    (dict(stop_loss=+10), "stop_loss"),                    # buy with SL above price
    (dict(stop_loss=-10, take_profit=-20), "take_profit"),
    (dict(stop_loss=-10, volume=0.5), "risk_per_trade"),   # 5% > 2%
    (dict(stop_loss=-10, volume=0.013), "volume"),         # not a multiple of 0.01
    (dict(symbol="BTCUSD", stop_loss=-500), "symbol_allowed"),
])
def test_rejections(on, acct, settings, kw, expect):
    base = gold_price(acct)["ask"] if kw.get("symbol", "XAUUSD") == "XAUUSD" else acct.get_price("BTCUSD")["ask"]
    for k in ("stop_loss", "take_profit"):
        if kw.get(k) is not None:
            kw[k] = round(base + kw[k], 2)
    t = propose(on, acct, settings, **kw)
    assert t["status"] == "rejected" and expect in failed(t)


def test_total_risk_positions_and_daily_limits(on, acct, settings):
    ask = gold_price(acct)["ask"]
    on.set_setting("max_total_risk_percent", 2.5)     # existing gold position already risks 2%
    assert "total_risk" in failed(propose(on, acct, settings, stop_loss=ask - 10))
    on.set_setting("max_total_risk_percent", 50)
    on.set_setting("max_open_positions", 1)
    assert "open_positions" in failed(propose(on, acct, settings, stop_loss=ask - 10))
    on.set_setting("max_open_positions", 5)
    acct.closed_positions = lambda days=7: [{"profit": -400.0, "closed_at": datetime.now().strftime("%Y-%m-%d 09:00")}]
    assert "daily_loss" in failed(propose(on, acct, settings, stop_loss=ask - 10))


def test_unprotected_position_blocks_new_orders(on, settings):
    p = MockAccountProvider(now=FIXED_NOW)              # includes EURUSD without stop-loss
    t = propose(on, p, settings, stop_loss=gold_price(p)["ask"] - 10)
    assert "total_risk" in failed(t)


def test_market_closed(on, acct, settings, monkeypatch):
    real = acct.get_price
    monkeypatch.setattr(acct, "get_price", lambda s: {**real(s), "market_open": False})
    assert "market_open" in failed(propose(on, acct, settings, stop_loss=gold_price(acct)["ask"] - 10))


def test_no_account_source(on, settings):
    t = execution.propose(on, MockProvider(), None, settings, {"symbol": "XAUUSD", "direction": "buy", "stop_loss": 1})
    assert "account" in failed(t)


# --- confirmation ----------------------------------------------------------------------------------
def test_confirm_executes_and_notifies(on, acct, settings):
    n = N()
    t = propose(on, acct, settings, stop_loss=gold_price(acct)["ask"] - 10)
    before = len(acct.positions())
    done = execution.confirm(on, acct, make_trader(acct), settings, n, t["id"])
    assert done["status"] == "executed" and done["result"]["price"] is not None
    assert len(acct.positions()) == before + 1
    assert n.sent[0][0].startswith("✅")
    names = [r["name"] for r in on.all("SELECT name FROM audit_log WHERE kind='order' ORDER BY id")]
    assert names == ["order_proposed", "order_confirmed", "order_executed"]
    with pytest.raises(execution.ExecutionError, match="executed"):
        execution.confirm(on, acct, make_trader(acct), settings, n, t["id"])   # never twice


def test_recheck_on_confirm(on, acct, settings):
    t = propose(on, acct, settings, stop_loss=gold_price(acct)["ask"] - 10)
    execution.set_enabled(on, False)                                     # limits changed meanwhile
    done = execution.confirm(on, acct, make_trader(acct), settings, N(), t["id"])
    assert done["status"] == "rejected" and "trading_enabled" in failed(done)


def test_expired_and_cancelled(on, acct, settings):
    t = propose(on, acct, settings, stop_loss=gold_price(acct)["ask"] - 10)
    past = (datetime.now(timezone.utc) - timedelta(seconds=1)).strftime("%Y-%m-%d %H:%M:%S")
    on.execute("UPDATE order_tickets SET expires_at=? WHERE id=?", (past, t["id"]))
    with pytest.raises(execution.ExecutionError, match="expired"):
        execution.confirm(on, acct, make_trader(acct), settings, N(), t["id"])
    t2 = propose(on, acct, settings, stop_loss=gold_price(acct)["ask"] - 10)
    assert execution.cancel(on, t2["id"])["status"] == "cancelled"


def test_real_account_needs_env_flag_and_pin(on, settings):
    p = MockAccountProvider(now=FIXED_NOW)
    p.closed_samples.add(1001)
    real_info = p.account_info
    p.account_info = lambda: {**real_info(), "account_type": "real"}
    t = propose(on, p, settings, stop_loss=gold_price(p)["ask"] - 10)
    assert "account_type" in failed(t)
    settings.allow_real_trading = True
    t = propose(on, p, settings, stop_loss=gold_price(p)["ask"] - 10)
    assert t["status"] == "proposed"
    assert "pin" in failed(execution.confirm(on, p, make_trader(p), settings, N(), t["id"], pin_ok=False))
    t = propose(on, p, settings, stop_loss=gold_price(p)["ask"] - 10)
    assert execution.confirm(on, p, make_trader(p), settings, N(), t["id"], pin_ok=True)["status"] == "executed"


def test_kill_switch(on, acct, settings):
    n = N()
    t = propose(on, acct, settings, stop_loss=gold_price(acct)["ask"] - 10)
    execution.confirm(on, acct, make_trader(acct), settings, n, t["id"])
    pending = propose(on, acct, settings, stop_loss=gold_price(acct)["ask"] - 10)
    r = execution.kill_switch(on, acct, make_trader(acct), n)
    assert len(r["closed"]) == 2 and r["failed"] == [] and acct.positions() == []
    assert not execution.enabled(on)
    assert execution.get(on, pending["id"])["status"] == "cancelled"
    assert n.sent[-1][0].startswith("🛑")


# --- the AI can propose but never confirm -------------------------------------------------------------
def test_agent_can_only_propose(on, acct, settings):
    names = {t["name"] for t in AGENT_VERSIONS[CURRENT_AGENT_VERSION][0]}
    assert {"propose_order", "execute_order"} <= names
    assert not any("confirm" in n for n in names)
    ctx = ToolContext(on, acct, settings)
    out, err = run_tool(ctx, "propose_order", {"symbol": "gold", "direction": "buy",
                                               "stop_loss": gold_price(acct)["ask"] - 10, "reason": "pullback"})
    t = json.loads(out)
    assert not err and t["status"] == "proposed" and "tap Confirm" in t["next_step"]
    before = len(acct.positions())
    out, _ = run_tool(ctx, "execute_order", {"ticket_id": t["id"]})
    assert json.loads(out)["status"] == "proposed" and len(acct.positions()) == before   # nothing sent
    assert execution.get(on, t["id"])["created_by"] == "agent"


def test_agent_ticket_link_in_chat(on, acct, settings):
    from app.agent.loop import Agent, user_content

    from .conftest import FakeClient, text_response, tool_use_response
    cid = on.execute("INSERT INTO conversations(mode, model, agent_version) VALUES ('analysis', ?, 5)",
                     (settings.model_analysis,)).lastrowid
    fake = FakeClient([tool_use_response([("o", "propose_order", {"symbol": "XAUUSD", "direction": "buy",
                                                                  "stop_loss": gold_price(acct)["ask"] - 10})]),
                       text_response("Review the ticket and tap Confirm.")])
    res = Agent(on, fake, settings, acct).run_turn(cid, user_content("buy gold", None, None))
    assert res.tools[0]["ticket_id"] == 1


# --- API ------------------------------------------------------------------------------------------------
def test_api(settings):
    from fastapi.testclient import TestClient

    from app import auth
    from app.main import create_app

    from .conftest import PASSWORD, PIN
    from .fakes import FakeHttp
    p = MockAccountProvider(now=FIXED_NOW)
    p.closed_samples.add(1001)
    app = create_app(settings, provider=p, client=None, http=FakeHttp())
    auth.set_credentials(app.state.db, PASSWORD, PIN)
    c = TestClient(app, base_url="https://testserver")
    c.headers["x-trademate"] = "1"
    c.post("/api/login", json={"password": PASSWORD, "pin": PIN})
    assert c.get("/api/execution").json()["enabled"] is False
    assert c.put("/api/execution", json={"enabled": True, "pin": "0000"}).status_code == 403
    assert c.put("/api/execution", json={"enabled": True, "pin": PIN}).json()["enabled"] is True
    r = c.put("/api/execution", json={"allowed_symbols": ["gold", "eurusd", "XAUUSD"]}).json()
    assert r["allowed_symbols"] == ["XAUUSD", "EURUSD"]
    ask = p.get_price("XAUUSD")["ask"]
    t = c.post("/api/orders", json={"symbol": "XAUUSD", "direction": "buy", "stop_loss": ask - 10}).json()
    assert t["status"] == "proposed"
    assert c.post(f"/api/orders/{t['id']}/confirm", json={}).json()["status"] == "executed"
    assert c.get("/api/settings").json()["execution_enabled"] is True
    k = c.post("/api/kill-switch").json()
    assert k["trading_enabled"] is False and len(k["closed"]) == 2
    assert c.get(f"/api/orders/{t['id']}").json()["status"] == "executed"


# --- MT5 request details (fake MetaTrader5 module) ------------------------------------------------------------
def mt5_trading():
    m = fake_mt5()
    sent = []
    m.TRADE_ACTION_DEAL, m.ORDER_TYPE_BUY, m.ORDER_TYPE_SELL = 1, 0, 1
    m.ORDER_TIME_GTC, m.ORDER_FILLING_FOK, m.ORDER_FILLING_IOC, m.ORDER_FILLING_RETURN = 0, 0, 1, 2
    m.TRADE_RETCODE_DONE, m.TRADE_RETCODE_PLACED = 10009, 10008
    info = m.symbol_info("XAUUSD.m")
    info.filling_mode = 2                                   # IOC allowed
    m.order_check = lambda req: SimpleNamespace(retcode=0, comment="Done")

    def send(req):
        sent.append(req)
        return SimpleNamespace(retcode=10009, comment="Request executed", order=555, deal=777,
                               price=req["price"], volume=req["volume"])
    m.order_send = send
    m.positions_get = lambda ticket=None: [SimpleNamespace(ticket=555, symbol="XAUUSD.m", type=0, volume=0.05)]
    return m, sent


def test_mt5_market_order_request():
    m, sent = mt5_trading()
    tr = MT5Trader(MT5Provider(symbol_suffix=".m", module=m))
    r = tr.market_order("XAUUSD", "buy", 0.05, 2650.0, 2700.0)
    assert r.ok and r.ticket == 555 and r.price == 2660.40
    req = sent[0]
    assert req["type"] == 0 and req["price"] == 2660.40 and req["sl"] == 2650.0 and req["tp"] == 2700.0
    assert req["magic"] == 260505 and req["comment"] == "TradeMate" and req["type_filling"] == 1


def test_mt5_close_and_rejections():
    m, sent = mt5_trading()
    tr = MT5Trader(MT5Provider(symbol_suffix=".m", module=m))
    r = tr.close_position(555)
    assert r.ok and sent[0]["position"] == 555 and sent[0]["type"] == 1          # sell to close a buy
    m.order_send = lambda req: SimpleNamespace(retcode=10019, comment="No money", order=0, deal=0, price=0, volume=0)
    r = tr.market_order("XAUUSD", "buy", 0.05, 2650.0, None)
    assert not r.ok and "No money" in r.message
    m.order_check = lambda req: SimpleNamespace(retcode=10014, comment="Invalid volume")
    assert "Invalid volume" in tr.market_order("XAUUSD", "buy", 0.05, 2650.0, None).message


def test_ticket_can_only_be_sent_once_even_with_concurrent_confirms(on, acct, settings):
    import threading
    t = propose(on, acct, settings, stop_loss=gold_price(acct)["ask"] - 10)
    trader = make_trader(acct)
    sent = []
    real = trader.market_order

    def slow_order(*a):
        import time
        time.sleep(0.05)
        sent.append(1)
        return real(*a)
    trader.market_order = slow_order
    results = []

    def go():
        try:
            results.append(execution.confirm(on, acct, trader, settings, N(), t["id"])["status"])
        except execution.ExecutionError as e:
            results.append(str(e))
    threads = [threading.Thread(target=go) for _ in range(4)]
    [th.start() for th in threads]
    [th.join() for th in threads]
    assert len(sent) == 1 and results.count("executed") == 1


# --- market-closed detection & MT5's own switches (found in the first live test) ---------------
def test_mt5_detects_stale_weekend_quote(tmp_path):
    m, _ = mt5_trading()
    clock = {"t": 1_764_000_000 - 2 * 3600}               # real UTC; the server clock runs 2h ahead
    ticks = {"t": 1_764_000_000}                          # server-time tick stamp
    m.symbol_info_tick = lambda s: SimpleNamespace(bid=2660.10, ask=2660.40, time=ticks["t"])
    p = MT5Provider(symbol_suffix=".m", module=m, state_dir=tmp_path, clock=lambda: clock["t"])
    assert p.get_price("XAUUSD")["market_open"] is True          # offset unknown: let the broker decide
    clock["t"] += 5
    ticks["t"] += 5                                               # price moved -> live -> learn offset
    assert p.get_price("XAUUSD")["market_open"] is True and p.server_offset == 2 * 3600
    assert (tmp_path / "mt5_server_offset.txt").read_text() == "7200"
    clock["t"] += 36 * 3600                                       # weekend: quote frozen
    q = p.get_price("XAUUSD")
    assert q["market_open"] is False and "closed" in q["note"]
    p2 = MT5Provider(symbol_suffix=".m", module=m, state_dir=tmp_path, clock=lambda: clock["t"])
    assert p2.get_price("XAUUSD")["market_open"] is False         # offset remembered after restart
    p3 = MT5Provider(symbol_suffix=".m", module=m, server_offset_hours=2, clock=lambda: clock["t"])
    assert p3.get_price("XAUUSD")["market_open"] is False         # or set in .env


def test_algo_trading_switch_checked_before_confirm(on, acct, settings):
    acct.trading_permissions = lambda: {"algo_trading": False, "account_trade_allowed": True, "expert_allowed": True}
    t = propose(on, acct, settings, stop_loss=gold_price(acct)["ask"] - 10)
    assert t["status"] == "rejected" and failed(t) == ["mt5_algo_trading"]
    assert "Algo Trading" in [c["detail"] for c in t["checks"] if not c["ok"]][0]
    acct.trading_permissions = lambda: {"algo_trading": True, "account_trade_allowed": True, "expert_allowed": True}
    assert propose(on, acct, settings, stop_loss=gold_price(acct)["ask"] - 10)["status"] == "proposed"


# --- safety fixes 7.1: kill switch when MT5 can't list positions; lost order replies -----------------
@pytest.fixture
def no_wait(monkeypatch):
    monkeypatch.setattr(execution, "_sleep", lambda s: None)


def test_kill_switch_when_positions_cant_be_read(on, acct, settings, monkeypatch, no_wait):
    from app.market import MarketDataError
    on.set_setting("language", "en")
    calls = []

    def broken():
        calls.append(1)
        raise MarketDataError("Could not read positions (IPC timeout)")
    monkeypatch.setattr(acct, "positions", broken)
    n = N()
    r = execution.kill_switch(on, acct, make_trader(acct), n)          # must not raise
    assert not execution.enabled(on) and r["trading_enabled"] is False
    assert r["closed"] == [] and "IPC timeout" in r["positions_error"]
    assert len(calls) == execution.POSITION_READ_TRIES                 # tried again before giving up
    assert n.sent[-1][0].startswith("🛑") and "NOTHING was closed" in n.sent[-1][1]
    row = on.one("SELECT ok FROM audit_log WHERE name='kill_switch' ORDER BY id DESC LIMIT 1")
    assert row["ok"] == 0


def test_kill_switch_retries_then_closes(on, acct, settings, monkeypatch, no_wait):
    from app.market import MarketDataError
    real = acct.positions
    calls = []

    def flaky():
        calls.append(1)
        if len(calls) == 1:
            raise MarketDataError("busy")
        return real()
    monkeypatch.setattr(acct, "positions", flaky)
    r = execution.kill_switch(on, acct, make_trader(acct), N())
    assert r["positions_error"] is None and len(r["closed"]) == 1 and r["failed"] == []


def test_kill_switch_one_close_error_does_not_stop_the_others(on, acct, settings, monkeypatch):
    t = propose(on, acct, settings, stop_loss=gold_price(acct)["ask"] - 10)
    execution.confirm(on, acct, make_trader(acct), settings, N(), t["id"])
    trader = make_trader(acct)
    real = trader.close_position
    first = {"done": False}

    def close(ticket):
        if not first["done"]:
            first["done"] = True
            raise RuntimeError("MT5 crashed")
        return real(ticket)
    monkeypatch.setattr(trader, "close_position", close)
    r = execution.kill_switch(on, acct, trader, N())
    assert len(r["failed"]) == 1 and "MT5 crashed" in r["failed"][0]["message"] and len(r["closed"]) == 1


def test_lost_reply_but_order_opened_counts_as_executed(on, acct, settings, monkeypatch, no_wait):
    t = propose(on, acct, settings, stop_loss=gold_price(acct)["ask"] - 10)
    trader = make_trader(acct)
    real = trader.market_order

    def lost(*a):
        real(*a)                                   # the broker opened it...
        raise TimeoutError("IPC timeout")          # ...but the reply never came back
    monkeypatch.setattr(trader, "market_order", lost)
    before = len(acct.positions())
    n = N()
    done = execution.confirm(on, acct, trader, settings, n, t["id"])
    assert done["status"] == "executed" and "reply was lost" in done["result"]["message"]
    assert len(acct.positions()) == before + 1 and n.sent[-1][0].startswith("✅")


def test_error_with_no_new_position_is_failed(on, acct, settings, monkeypatch, no_wait):
    t = propose(on, acct, settings, stop_loss=gold_price(acct)["ask"] - 10)
    trader = make_trader(acct)

    def boom(*a):
        raise TimeoutError("IPC timeout")
    monkeypatch.setattr(trader, "market_order", boom)
    done = execution.confirm(on, acct, trader, settings, N(), t["id"])
    assert done["status"] == "failed" and "no new position" in done["result"]["message"]


def test_no_answer_and_positions_unreadable_is_unknown(on, acct, settings, monkeypatch, no_wait):
    from app.market import MarketDataError
    from app.market.trader import OrderResult
    t = propose(on, acct, settings, stop_loss=gold_price(acct)["ask"] - 10)
    trader = make_trader(acct)
    real_positions = acct.positions
    state = {"sent": False}

    def positions():
        if state["sent"]:
            raise MarketDataError("Could not read positions")
        return real_positions()

    def no_answer(*a):
        state["sent"] = True
        return OrderResult(False, "No answer from MT5 (-10005, 'IPC timeout')", uncertain=True)
    monkeypatch.setattr(acct, "positions", positions)
    monkeypatch.setattr(trader, "market_order", no_answer)
    on.set_setting("language", "en")
    n = N()
    done = execution.confirm(on, acct, trader, settings, n, t["id"])
    assert done["status"] == "unknown" and "check MT5 before trying again" in done["result"]["message"]
    assert n.sent[-1][0].startswith("⚠️")
    with pytest.raises(execution.ExecutionError, match="unknown"):
        execution.confirm(on, acct, trader, settings, n, t["id"])          # the same ticket never resends


def test_broker_rejection_stays_failed_without_guessing(on, acct, settings, monkeypatch):
    from app.market.trader import OrderResult
    t = propose(on, acct, settings, stop_loss=gold_price(acct)["ask"] - 10)
    trader = make_trader(acct)
    monkeypatch.setattr(trader, "market_order",
                        lambda *a: OrderResult(False, "Rejected by broker: No money (code 10019)"))
    done = execution.confirm(on, acct, trader, settings, N(), t["id"])
    assert done["status"] == "failed" and "No money" in done["result"]["message"]


def test_mt5_no_answer_is_marked_uncertain():
    m, _ = mt5_trading()
    m.order_send = lambda req: None
    m.last_error = lambda: (-10005, "IPC timeout")
    r = MT5Trader(MT5Provider(symbol_suffix=".m", module=m)).market_order("XAUUSD", "buy", 0.05, 2650.0, None)
    assert not r.ok and r.uncertain and "No answer" in r.message
