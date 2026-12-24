"""
TradeMate web server (FastAPI).

Serves the phone app (frontend/) and the /api endpoints. It listens only on
127.0.0.1: the only way in from your phone is through the HTTPS tunnel
(Tailscale or Cloudflare), so all traffic from outside is encrypted.
"""
from __future__ import annotations

import json
import logging
import secrets as pysecrets
import threading
import time
from contextlib import asynccontextmanager
from typing import Any

import anthropic
from fastapi import Depends, FastAPI, File, Form, HTTPException, Request, Response, UploadFile
from fastapi.exceptions import RequestValidationError
from fastapi.responses import FileResponse, JSONResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel, ConfigDict, Field
from starlette.concurrency import run_in_threadpool

from . import VERSION as APP_VERSION
from . import alerts, audit, auth, costs, execution, external, journal, review, risk_monitor, telegram
from .agent.loop import Agent, AgentError, friendly_api_error, user_content
from .agent.tools import (CURRENT_AGENT_VERSION, ToolContext, risk_settings, t_calc_position_size,
                          t_get_price)
from .config import Settings, load_settings
from .db import Database
from .market import MarketDataError, MarketDataProvider, make_provider
from .market.trader import make_trader
from .notifier import Notifier
from .risk import RiskError

log = logging.getLogger("trademate")
COOKIE = "tm_session"
DEFAULT_AI_DAILY_BUDGET = 5.0   # US$ per day; 0 = no cap (Settings)
MAX_JOBS = 50
CSRF_HEADER = "x-trademate"          # every non-GET API call must send this header
MAX_UPLOAD_BYTES = 5 * 1024 * 1024
IMAGE_TYPES = {  # magic bytes -> (media type, extension)
    b"\xff\xd8\xff": ("image/jpeg", "jpg"),
    b"\x89PNG\r\n\x1a\n": ("image/png", "png"),
    b"RIFF": ("image/webp", "webp"),
    b"GIF8": ("image/gif", "gif"),
}


def sniff_image(data: bytes) -> tuple[str, str] | None:
    for magic, kind in IMAGE_TYPES.items():
        if data.startswith(magic):
            if magic == b"RIFF" and data[8:12] != b"WEBP":
                return None
            return kind
    return None


# --- request bodies ----------------------------------------------------------------
class Body(BaseModel):
    """Base for request bodies: numbers must be real numbers (no NaN / Infinity)."""
    model_config = ConfigDict(allow_inf_nan=False)


class LoginBody(Body):
    password: str = Field(max_length=200)
    pin: str = Field(max_length=12)


class PinBody(Body):
    pin: str = Field(max_length=12)


class NewConversation(Body):
    mode: str = "analysis"


class RiskBody(Body):
    symbol: str
    entry: float
    stop_loss: float
    take_profit: float | None = None
    risk_percent: float | None = None
    balance: float | None = None


class AlertBody(Body):
    symbol: str = Field(max_length=40)
    kind: str
    level: float | None = None
    timeframe: str | None = None
    op: str | None = None
    value: float | None = None
    direction: str | None = None
    period: int | None = None
    fast: int | None = None
    slow: int | None = None
    note: str = Field(default="", max_length=300)


class ExternalAlertBody(Body):
    text: str | None = Field(default=None, max_length=80)
    symbol: str | None = Field(default=None, max_length=40)
    op: str | None = Field(default=None, max_length=10)
    level: float | None = None
    note: str = Field(default="", max_length=300)


class OrderBody(Body):
    symbol: str = Field(max_length=40)
    direction: str
    stop_loss: float | None = None
    take_profit: float | None = None
    volume: float | None = None
    risk_percent: float | None = None
    reason: str = Field(default="", max_length=500)


class ConfirmBody(Body):
    pin: str | None = Field(default=None, max_length=12)


class ExecutionBody(Body):
    enabled: bool | None = None
    allowed_symbols: list[str] | None = Field(default=None, max_length=50)
    pin: str | None = Field(default=None, max_length=12)


class PushKeys(Body):
    p256dh: str = Field(max_length=200)
    auth: str = Field(max_length=100)


class PushSubscription(Body):
    endpoint: str = Field(max_length=1000)
    keys: PushKeys


class Unsubscribe(Body):
    endpoint: str = Field(max_length=1000)


class SetupsBody(Body):
    setups: list[str] = Field(max_length=40)


class SettingsBody(Body):
    language: str | None = None
    telegram_mode: str | None = None
    weekly_review_enabled: bool | None = None
    max_total_risk_percent: float | None = Field(default=None, gt=0, le=50)
    max_open_positions: int | None = Field(default=None, ge=1, le=100)
    max_daily_loss_percent: float | None = Field(default=None, gt=0, le=50)
    auto_import_mt5: bool | None = None
    risk_notifications: bool | None = None
    ai_daily_budget: float | None = Field(default=None, ge=0, le=1000)
    paper_balance: float | None = Field(default=None, gt=0)
    default_risk_percent: float | None = Field(default=None, gt=0, le=10)
    max_risk_percent: float | None = Field(default=None, gt=0, le=10)


def create_app(settings: Settings | None = None, provider: MarketDataProvider | None = None,
               client: Any = None, http: Any = None, run_background: bool = False) -> FastAPI:
    """
    Build the app. `client` (Claude) and `http` (push/Telegram) can be fakes in tests.
    run_background=True starts the alert checker (run.py does this).
    """
    settings = settings or load_settings()
    settings.uploads_dir.mkdir(parents=True, exist_ok=True)
    db = Database(settings.db_path)
    provider = provider or make_provider(settings)
    if client is None and settings.anthropic_api_key:
        client = anthropic.Anthropic(api_key=settings.anthropic_api_key)
    agent = Agent(db, client, settings, provider) if client else None
    notifier = Notifier(db, settings, http)
    checker = alerts.AlertChecker(db, provider, notifier, settings.alert_check_seconds)
    scheduler = review.ReviewScheduler(db, client, settings, notifier)
    watcher = risk_monitor.AccountWatcher(db, provider, notifier)
    trader = make_trader(provider)  # None when there is no trading account

    @asynccontextmanager
    async def lifespan(_app):
        if run_background:
            checker.start()
            scheduler.start()
            watcher.start()
        yield
        checker.stop()
        scheduler.stop()
        watcher.stop()

    app = FastAPI(title="TradeMate", docs_url=None, redoc_url=None, openapi_url=None, lifespan=lifespan)
    app.state.db, app.state.settings, app.state.provider = db, settings, provider
    app.state.notifier = notifier

    @app.exception_handler(RequestValidationError)
    async def invalid_input(request: Request, exc: RequestValidationError):
        """422 with field + message only. The rejected value itself is left out: it can be
        NaN/Infinity (not valid JSON) or something the user shouldn't see echoed back."""
        problems = [{"field": ".".join(str(x) for x in e.get("loc", ())[1:]), "message": e.get("msg", "")}
                    for e in exc.errors()]
        text = "; ".join(f"{p['field']}: {p['message']}" for p in problems) or "Invalid input"
        return JSONResponse({"detail": text, "errors": problems}, status_code=422)

    # --- security headers + CSRF check on every request ---------------------------
    @app.middleware("http")
    async def security(request: Request, call_next):
        if request.url.path.startswith("/api/") and request.method not in ("GET", "HEAD"):
            if request.headers.get(CSRF_HEADER) != "1":
                return JSONResponse({"detail": "Missing app header"}, status_code=403)
        response = await call_next(request)
        h = response.headers
        h["X-TradeMate-Version"] = APP_VERSION  # the app reloads itself when this changes
        h["Strict-Transport-Security"] = "max-age=31536000"
        h["X-Content-Type-Options"] = "nosniff"
        h["X-Frame-Options"] = "DENY"
        h["Referrer-Policy"] = "no-referrer"
        h["Content-Security-Policy"] = (
            "default-src 'self'; img-src 'self' blob: data:; style-src 'self'; "
            "script-src 'self'; connect-src 'self'; frame-ancestors 'none'")
        if request.url.path.startswith("/api/"):
            h["Cache-Control"] = "no-store"
        elif "Cache-Control" not in h:
            # App files: the phone must check with the PC every time, or an update can stay invisible.
            h["Cache-Control"] = "no-cache"
        return response

    # --- auth helpers ----------------------------------------------------------------
    def set_cookie(resp: Response, token: str) -> None:
        resp.set_cookie(COOKIE, token, max_age=settings.session_days * 86400, httponly=True,
                        secure=True, samesite="strict", path="/")

    def require_user(request: Request) -> str:
        token = request.cookies.get(COOKIE)
        state = auth.check_session(db, token, settings.pin_lock_minutes)
        if state == "ok":
            return token
        raise HTTPException(401, detail="locked" if state == "locked" else "login")

    async def save_upload(image: UploadFile | None) -> tuple[str | None, str | None]:
        """Check and store an uploaded picture. Returns (file name, media type)."""
        if image is None:
            return None, None
        data = await image.read(MAX_UPLOAD_BYTES + 1)
        if len(data) > MAX_UPLOAD_BYTES:
            raise HTTPException(413, "Image too large (max 5 MB).")
        kind = sniff_image(data)
        if not kind:
            raise HTTPException(400, "Only JPEG, PNG, WebP or GIF images are supported.")
        media_type, ext = kind
        name = f"{pysecrets.token_hex(12)}.{ext}"
        (settings.uploads_dir / name).write_bytes(data)
        return name, media_type

    def tool_ctx(conversation_id: int | None = None) -> ToolContext:
        return ToolContext(db, provider, settings, conversation_id)

    # --- auth endpoints ---------------------------------------------------------------
    @app.get("/api/session")
    def session_state(request: Request):
        state = auth.check_session(db, request.cookies.get(COOKIE), settings.pin_lock_minutes, touch=False)
        return {"state": state, "setup_done": auth.user_exists(db),
                "pin_lock_minutes": settings.pin_lock_minutes}

    @app.post("/api/login")
    def do_login(body: LoginBody, response: Response):
        try:
            token = auth.login(db, body.password, body.pin, settings.session_days, settings.pin_lock_minutes)
        except auth.AuthError as e:
            audit.log(db, "login", "login", None, str(e), ok=False)
            raise HTTPException(401, detail=str(e))
        audit.log(db, "login", "login", None, "ok")
        set_cookie(response, token)
        return {"ok": True}

    @app.post("/api/unlock")
    def do_unlock(body: PinBody, request: Request):
        try:
            auth.unlock(db, request.cookies.get(COOKIE), body.pin, settings.pin_lock_minutes)
        except auth.AuthError as e:
            audit.log(db, "login", "unlock", None, str(e), ok=False)
            raise HTTPException(401, detail=str(e))
        return {"ok": True}

    @app.post("/api/lock")
    def do_lock(request: Request):
        auth.lock(db, request.cookies.get(COOKIE))
        return {"ok": True}

    @app.post("/api/logout")
    def do_logout(request: Request, response: Response):
        auth.logout(db, request.cookies.get(COOKIE))
        response.delete_cookie(COOKIE, path="/")
        return {"ok": True}

    # --- conversations & chat ---------------------------------------------------------
    def new_conversation(mode: str) -> int:
        mode = "quick" if mode == "quick" else "analysis"
        model = settings.model_routine if mode == "quick" else settings.model_analysis
        cur = db.execute("INSERT INTO conversations(mode, model, agent_version) VALUES (?, ?, ?)",
                         (mode, model, CURRENT_AGENT_VERSION))
        return cur.lastrowid

    @app.get("/api/conversations")
    def list_conversations(_: str = Depends(require_user)):
        return db.all("SELECT id, title, mode, model, updated_at FROM conversations "
                      "ORDER BY updated_at DESC, id DESC LIMIT 100")

    @app.post("/api/conversations")
    def create_conversation(body: NewConversation, _: str = Depends(require_user)):
        return {"id": new_conversation(body.mode)}

    @app.get("/api/conversations/{cid}")
    def get_conversation(cid: int, _: str = Depends(require_user)):
        conv = db.one("SELECT id, title, mode, model, agent_version FROM conversations WHERE id = ?", (cid,))
        if not conv:
            raise HTTPException(404, "Conversation not found")
        rows = db.all("SELECT id, role, text, image, tools_json, cost_usd, created_at FROM chat_view "
                      "WHERE conversation_id = ? ORDER BY id", (cid,))
        # Old chats keep their tools; the app offers a new chat to get the newest ones.
        return {**conv, "agent_version": conv["agent_version"] or 1,
                "latest_agent_version": CURRENT_AGENT_VERSION, "messages": rows}

    @app.delete("/api/conversations/{cid}")
    def delete_conversation(cid: int, _: str = Depends(require_user)):
        db.execute("DELETE FROM conversations WHERE id = ?", (cid,))
        return {"ok": True}

    def set_title(cid: int, text: str) -> None:
        try:
            title = agent.make_title(text)
            if title:
                db.execute("UPDATE conversations SET title = ? WHERE id = ? AND title = ''", (title, cid))
        except Exception as e:  # a missing title is not worth an error
            log.warning("title generation failed: %s", e)

    # --- chat runs as a background JOB (agent upgrade) -----------------------------------------
    # The phone gets a job id at once and polls for progress ("checking XAUUSD H1...").
    # If the phone sleeps or the connection drops, the answer is still produced and saved.
    jobs: dict[str, dict] = {}
    jobs_lock = threading.Lock()

    def budget_left() -> float | None:
        budget = float(db.get_setting("ai_daily_budget", DEFAULT_AI_DAILY_BUDGET))
        if budget <= 0:
            return None  # no cap
        return budget - costs.summary(db)["today"]["cost"]

    def run_chat_job(job: dict, cid: int, text: str, image_file: str | None, media_type: str | None,
                     first_turn: bool) -> None:
        try:
            result = agent.run_turn(cid, user_content(text, image_file, media_type),
                                    on_step=lambda e: job["steps"].append(e))
            with db.tx() as c:
                cur = c.execute(
                    "INSERT INTO chat_view(conversation_id, role, text, tools_json, cost_usd) VALUES (?,?,?,?,?)",
                    (cid, "assistant", result.text, json.dumps(result.tools), result.cost_usd))
            job["result"] = {"conversation_id": cid, "id": cur.lastrowid, "text": result.text,
                             "tools": result.tools, "cost_usd": round(result.cost_usd, 5), "model": result.model}
            job["status"] = "done"
            if first_turn:
                set_title(cid, text or "Chart screenshot analysis")
        except AgentError as e:
            job.update(status="error", error=str(e), code=422)
            drop_question(job)
        except anthropic.APIError as e:
            log.exception("Claude API error")
            job.update(status="error", error=friendly_api_error(e), code=502)
            drop_question(job)
        except Exception:
            log.exception("chat failed")
            job.update(status="error", code=500,
                       error="Something went wrong on the server. Details are in the server window.")
            drop_question(job)
        finally:
            job["finished"] = time.time()

    def drop_question(job: dict) -> None:
        """The answer failed: remove the question bubble again (nothing was saved for Claude)."""
        db.execute("DELETE FROM chat_view WHERE id = ?", (job["question_id"],))

    def public_job(job: dict) -> dict:
        return {k: job.get(k) for k in ("id", "status", "conversation_id", "steps", "result", "error", "code")}

    @app.post("/api/chat")
    async def chat(text: str = Form("", max_length=8000),
                   conversation_id: int | None = Form(None),
                   mode: str = Form("analysis"),
                   wait: bool = Form(False),
                   job_mode: bool = Form(False, alias="async"),
                   image: UploadFile | None = File(None),
                   _: str = Depends(require_user)):
        if agent is None:
            raise HTTPException(503, "No Anthropic API key configured on the server (backend/.env).")
        if not text.strip() and image is None:
            raise HTTPException(400, "Write a message or attach a chart.")
        left = budget_left()
        if left is not None and left <= 0:
            raise HTTPException(429, "Today's AI budget is used up. You can raise it in Settings "
                                     "(AI daily budget). Free features keep working.")

        image_file, media_type = await save_upload(image)
        cid = conversation_id
        if cid is None or not db.one("SELECT 1 AS x FROM conversations WHERE id = ?", (cid,)):
            cid = new_conversation(mode)
        first_turn = db.one("SELECT COUNT(*) AS n FROM chat_view WHERE conversation_id = ?", (cid,))["n"] == 0

        with jobs_lock:
            # One answer at a time per conversation: two at once would mix up the history.
            if any(j["conversation_id"] == cid and j["status"] == "running" for j in jobs.values()):
                raise HTTPException(409, "The previous answer in this chat is still being written.")
            for old in sorted(jobs.values(), key=lambda j: j["started"])[:-MAX_JOBS]:
                jobs.pop(old["id"], None)
            # Save the question now, so a reopened chat shows it while the answer is written.
            qid = db.execute("INSERT INTO chat_view(conversation_id, role, text, image) VALUES (?,?,?,?)",
                             (cid, "user", text, image_file)).lastrowid
            job = {"id": pysecrets.token_hex(8), "status": "running", "conversation_id": cid,
                   "steps": [], "started": time.time(), "question_id": qid}
            jobs[job["id"]] = job
        worker = threading.Thread(target=run_chat_job, name=f"chat-{job['id']}", daemon=True,
                                  args=(job, cid, text, image_file, media_type, first_turn))
        worker.start()
        if wait or not job_mode:
            # Answer in the same request: tests, simple clients, and app pages that were
            # opened before the job mode existed (they'd otherwise show an empty bubble).
            await run_in_threadpool(worker.join)
            if job["status"] == "error":
                raise HTTPException(job["code"], job["error"])
            return job["result"]
        return JSONResponse(public_job(job), status_code=202)

    @app.get("/api/chat/jobs/{job_id}")
    def chat_job(job_id: str, _: str = Depends(require_user)):
        job = jobs.get(job_id)
        if not job:
            raise HTTPException(404, "Unknown or expired job")
        return public_job(job)

    @app.get("/api/uploads/{name}")
    def get_upload(name: str, _: str = Depends(require_user)):
        path = settings.uploads_dir / name
        if path.parent != settings.uploads_dir or not path.is_file():
            raise HTTPException(404)
        return FileResponse(path)

    # --- market & risk (direct, without the AI) ---------------------------------------
    @app.get("/api/market/price")
    def market_price(symbol: str, _: str = Depends(require_user)):
        try:
            return t_get_price(tool_ctx(), {"symbol": symbol})
        except MarketDataError as e:
            raise HTTPException(400, str(e))

    @app.get("/api/market/symbols")
    def market_symbols(_: str = Depends(require_user)):
        try:
            return {"symbols": provider.list_symbols(), "source": tool_ctx().source}
        except MarketDataError as e:
            raise HTTPException(400, str(e))

    @app.post("/api/risk/calc")
    def risk_calc(body: RiskBody, _: str = Depends(require_user)):
        inp = body.model_dump(exclude_none=True)
        try:
            out = t_calc_position_size(tool_ctx(), inp)
        except (MarketDataError, RiskError, ValueError) as e:
            raise HTTPException(400, str(e))
        audit.log(db, "risk_calc", "calc_position_size", inp, out)
        return out

    # --- settings, costs, audit ---------------------------------------------------------
    @app.get("/api/settings")
    def get_settings(_: str = Depends(require_user)):
        return {
            "language": db.get_setting("language", "ar"),
            **risk_settings(db, settings),
            "models": {"analysis": settings.model_analysis, "routine": settings.model_routine,
                       "effort": settings.analysis_effort},
            "ai_configured": agent is not None,
            "market": provider.status(),
            "usage": costs.summary(db),
            "ai_daily_budget": float(db.get_setting("ai_daily_budget", DEFAULT_AI_DAILY_BUDGET)),
            "execution_enabled": execution.enabled(db),
            "weekly_review_enabled": db.get_setting("weekly_review_enabled", True),
            "limits": risk_monitor.limits(db),
            "account_supported": provider.supports_account,
            "auto_import_mt5": db.get_setting("auto_import_mt5", True),
            "risk_notifications": db.get_setting("risk_notifications", True),
            "notifications": {"push_devices": notifier.subscription_count(),
                              "telegram": notifier.telegram_status(),
                              "alert_check_seconds": settings.alert_check_seconds},
        }

    @app.put("/api/settings")
    def put_settings(body: SettingsBody, _: str = Depends(require_user)):
        values = body.model_dump(exclude_none=True)
        if "language" in values and values["language"] not in ("ar", "en"):
            raise HTTPException(400, "language must be ar or en")
        if "telegram_mode" in values and values["telegram_mode"] not in ("off", "fallback", "always"):
            raise HTTPException(400, "telegram_mode must be off, fallback or always")
        current = risk_settings(db, settings)
        new_default = values.get("default_risk_percent", current["default_risk_percent"])
        new_max = values.get("max_risk_percent", current["max_risk_percent"])
        if new_default > new_max:
            raise HTTPException(400, "Default risk % cannot be above the maximum risk %.")
        for k, v in values.items():
            db.set_setting(k, v)
        audit.log(db, "settings", "update", values, None)
        return {"ok": True}

    # --- alerts (Phase 2) ---------------------------------------------------------------
    @app.get("/api/alerts")
    def get_alerts(_: str = Depends(require_user)):
        return alerts.list_alerts(db)

    @app.post("/api/alerts")
    def post_alert(body: AlertBody, _: str = Depends(require_user)):
        params = body.model_dump(exclude_none=True, exclude={"symbol", "kind", "note"})
        try:
            return alerts.create(db, provider, body.symbol, body.kind, params, note=body.note)
        except (alerts.AlertError, MarketDataError, ValueError) as e:
            raise HTTPException(400, str(e))

    @app.delete("/api/alerts/{alert_id}")
    def delete_alert(alert_id: int, _: str = Depends(require_user)):
        alerts.delete(db, alert_id)
        return {"ok": True}

    @app.post("/api/alerts/{alert_id}/rearm")
    def rearm_alert(alert_id: int, _: str = Depends(require_user)):
        try:
            return alerts.rearm(db, provider, alert_id)
        except (alerts.AlertError, MarketDataError) as e:
            raise HTTPException(400, str(e))

    @app.post("/api/alerts/check")
    def check_alerts_now(_: str = Depends(require_user)):
        return {"fired": alerts.check_once(db, provider, notifier)}

    # --- external alerts: a secret key may add price alerts, nothing else ---------------------
    gate = external.FailureGate()

    @app.post("/api/external/alerts")
    def external_alert(body: ExternalAlertBody, request: Request):
        if not external.enabled(db):
            raise HTTPException(404, "External alerts are off. On the PC run: python -m app.cli external-key")
        if gate.blocked():
            raise HTTPException(429, "Too many wrong keys. Try again later.")
        scheme, _, key = request.headers.get("authorization", "").partition(" ")
        if scheme.lower() != "bearer" or not external.key_ok(db, key.strip()):
            gate.fail()
            audit.log(db, "external", "bad_key", {}, None, ok=False)
            raise HTTPException(401, "Wrong or missing key")
        try:
            a = external.create_price_alert(db, provider, body.text, body.symbol, body.op, body.level, body.note)
        except external.TooMany as e:
            raise HTTPException(429, str(e))
        except (external.ExternalError, alerts.AlertError, MarketDataError, ValueError) as e:
            raise HTTPException(400, str(e))
        return a

    # --- notifications ---------------------------------------------------------------------
    @app.get("/api/push/key")
    def push_key(_: str = Depends(require_user)):
        return {"public_key": notifier.public_key}

    @app.post("/api/push/subscribe")
    def push_subscribe(body: PushSubscription, _: str = Depends(require_user)):
        try:
            notifier.subscribe(body.model_dump())
        except ValueError as e:
            raise HTTPException(400, str(e))
        audit.log(db, "settings", "push_subscribe", None, "ok")
        return {"ok": True, "devices": notifier.subscription_count()}

    @app.post("/api/push/unsubscribe")
    def push_unsubscribe(body: Unsubscribe, _: str = Depends(require_user)):
        notifier.unsubscribe(body.endpoint)
        return {"ok": True}

    @app.post("/api/notify/test")
    def notify_test(_: str = Depends(require_user)):
        ar = db.get_setting("language", "ar") == "ar"
        return notifier.notify("🔔 TradeMate",
                               "تنبيه تجريبي - الإشعارات تعمل ✅" if ar else "Test alert - notifications work ✅",
                               tag="test")

    @app.get("/api/notifications")
    def notifications(_: str = Depends(require_user)):
        return notifier.recent()

    @app.post("/api/telegram/connect")
    def telegram_connect(_: str = Depends(require_user)):
        try:
            return notifier.connect_telegram()
        except telegram.TelegramError as e:
            raise HTTPException(400, str(e))

    # --- trade journal (Phase 3) -------------------------------------------------------------
    JOURNAL_FORM = ("symbol", "direction", "entry", "stop_loss", "take_profit", "exit_price", "lots",
                    "opened_at", "closed_at", "setup", "notes", "pnl_money")

    async def journal_form(request: Request) -> tuple[dict, UploadFile | None, bool]:
        form = await request.form()
        raw = {k: form.get(k) for k in JOURNAL_FORM if k in form}
        shot = form.get("screenshot")
        shot = shot if hasattr(shot, "read") and getattr(shot, "filename", "") else None
        return raw, shot, form.get("remove_screenshot") == "1"

    @app.get("/api/journal")
    def journal_list(period: str = "all", _: str = Depends(require_user)):
        try:
            return {"trades": journal.list_trades(db, period), "stats": journal.period_stats(db, period),
                    "setups": journal.setups(db)}
        except journal.JournalError as e:
            raise HTTPException(400, str(e))

    @app.post("/api/journal")
    async def journal_create(request: Request, _: str = Depends(require_user)):
        raw, shot, _rm = await journal_form(request)
        raw["screenshot"], _mt = await save_upload(shot)
        try:
            return journal.add(db, provider, raw)
        except journal.JournalError as e:
            raise HTTPException(400, str(e))

    @app.post("/api/journal/{trade_id}")
    async def journal_edit(trade_id: int, request: Request, _: str = Depends(require_user)):
        raw, shot, remove = await journal_form(request)
        if shot is not None:
            raw["screenshot"], _mt = await save_upload(shot)
        elif remove:
            raw["screenshot"] = None
        try:
            return journal.update(db, provider, trade_id, raw)
        except journal.JournalError as e:
            raise HTTPException(400, str(e))

    @app.delete("/api/journal/{trade_id}")
    def journal_remove(trade_id: int, _: str = Depends(require_user)):
        journal.delete(db, trade_id)
        return {"ok": True}

    @app.put("/api/journal-setups")
    def journal_setups(body: SetupsBody, _: str = Depends(require_user)):
        names = []
        for n in body.setups:
            n = n.strip()[:60]
            if n and n not in names:
                names.append(n)
        if not names:
            raise HTTPException(400, "Keep at least one setup")
        db.set_setting("journal_setups", names)
        return {"setups": names}

    @app.get("/api/journal-reviews")
    def journal_reviews(_: str = Depends(require_user)):
        return review.recent(db)

    @app.post("/api/journal-reviews")
    async def journal_review_now(_: str = Depends(require_user)):
        try:
            return await run_in_threadpool(review.generate, db, client, settings)
        except anthropic.APIError as e:
            raise HTTPException(502, friendly_api_error(e))
        except RuntimeError as e:
            raise HTTPException(422, str(e))

    # --- account (Phase 4, read-only) --------------------------------------------------------
    @app.get("/api/account")
    async def account(_: str = Depends(require_user)):
        try:
            return await run_in_threadpool(risk_monitor.snapshot, db, provider)
        except MarketDataError as e:
            raise HTTPException(400, str(e))

    @app.post("/api/journal-import")
    async def journal_import(days: int = 30, _: str = Depends(require_user)):
        try:
            n = await run_in_threadpool(journal.import_closed, db, provider, max(1, min(days, 365)))
        except (journal.JournalError, MarketDataError) as e:
            raise HTTPException(400, str(e))
        return {"added": n}

    # --- orders (Phase 5) ------------------------------------------------------------------------
    def pin_ok(token: str, pin: str | None) -> bool:
        try:
            return auth.check_pin(db, token, pin)
        except auth.AuthError as e:  # 5 wrong PINs: session ended, phone must log in again
            audit.log(db, "login", "pin_lockout", None, str(e), ok=False)
            raise HTTPException(401, detail="login")

    @app.get("/api/execution")
    async def execution_status(_: str = Depends(require_user)):
        return await run_in_threadpool(execution.status, db, provider, trader, settings)

    @app.put("/api/execution")
    def execution_update(body: ExecutionBody, token: str = Depends(require_user)):
        if body.enabled:  # switching trading ON always needs the PIN
            if not pin_ok(token, body.pin):
                audit.log(db, "execution", "enable_refused", None, "wrong PIN", ok=False)
                raise HTTPException(403, "Wrong PIN - trading stays OFF.")
            if trader is None:
                raise HTTPException(400, "No trading account (needs MARKET_PROVIDER=mt5).")
            execution.set_enabled(db, True)
        elif body.enabled is False:
            execution.set_enabled(db, False)
        if body.allowed_symbols is not None:
            execution.set_allowed(db, body.allowed_symbols)
        return execution.status(db, provider, trader, settings)

    @app.post("/api/orders")
    async def order_propose(body: OrderBody, _: str = Depends(require_user)):
        try:
            return await run_in_threadpool(execution.propose, db, provider, trader, settings,
                                           body.model_dump(exclude_none=True), "user")
        except execution.ExecutionError as e:
            raise HTTPException(400, str(e))

    @app.get("/api/orders/{ticket_id}")
    def order_get(ticket_id: int, _: str = Depends(require_user)):
        t = execution.get(db, ticket_id)
        if not t:
            raise HTTPException(404, "Ticket not found")
        return t

    @app.post("/api/orders/{ticket_id}/confirm")
    async def order_confirm(ticket_id: int, body: ConfirmBody, token: str = Depends(require_user)):
        try:
            return await run_in_threadpool(execution.confirm, db, provider, trader, settings, notifier,
                                           ticket_id, pin_ok(token, body.pin) if body.pin else False)
        except execution.ExecutionError as e:
            raise HTTPException(400, str(e))

    @app.post("/api/orders/{ticket_id}/cancel")
    def order_cancel(ticket_id: int, _: str = Depends(require_user)):
        return execution.cancel(db, ticket_id)

    @app.post("/api/kill-switch")
    async def kill(_: str = Depends(require_user)):
        return await run_in_threadpool(execution.kill_switch, db, provider, trader, notifier)

    @app.get("/api/usage")
    def usage(_: str = Depends(require_user)):
        return costs.summary(db)

    @app.get("/api/audit")
    def audit_log(limit: int = 100, _: str = Depends(require_user)):
        return audit.recent(db, max(1, min(limit, 500)))

    # --- the phone app (static files) - must be mounted last ----------------------------
    if settings.frontend_dir.exists():
        app.mount("/", StaticFiles(directory=settings.frontend_dir, html=True), name="frontend")

    return app
