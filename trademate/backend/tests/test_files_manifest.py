"""files.txt (used by get-trademate.ps1 to download updates) must list every project file."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]          # the trademate folder
SKIP_DIRS = {"__pycache__", ".pytest_cache", ".venv", "venv", "data"}
SKIP_FILES = {".env"}


def test_files_txt_matches_the_project():
    listed = {line.strip() for line in (ROOT / "files.txt").read_text().splitlines() if line.strip()}
    actual = {
        p.relative_to(ROOT).as_posix() for p in ROOT.rglob("*")
        if p.is_file() and not (set(p.relative_to(ROOT).parts) & SKIP_DIRS) and p.name not in SKIP_FILES
        and not p.name.endswith(".pyc")
    }
    missing = sorted(actual - listed)
    extra = sorted(listed - actual)
    assert not missing, f"Add to files.txt (run: git ls-files . > files.txt): {missing}"
    assert not extra, f"Listed in files.txt but missing: {extra}"
