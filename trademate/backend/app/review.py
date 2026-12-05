"""
Weekly review written by the AI (Phase 3).

- Button in the Journal tab: "Write my weekly review" (any time).
- Automatic: every Sunday from 20:00 (PC time), if enabled in the Journal tab.
  A notification tells you when it's ready.

The AI receives the statistics computed in journal.py plus your trades and notes,
and must base every number on them. One review costs about $0.05-0.10.
If there were no closed trades, no AI call is made (free).
"""
from __future__ import annotations

import json
import logging
import threading
from datetime import datetime, timedelta

from . import audit, costs, journal
from .db import Database

log = logging.getLogger("trademate.review")
FALLBACK_BETA = "server-side-fallback-2026-07-01"

REVIEW_PROMPT = """\
You are TradeMate, writing a weekly trading review for one trader. You receive JSON with \
this week's statistics, last week's statistics for comparison, and this week's trades with \
the trader's notes. Write in {language}.

Rules:
- Use only numbers that appear in the JSON. Never invent or estimate figures.
- Be specific and honest, kind but direct. No profit promises, no hype.
- If there are few trades, say that the sample is too small for firm conclusions.
- R = result in risk units (+2R = made twice the amount risked).

Structure (short headings, short bullets, phone-friendly, about 250 words):
1. The week in numbers - trades, win rate, total R, P&L, max drawdown; compare with last week.
2. What went well - with the trades or setups that show it.
3. What to fix - repeated mistakes visible in results or notes (e.g. stops moved, overtrading, \
trading a weak setup, losses at certain hours).
4. Setups - which to keep, which to reduce, based on R.
5. Focus for next week - one or two concrete, checkable actions.
End with one line reminding that decisions are the trader's own.
"""


def _slim_trade(t: dict) -> dict:
    keep = ("symbol", "direction", "entry", "stop_loss", "take_profit", "exit_price", "lots",
            "opened_at", "closed_at", "setup", "r_multiple", "pnl", "status")
    out = {k: t[k] for k in keep if t.get(k) is not None}
    if t.get("notes"):
        out["notes"] = t["notes"][:500]
    return out


def _slim_stats(s: dict) -> dict:
    return {k: v for k, v in s.items() if k not in ("equity_curve", "by_hour")}


def build_input(db: Database, now: datetime | None = None) -> dict:
    now = now or datetime.now()
    week = journal.stats(journal.list_trades(db, "week", now))
    start_prev = (now - timedelta(days=14)).strftime(journal.TIME_FMT)
    start_this = (now - timedelta(days=7)).strftime(journal.TIME_FMT)
    prev_trades = db.all("SELECT * FROM journal_trades WHERE status='closed' AND closed_at >= ? "
                         "AND closed_at < ?", (start_prev, start_this))
    trades = [t for t in journal.list_trades(db, "week", now)][:60]
    return {
        "period": {"from": start_this, "to": now.strftime(journal.TIME_FMT)},
        "this_week": _slim_stats(week),
        "last_week": _slim_stats(journal.stats(prev_trades)),
        "trades": [_slim_trade(t) for t in trades],
    }


def generate(db: Database, client, settings, now: datetime | None = None, auto: bool = False) -> dict:
    now = now or datetime.now()
    data = build_input(db, now)
    lang = db.get_setting("language", "ar")
    cost = 0.0
    if data["this_week"]["closed_trades"] == 0:
        text = ("لا توجد صفقات مغلقة هذا الأسبوع، لذلك لا توجد مراجعة. سجّل صفقاتك في دفتر التداول."
                if lang == "ar" else
                "No closed trades this week, so there is nothing to review. Log your trades in the journal.")
    else:
        if client is None:
            raise RuntimeError("No Anthropic API key configured on the server (backend/.env).")
        resp = client.beta.messages.create(
            model=settings.model_analysis,
            max_tokens=16000,
            system=REVIEW_PROMPT.format(language="Arabic (Modern Standard)" if lang == "ar" else "English"),
            messages=[{"role": "user", "content": json.dumps(data, ensure_ascii=False, default=str)}],
            thinking={"type": "adaptive"},
            output_config={"effort": settings.analysis_effort},
            betas=[FALLBACK_BETA],
            fallbacks="default",
        )
        cost = costs.record(db, resp.model, "weekly_review", resp.usage)
        if resp.stop_reason == "refusal":
            raise RuntimeError("The AI declined to write the review. Try again later.")
        text = "\n\n".join(b.text for b in resp.content if b.type == "text").strip()
    cur = db.execute(
        "INSERT INTO weekly_reviews(period_start, period_end, text, stats_json, cost_usd, auto) "
        "VALUES (?,?,?,?,?,?)",
        (data["period"]["from"], data["period"]["to"], text, json.dumps(data["this_week"], default=str),
         cost, int(auto)))
    audit.log(db, "journal", "weekly_review", {"auto": auto}, {"id": cur.lastrowid, "cost": cost})
    return db.one("SELECT * FROM weekly_reviews WHERE id = ?", (cur.lastrowid,))


def recent(db: Database, limit: int = 10) -> list[dict]:
    return db.all("SELECT id, created_at, period_start, period_end, text, cost_usd, auto "
                  "FROM weekly_reviews ORDER BY id DESC LIMIT ?", (limit,))


def due(db: Database, now: datetime) -> bool:
    """Sunday, 20:00 or later, enabled, and no automatic review yet today."""
    if not db.get_setting("weekly_review_enabled", True):
        return False
    if now.weekday() != 6 or now.hour < 20:
        return False
    done = db.one("SELECT 1 AS x FROM weekly_reviews WHERE auto = 1 AND substr(period_end, 1, 10) = ?",
                  (now.strftime("%Y-%m-%d"),))
    return done is None


def run_if_due(db: Database, client, settings, notifier, now: datetime | None = None) -> bool:
    now = now or datetime.now()
    if not due(db, now):
        return False
    review = generate(db, client, settings, now, auto=True)
    ar = db.get_setting("language", "ar") == "ar"
    first_line = review["text"].strip().splitlines()[0][:150] if review["text"].strip() else ""
    notifier.notify("📒 " + ("مراجعة الأسبوع جاهزة" if ar else "Your weekly review is ready"),
                    first_line, url="/#journal", tag="weekly-review")
    return True


class ReviewScheduler:
    """Checks every 10 minutes whether the Sunday review is due."""

    def __init__(self, db, client, settings, notifier, interval: int = 600):
        self.db, self.client, self.settings, self.notifier = db, client, settings, notifier
        self.interval = interval
        self._stop = threading.Event()

    def start(self) -> None:
        threading.Thread(target=self._run, name="weekly-review", daemon=True).start()

    def stop(self) -> None:
        self._stop.set()

    def _run(self) -> None:
        while not self._stop.wait(self.interval):
            try:
                if run_if_due(self.db, self.client, self.settings, self.notifier):
                    log.info("Weekly review generated")
            except Exception:
                log.exception("Weekly review failed")
