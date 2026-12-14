"""The phone only notices an update when these version numbers move together."""
import re
from pathlib import Path

from app import VERSION

FRONTEND = Path(__file__).resolve().parents[2] / "frontend"


def test_app_js_version_matches_server():
    js = (FRONTEND / "js" / "app.js").read_text(encoding="utf-8")
    assert f'const APP_VERSION = "{VERSION}";' in js


def test_index_html_asks_for_this_version_of_every_file():
    html = (FRONTEND / "index.html").read_text(encoding="utf-8")
    refs = re.findall(r'(?:src|href)="((?:js|css)/[^"]+)"', html)
    assert refs, "no app files found in index.html"
    for ref in refs:
        assert ref.endswith(f"?v={VERSION}"), ref
