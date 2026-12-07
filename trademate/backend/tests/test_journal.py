"""Trade journal: R and P&L math, statistics, weekly review, API, agent tool."""
import json
from datetime import datetime

import pytest

from app import journal, review

from .conftest import FakeClient, text_response, tool_use_response

NOW = datetime(2026, 12, 6, 21, 0)  # a Sunday evening


def trade(db, provider, **kw):
    base = dict(symbol="XAUUSD", direction="buy", entry=2650, stop_loss=2640, lots=0.1,
                opened_at="2026-12-01 10:00", setup="Pullback")
    base.update(kw)
    return journal.add(db, provider, base)


# --- math you can check with a calculator -------------------------------------------------
def test_buy_winner_r_and_pnl(db, provider):
    t = trade(db, provider, exit_price=2670, closed_at="2026-12-01 15:00")
    # risk 10 -> +20 is +2R; gold 0.1 lot: $1 per 0.01 per lot -> 20/0.01*1*0.1 = $200
    assert t["r_multiple"] == 2.0 and t["pnl"] == 200.0 and t["risk_money"] == 100.0
    assert t["status"] == "closed"


def test_sell_loser(db, provider):
    t = trade(db, provider, direction="sell", entry=2650, stop_loss=2660, exit_price=2660,
              closed_at="2026-12-01 12:00")
    assert t["r_multiple"] == -1.0 and t["pnl"] == -100.0


def test_user_pnl_overrides_calculation(db, provider):
    t = trade(db, provider, exit_price=2670, closed_at="2026-12-01 15:00", pnl_money=193.5)
    assert t["pnl"] == 193.5 and t["r_multiple"] == 2.0


def test_open_trade_and_closing_it_later(db, provider):
    t = trade(db, provider)
    assert t["status"] == "open" and t["r_multiple"] is None
    t = journal.update(db, provider, t["id"], {"exit_price": 2645, "closed_at": "2026-12-02 09:00"})
    assert t["status"] == "closed" and t["r_multiple"] == -0.5


@pytest.mark.parametrize("kw,msg", [
    (dict(direction="hold"), "buy or sell"),
    (dict(stop_loss=2660), "wrong side"),
    (dict(entry=""), "'entry' is required"),
    (dict(lots=0), "above 0"),
    (dict(closed_at="2026-12-01 12:00"), "needs an exit price"),
    (dict(exit_price=2660, closed_at="2026-11-01 12:00"), "before open"),
    (dict(opened_at="yesterday"), "must look like"),
])
def test_validation(db, provider, kw, msg):
    with pytest.raises(journal.JournalError, match=msg):
        trade(db, provider, **kw)


# --- statistics ----------------------------------------------------------------------------
def make_history(db, provider):
    # R results in close order: +2, -1, -1, +1.5, -1, +3 ; setups vary
    rows = [(2670, "Pullback", "2026-12-01 11:00"), (2640, "Breakout", "2026-12-01 14:00"),
            (2640, "Breakout", "2026-12-02 10:00"), (2665, "Pullback", "2026-12-02 16:00"),
            (2640, "Reversal", "2026-12-03 10:00"), (2680, "Pullback", "2026-12-04 15:00")]
    for exit_, setup, closed in rows:
        trade(db, provider, exit_price=exit_, setup=setup, opened_at=closed[:11] + "09:00", closed_at=closed)


def test_stats(db, provider):
    make_history(db, provider)
    trade(db, provider)  # one open trade, not counted in results
    s = journal.period_stats(db, "all")
    assert s["closed_trades"] == 6 and s["open_trades"] == 1
    assert s["wins"] == 3 and s["losses"] == 3 and s["win_rate"] == 50.0
    assert s["total_r"] == 3.5 and s["avg_r"] == 0.58
    assert s["avg_win_r"] == 2.17 and s["avg_loss_r"] == -1.0
    # money: +200 -100 -100 +150 -100 +300 = 350 ; PF = 650/300
    assert s["total_pnl"] == 350.0 and s["profit_factor"] == 2.17
    # cumulative R: 2, 1, 0, 1.5, 0.5, 3.5 -> peak 2, low 0 -> DD 2R
    assert s["max_drawdown_r"] == 2.0 and s["max_drawdown_money"] == 200.0
    assert s["longest_losing_streak"] == 2
    assert s["best_setup"] == "Pullback" and s["worst_setup"] == "Breakout"
    assert s["by_setup"][0] == {"name": "Pullback", "trades": 3, "win_rate": 100.0, "avg_r": 2.17,
                                "total_r": 6.5, "pnl": 650.0}
    assert [p["cum_r"] for p in s["equity_curve"]] == [2.0, 1.0, 0.0, 1.5, 0.5, 3.5]


def test_period_filter(db, provider):
    make_history(db, provider)
    trade(db, provider, exit_price=2660, opened_at="2026-10-01 09:00", closed_at="2026-10-01 12:00")
    assert journal.period_stats(db, "week", NOW)["closed_trades"] == 6
    assert journal.period_stats(db, "all", NOW)["closed_trades"] == 7


def test_empty_stats(db):
    assert journal.period_stats(db, "week")["message"].startswith("No closed trades")


# --- weekly review -------------------------------------------------------------------------
def test_review_without_trades_costs_nothing(db, settings):
    fake = FakeClient([])
    r = review.generate(db, fake, settings, NOW)
    assert fake.calls == [] and r["cost_usd"] == 0 and "لا توجد" in r["text"]


def test_review_sends_stats_and_saves(db, provider, settings):
    make_history(db, provider)
    fake = FakeClient([text_response("**الأسبوع بالأرقام**: 6 صفقات")])
    r = review.generate(db, fake, settings, NOW)
    call = fake.calls[0]
    assert call["beta"] and call["fallbacks"] == "default" and call["model"] == settings.model_analysis
    data = json.loads(call["messages"][0]["content"])
    assert data["this_week"]["total_r"] == 3.5 and len(data["trades"]) == 6
    assert "Arabic" in call["system"]
    assert r["text"].startswith("**الأسبوع") and r["cost_usd"] > 0


def test_review_schedule(db, provider, settings):
    class N:
        sent = []

        def notify(self, title, body, **kw):
            self.sent.append(title)
    make_history(db, provider)
    fake = FakeClient([text_response("review")])
    saturday = datetime(2026, 12, 5, 21, 0)
    sunday_early = datetime(2026, 12, 6, 19, 0)
    assert not review.run_if_due(db, fake, settings, N(), saturday)
    assert not review.run_if_due(db, fake, settings, N(), sunday_early)
    n = N()
    assert review.run_if_due(db, fake, settings, n, NOW)
    assert "مراجعة" in n.sent[0]
    assert not review.run_if_due(db, fake, settings, n, NOW)          # only once per Sunday
    db.set_setting("weekly_review_enabled", False)
    assert not review.due(db, datetime(2026, 12, 13, 21, 0))


# --- agent tools + API -------------------------------------------------------------------------
def test_agent_logs_trade_and_reads_stats(db, provider, settings):
    from app.agent.loop import Agent, user_content
    cid = db.execute("INSERT INTO conversations(mode, model, agent_version) VALUES ('analysis', ?, 3)",
                     (settings.model_analysis,)).lastrowid
    fake = FakeClient([
        tool_use_response([("a", "journal_add", {"symbol": "gold", "direction": "buy", "entry": 2650,
                                                 "stop_loss": 2640, "exit_price": 2670, "lots": 0.1,
                                                 "setup": "Pullback"}),
                           ("b", "journal_stats", {"period": "all"})]),
        text_response("Logged: +2R."),
    ])
    Agent(db, fake, settings, provider).run_turn(cid, user_content("نعم سجلها", None, None))
    results = {b["tool_use_id"]: json.loads(b["content"]) for b in fake.calls[1]["messages"][-1]["content"]}
    assert results["a"]["r_multiple"] == 2.0
    assert results["b"]["closed_trades"] == 1 and "equity_curve" not in results["b"]
    assert db.one("SELECT source FROM journal_trades")["source"] == "agent"


PNG = b"\x89PNG\r\n\x1a\n" + b"\x00" * 50


def test_journal_api(logged_in_client):
    from datetime import timedelta
    c = logged_in_client
    opened = (datetime.now() - timedelta(hours=5)).strftime("%Y-%m-%dT%H:%M")  # inside "this week"
    closed = (datetime.now() - timedelta(hours=1)).strftime("%Y-%m-%dT%H:%M")
    r = c.post("/api/journal", data={"symbol": "XAUUSD", "direction": "sell", "entry": "2650",
                                      "stop_loss": "2660", "exit_price": "2630", "lots": "0.2",
                                      "setup": "Reversal", "notes": "صبرت على الصفقة",
                                      "opened_at": opened, "closed_at": closed},
               files={"screenshot": ("c.png", PNG, "image/png")})
    assert r.status_code == 200, r.text
    t = r.json()
    assert t["r_multiple"] == 2.0 and t["pnl"] == 400.0 and t["screenshot"].endswith(".png")
    assert c.post("/api/journal", data={"symbol": "XAUUSD", "direction": "sell", "entry": "x"}).status_code == 400
    r = c.post(f"/api/journal/{t['id']}", data={"notes": "edited", "remove_screenshot": "1"})
    assert r.json()["notes"] == "edited" and r.json()["screenshot"] is None
    data = c.get("/api/journal?period=all").json()
    assert data["stats"]["closed_trades"] == 1 and data["setups"][0] == "Breakout"
    assert c.put("/api/journal-setups", json={"setups": ["ICT", " ICT ", "News"]}).json() == {"setups": ["ICT", "News"]}
    c.fake.script.append(text_response("Weekly review text"))
    r = c.post("/api/journal-reviews")
    assert r.status_code == 200 and r.json()["text"] == "Weekly review text"
    assert len(c.get("/api/journal-reviews").json()) == 1
    assert c.put("/api/settings", json={"weekly_review_enabled": False}).status_code == 200
    assert c.get("/api/settings").json()["weekly_review_enabled"] is False
    assert c.delete(f"/api/journal/{t['id']}").status_code == 200


def test_no_setup_is_never_ranked_and_labels_follow_the_sign(db, provider):
    """Live bug: the 'no setup' row (2 losing trades) was labelled 'best'."""
    for exit_ in (2640, 2640):
        trade(db, provider, exit_price=exit_, setup="", closed_at="2026-12-07 15:00", opened_at="2026-12-07 09:00")
    trade(db, provider, exit_price=2670, setup="Pullback", closed_at="2026-12-07 16:00", opened_at="2026-12-07 09:00")
    s = journal.period_stats(db, "all")
    assert s["best_setup"] is None and s["worst_setup"] is None
    trade(db, provider, exit_price=2640, setup="Breakout", closed_at="2026-12-07 17:00", opened_at="2026-12-07 09:00")
    trade(db, provider, exit_price=2640, setup="Breakout", closed_at="2026-12-07 18:00", opened_at="2026-12-07 09:00")
    s = journal.period_stats(db, "all")
    assert s["best_setup"] is None and s["worst_setup"] == "Breakout"     # only losers ranked
