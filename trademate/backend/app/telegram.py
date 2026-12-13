"""
Telegram fallback for alerts.

Setup (once):
 1. In Telegram, open @BotFather, send /newbot, follow the steps, copy the token.
 2. Put it in .env as TELEGRAM_BOT_TOKEN=... then run  python -m app.cli encrypt-env
    and restart TradeMate.
 3. Open your new bot in Telegram and send it any message (e.g. "hi").
 4. In the app: Alerts -> Telegram -> Connect. TradeMate finds your chat and saves it.

The bot token stays on the PC. Only your own chat id is stored.
"""
from __future__ import annotations

import httpx

API = "https://api.telegram.org/bot{token}/{method}"


class TelegramError(Exception):
    pass


def _call(token: str, method: str, payload: dict | None = None, http=None) -> dict:
    http = http or httpx
    try:
        r = http.post(API.format(token=token, method=method), json=payload or {}, timeout=15)
        data = r.json()
    except Exception as e:  # network problem or non-JSON answer
        raise TelegramError(f"Cannot reach Telegram: {type(e).__name__}") from None
    if not data.get("ok"):
        raise TelegramError(data.get("description", "Telegram error"))
    return data["result"]


def send_message(token: str, chat_id: int | str, text: str, http=None) -> None:
    _call(token, "sendMessage", {"chat_id": chat_id, "text": text[:4000],
                                 "disable_web_page_preview": True}, http)


def find_latest_chat(token: str, http=None) -> dict:
    """The private chat that most recently messaged the bot: {'id', 'name'}."""
    updates = _call(token, "getUpdates", {"limit": 100, "timeout": 0}, http)
    for upd in reversed(updates):
        msg = upd.get("message") or upd.get("edited_message")
        if msg and msg.get("chat", {}).get("type") == "private":
            chat = msg["chat"]
            name = " ".join(filter(None, [chat.get("first_name"), chat.get("last_name")])) or chat.get("username", "")
            return {"id": chat["id"], "name": name}
    raise TelegramError("No message found. Open your bot in Telegram, send it 'hi', then try again.")
