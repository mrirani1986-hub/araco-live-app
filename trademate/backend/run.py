"""
Start TradeMate:   python run.py

Then open http://localhost:8000 on this PC, or your HTTPS tunnel address on the phone.
"""
import logging

import uvicorn

from app.config import load_settings
from app.main import create_app

if __name__ == "__main__":
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s")
    # The HTTP libraries log every request URL at INFO. Telegram puts the bot TOKEN in the
    # URL, so keep them quiet (warnings and errors still show).
    for noisy in ("httpx", "httpx2", "httpcore", "httpcore2"):
        logging.getLogger(noisy).setLevel(logging.WARNING)
    settings = load_settings()
    if settings.host not in ("127.0.0.1", "localhost"):
        print("WARNING: HOST is not 127.0.0.1 - the app is reachable without HTTPS on your network.")
    # proxy_headers: trust the tunnel running on this same PC
    uvicorn.run(create_app(settings, run_background=True), host=settings.host, port=settings.port,
                proxy_headers=True, forwarded_allow_ips="127.0.0.1")
