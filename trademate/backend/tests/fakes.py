"""Fake HTTP client for push/Telegram tests: records requests, returns scripted answers."""
from types import SimpleNamespace


class FakeHttp:
    def __init__(self, push_status=201, telegram_updates=None, telegram_ok=True):
        self.posts = []
        self.push_status = push_status
        self.telegram_updates = telegram_updates or []
        self.telegram_ok = telegram_ok

    def post(self, url, json=None, content=None, headers=None, timeout=None):
        self.posts.append({"url": url, "json": json, "content": content, "headers": headers})
        if "api.telegram.org" in url:
            if not self.telegram_ok:
                return SimpleNamespace(status_code=401, json=lambda: {"ok": False, "description": "Unauthorized"})
            result = self.telegram_updates if url.endswith("getUpdates") else {"message_id": 1}
            return SimpleNamespace(status_code=200, json=lambda: {"ok": True, "result": result})
        return SimpleNamespace(status_code=self.push_status, json=lambda: {})

    def pushes(self):
        return [p for p in self.posts if "telegram" not in p["url"]]

    def telegrams(self):
        return [p for p in self.posts if p["url"].endswith("sendMessage")]
