"""
The agent loop: send the conversation to Claude, run the tools it asks for, send the
results back, repeat until it writes its final answer.

Important details:
- Messages are saved and replayed EXACTLY as the API returned them (thinking blocks
  included). Claude requires this, and it keeps prompt caching effective.
- A turn is saved only when it completes. If anything fails half-way, nothing is
  saved, so the conversation never ends up in a broken state.
- Screenshots are saved to data/uploads and referenced as "@upload:<file>" in the
  database, then re-inserted byte-for-byte on each request.
"""
from __future__ import annotations

import base64
import copy
import json
import logging
from datetime import datetime
from dataclasses import dataclass, field
from typing import Any

import anthropic

from .. import costs
from ..db import Database
from .prompts import TITLE_PROMPT
from .tools import AGENT_VERSIONS, ToolContext, run_tool

log = logging.getLogger("trademate.agent")

MAX_STEPS = 12            # tool rounds per question before we ask for a final answer
MAX_TOKENS = 16000
UPLOAD_PREFIX = "@upload:"
FALLBACK_BETA = "server-side-fallback-2026-07-01"
CONTEXT_BETA = "context-management-2025-06-27"
# Long chats: once a request reaches ~40k input tokens, the API drops the oldest tool
# RESULTS (prices, candles, indicators - stale anyway) and keeps the last 6, if that frees at
# least 10k tokens. Our saved history is never edited (Claude requires that); the trimming
# happens server-side, per request. Cuts the cost of long conversations a lot.
CONTEXT_MANAGEMENT = {"edits": [{
    "type": "clear_tool_uses_20250919",
    "trigger": {"type": "input_tokens", "value": 40_000},
    "keep": {"type": "tool_uses", "value": 6},
    "clear_at_least": {"type": "input_tokens", "value": 10_000},
}]}


class AgentError(Exception):
    """User-facing problem (API key missing, model declined, ...)."""


@dataclass
class TurnResult:
    text: str
    tools: list[dict] = field(default_factory=list)
    cost_usd: float = 0.0
    model: str = ""
    stop_reason: str = ""


# --- conversation storage ------------------------------------------------------------
def load_history(db: Database, conversation_id: int) -> list[dict]:
    rows = db.all("SELECT role, content_json FROM messages WHERE conversation_id = ? ORDER BY id",
                  (conversation_id,))
    return [{"role": r["role"], "content": json.loads(r["content_json"])} for r in rows]


def save_turn(db: Database, conversation_id: int, turn_messages: list[dict]) -> None:
    with db.tx() as c:
        turn = c.execute("SELECT COALESCE(MAX(turn), 0) + 1 FROM messages WHERE conversation_id = ?",
                         (conversation_id,)).fetchone()[0]
        for m in turn_messages:
            c.execute("INSERT INTO messages(conversation_id, turn, role, content_json) VALUES (?,?,?,?)",
                      (conversation_id, turn, m["role"], json.dumps(m["content"], ensure_ascii=False)))
        c.execute("UPDATE conversations SET updated_at = datetime('now') WHERE id = ?", (conversation_id,))


def expand_uploads(messages: list[dict], uploads_dir) -> list[dict]:
    """Replace @upload:<file> placeholders with the image bytes (base64)."""
    out = copy.deepcopy(messages)
    for m in out:
        if not isinstance(m["content"], list):
            continue
        for block in m["content"]:
            if not isinstance(block, dict):
                continue
            src = block.get("source")
            if block.get("type") == "image" and src and str(src.get("data", "")).startswith(UPLOAD_PREFIX):
                name = src["data"][len(UPLOAD_PREFIX):]
                path = uploads_dir / name
                if path.parent != uploads_dir:  # no path tricks
                    raise AgentError("Invalid upload reference")
                src["data"] = base64.standard_b64encode(path.read_bytes()).decode()
    return out


def user_content(text: str, image_file: str | None, media_type: str | None,
                 now: datetime | None = None) -> list[dict]:
    blocks: list[dict] = []
    if image_file:
        blocks.append({"type": "image", "source": {"type": "base64", "media_type": media_type,
                                                   "data": UPLOAD_PREFIX + image_file}})
    blocks.append({"type": "text", "text": text or "Analyse this chart."})
    # The current time goes in the USER message (not the system prompt, which must stay
    # fixed for caching). Lets the AI judge data freshness, sessions and weekends.
    now = now or datetime.now().astimezone()
    blocks.append({"type": "text", "text": f"[context: user's local time {now.strftime('%A %Y-%m-%d %H:%M')} "
                                           f"(UTC{now.strftime('%z')[:3]}:{now.strftime('%z')[3:]})]"})
    return blocks


def _dump_blocks(content) -> list[dict]:
    return [b.model_dump(mode="json", exclude_none=True) for b in content]


# --- the model call ------------------------------------------------------------------
class Agent:
    def __init__(self, db: Database, client: Any, settings, provider):
        # `client` is an anthropic.Anthropic() instance (tests pass a fake one).
        self.db, self.client, self.settings, self.provider = db, client, settings, provider

    trimming_ok = True  # switched off if the API ever rejects context editing

    def _create(self, model: str, messages: list[dict], final: bool, version: int):
        """Model call. If the API rejects context editing (beta), retry once without it and
        stop using it - a missing cost optimisation must never break the chat."""
        trims = version >= 6 and Agent.trimming_ok  # older chats keep their exact request shape
        try:
            return self._call(model, messages, final, version, trims)
        except anthropic.BadRequestError as e:
            text = str(getattr(e, "message", e)).lower()
            if trims and ("context_management" in text or "context-management" in text or "clear_tool_uses" in text):
                log.warning("Context editing rejected by the API (%s) - continuing without it", e)
                Agent.trimming_ok = False
                return self._call(model, messages, final, version, False)
            raise

    def _call(self, model: str, messages: list[dict], final: bool, version: int, trims: bool):
        tools, system = AGENT_VERSIONS[version]
        common = dict(
            model=model,
            max_tokens=MAX_TOKENS,
            system=system,
            tools=tools,
            messages=messages,
            thinking={"type": "adaptive"},
            cache_control={"type": "ephemeral"},  # cache system + tools + history
        )
        if final:  # out of tool rounds: ask for an answer with what it has
            common["tool_choice"] = {"type": "none"}
        if trims:
            common["context_management"] = CONTEXT_MANAGEMENT
        if model == self.settings.model_analysis:
            # Strong model: if a safety filter declines (it can happen on unusual
            # requests), the API retries on a recommended fallback model automatically.
            return self.client.beta.messages.create(
                **common,
                output_config={"effort": self.settings.analysis_effort},
                betas=[FALLBACK_BETA] + ([CONTEXT_BETA] if trims else []),
                fallbacks="default",
            )
        if trims:
            return self.client.beta.messages.create(**common, output_config={"effort": "low"},
                                                    betas=[CONTEXT_BETA])
        return self.client.messages.create(**common, output_config={"effort": "low"})

    def run_turn(self, conversation_id: int, content: list[dict], on_step=None) -> TurnResult:
        """One question -> final answer. `on_step(event: dict)` reports progress live
        (thinking, each tool call) so the phone can show what the AI is doing."""
        step_cb = on_step or (lambda event: None)
        conv = self.db.one("SELECT * FROM conversations WHERE id = ?", (conversation_id,))
        if not conv:
            raise AgentError("Conversation not found")
        model = conv["model"]
        version = conv.get("agent_version") or 1
        allowed = {t["name"] for t in AGENT_VERSIONS[version][0]}
        ctx = ToolContext(self.db, self.provider, self.settings, conversation_id)
        history = load_history(self.db, conversation_id)
        turn: list[dict] = [{"role": "user", "content": content}]
        result = TurnResult(text="", model=model)

        for step in range(MAX_STEPS + 1):
            request_msgs = expand_uploads(history + turn, self.settings.uploads_dir)
            step_cb({"type": "thinking", "step": step})
            resp = self._create(model, request_msgs, final=(step == MAX_STEPS), version=version)
            result.cost_usd += costs.record(self.db, resp.model, "chat", resp.usage)
            result.model = resp.model
            result.stop_reason = resp.stop_reason

            if resp.stop_reason == "refusal":
                raise AgentError("The AI declined to answer this request. Try rephrasing it.")

            turn.append({"role": "assistant", "content": _dump_blocks(resp.content)})

            if resp.stop_reason == "pause_turn":
                continue
            tool_uses = [b for b in resp.content if b.type == "tool_use"]
            if resp.stop_reason != "tool_use" or not tool_uses:
                result.text = "\n\n".join(b.text for b in resp.content if b.type == "text").strip()
                if resp.stop_reason == "max_tokens":
                    result.text += "\n\n_(answer was cut off - ask me to continue)_"
                break

            # Run every requested tool; all results go back in ONE user message.
            results = []
            for tu in tool_uses:
                step_cb({"type": "tool", "name": tu.name, "input": dict(tu.input)})
                if tu.name in allowed:
                    output, is_error = run_tool(ctx, tu.name, dict(tu.input))
                else:
                    output, is_error = json.dumps({"error": f"Tool {tu.name} is not available"}), True
                results.append({"type": "tool_result", "tool_use_id": tu.id,
                                "content": output, "is_error": is_error})
                entry = {"name": tu.name, "input": dict(tu.input), "ok": not is_error}
                if tu.name == "propose_order" and not is_error:
                    entry["ticket_id"] = json.loads(output).get("id")  # chat shows the ticket card
                result.tools.append(entry)
            turn.append({"role": "user", "content": results})

        if not result.text:
            result.text = "(no answer)"
        save_turn(self.db, conversation_id, turn)
        return result

    # --- routine task on the cheap model -----------------------------------------
    def make_title(self, first_message: str) -> str:
        resp = self.client.messages.create(
            model=self.settings.model_routine,
            max_tokens=200,
            messages=[{"role": "user", "content": f"{TITLE_PROMPT}\n\n---\n{first_message[:1000]}"}],
            output_config={"effort": "low"},
        )
        costs.record(self.db, resp.model, "title", resp.usage)
        if resp.stop_reason == "refusal":
            return ""
        text = "".join(b.text for b in resp.content if b.type == "text").strip().strip('"')
        return text[:80]


def friendly_api_error(e: Exception) -> str:
    """Translate SDK exceptions into messages the phone can show."""
    if isinstance(e, anthropic.AuthenticationError):
        return "Anthropic API key is missing or invalid. Check ANTHROPIC_API_KEY in backend/.env."
    if isinstance(e, anthropic.PermissionDeniedError):
        return "Your Anthropic API key does not have access to this model."
    if isinstance(e, anthropic.NotFoundError):
        return "Model not found. Check MODEL_ANALYSIS / MODEL_ROUTINE in backend/.env."
    if isinstance(e, anthropic.RateLimitError):
        return "Too many requests to the AI right now. Wait a minute and try again."
    if isinstance(e, anthropic.BadRequestError):
        if "credit balance" in str(e.message).lower():
            return ("رصيد حساب Anthropic صفر. أضف رصيداً من console.anthropic.com ← Billing ثم حاول مجدداً.\n"
                    "Your Anthropic account has no credit. Add funds at console.anthropic.com → Billing, "
                    "then try again.")
        return f"The AI request was rejected: {e.message}"
    if isinstance(e, anthropic.APIStatusError):
        return f"AI service error ({e.status_code}). Try again shortly."
    if isinstance(e, anthropic.APIConnectionError):
        return "Cannot reach the AI service. Check the PC's internet connection."
    return f"Unexpected error: {type(e).__name__}"
