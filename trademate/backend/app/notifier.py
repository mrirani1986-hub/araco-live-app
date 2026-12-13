"""
Sends a notification to your phone.

Order: Web Push to every phone/browser where you enabled notifications. Telegram is
used depending on the setting in the Alerts tab:
  off       never
  fallback  only if no Web Push message could be delivered (default)
  always    in addition to Web Push
Every notification is saved in the database (Alerts tab -> history).
"""
from __future__ import annotations

import json
import logging

import httpx

from . import audit, telegram, webpush
from .config import Settings
from .db import Database

log = logging.getLogger("trademate.notify")


class Notifier:
    def __init__(self, db: Database, settings: Settings, http=None):
        self.db, self.settings = db, settings
        self.http = http or httpx  # tests pass a fake
        self.vapid_key = webpush.load_or_create_vapid_key(settings.data_dir / "vapid_private.pem")

    @property
    def public_key(self) -> str:
        return webpush.application_server_key(self.vapid_key)

    # --- subscriptions ---------------------------------------------------------------
    # Browsers' push services. Any other address is refused, so the server can't be made
    # to send requests to arbitrary hosts (e.g. devices on your home network).
    PUSH_HOSTS = ("fcm.googleapis.com", "updates.push.services.mozilla.com", "web.push.apple.com")
    PUSH_HOST_SUFFIXES = (".notify.windows.com", ".push.apple.com")

    @classmethod
    def push_host_allowed(cls, endpoint: str) -> bool:
        from urllib.parse import urlparse
        u = urlparse(endpoint)
        host = (u.hostname or "").lower()
        return (u.scheme == "https" and u.port in (None, 443)
                and (host in cls.PUSH_HOSTS or host.endswith(cls.PUSH_HOST_SUFFIXES)))

    def subscribe(self, sub: dict) -> None:
        endpoint = sub.get("endpoint", "")
        keys = sub.get("keys") or {}
        if not self.push_host_allowed(endpoint) or not keys.get("p256dh") or not keys.get("auth"):
            raise ValueError("Invalid push subscription (unknown push service)")
        self.db.execute(
            "INSERT INTO push_subscriptions(endpoint, keys_json) VALUES (?, ?) "
            "ON CONFLICT(endpoint) DO UPDATE SET keys_json = excluded.keys_json",
            (endpoint, json.dumps({"p256dh": keys["p256dh"], "auth": keys["auth"]})))

    def unsubscribe(self, endpoint: str) -> None:
        self.db.execute("DELETE FROM push_subscriptions WHERE endpoint = ?", (endpoint,))

    def subscription_count(self) -> int:
        return self.db.one("SELECT COUNT(*) AS n FROM push_subscriptions")["n"]

    # --- telegram settings ------------------------------------------------------------
    def telegram_status(self) -> dict:
        return {
            "token_configured": bool(self.settings.telegram_bot_token),
            "chat_connected": self.db.get_setting("telegram_chat_id") is not None,
            "chat_name": self.db.get_setting("telegram_chat_name", ""),
            "mode": self.db.get_setting("telegram_mode", "fallback"),
        }

    def connect_telegram(self) -> dict:
        if not self.settings.telegram_bot_token:
            raise telegram.TelegramError("TELEGRAM_BOT_TOKEN is not set in backend/.env")
        chat = telegram.find_latest_chat(self.settings.telegram_bot_token, self.http)
        self.db.set_setting("telegram_chat_id", chat["id"])
        self.db.set_setting("telegram_chat_name", chat["name"])
        telegram.send_message(self.settings.telegram_bot_token, chat["id"],
                              "✅ TradeMate connected. Alerts will arrive here.", self.http)
        audit.log(self.db, "settings", "telegram_connect", None, {"chat": chat["name"]})
        return chat

    # --- sending ----------------------------------------------------------------------
    def _send_push(self, title: str, body: str, url: str, tag: str) -> tuple[int, list[str]]:
        delivered, errors = 0, []
        payload = {"title": title, "body": body, "url": url, "tag": tag}
        for row in self.db.all("SELECT endpoint, keys_json FROM push_subscriptions"):
            if not self.push_host_allowed(row["endpoint"]):  # saved before the allowlist existed
                self.unsubscribe(row["endpoint"])
                continue
            sub = {"endpoint": row["endpoint"], "keys": json.loads(row["keys_json"])}
            try:
                url_, headers, data = webpush.build_request(sub, payload, self.vapid_key,
                                                            self.settings.vapid_contact)
                r = self.http.post(url_, content=data, headers=headers, timeout=15)
                if r.status_code in (200, 201, 202):
                    delivered += 1
                elif r.status_code in (404, 410):  # phone unsubscribed / app uninstalled
                    self.unsubscribe(row["endpoint"])
                    errors.append("push subscription expired (removed)")
                else:
                    errors.append(f"push HTTP {r.status_code}")
            except Exception as e:
                errors.append(f"push failed: {type(e).__name__}")
        return delivered, errors

    def notify(self, title: str, body: str, url: str = "/#alerts", tag: str = "trademate",
               alert_id: int | None = None) -> dict:
        channels: list[str] = []
        pushed, errors = self._send_push(title, body, url, tag)
        if pushed:
            channels.append(f"push x{pushed}")

        tg = self.telegram_status()
        want_tg = tg["mode"] == "always" or (tg["mode"] == "fallback" and not pushed)
        if want_tg and tg["token_configured"] and tg["chat_connected"]:
            try:
                telegram.send_message(self.settings.telegram_bot_token,
                                      self.db.get_setting("telegram_chat_id"), f"{title}\n{body}", self.http)
                channels.append("telegram")
            except telegram.TelegramError as e:
                errors.append(f"telegram: {e}")

        result = {"delivered": bool(channels), "channels": channels, "errors": errors}
        self.db.execute(
            "INSERT INTO notifications(title, body, alert_id, channels, errors) VALUES (?,?,?,?,?)",
            (title, body, alert_id, ", ".join(channels), "; ".join(errors)))
        audit.log(self.db, "notification", title, {"body": body, "alert_id": alert_id}, result,
                  ok=bool(channels))
        if not channels:
            log.warning("Notification not delivered: %s (%s)", title, errors)
        return result

    def recent(self, limit: int = 30) -> list[dict]:
        return self.db.all("SELECT * FROM notifications ORDER BY id DESC LIMIT ?", (limit,))
