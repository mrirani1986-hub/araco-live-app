"""
Claude API cost tracking (shown as a running counter in Settings).

Prices are US$ per 1 million tokens, Anthropic list prices (Nov 2026).
Check https://www.anthropic.com/pricing if they change and edit this table.
Cache writes cost 1.25x the input price; cache reads are listed separately.
"""
from __future__ import annotations

from .db import Database

PRICES = {
    #  model                 input  output  cache_read
    "claude-opus-5-5":    (4.00, 20.00, 0.20),
    "claude-opus-5":      (5.00, 25.00, 0.50),   # possible safety fallback model
    "claude-opus-4-8":    (5.00, 25.00, 0.50),   # possible safety fallback model
    "claude-sonnet-5-5":  (2.00, 10.00, 0.10),
    "claude-haiku-5-5":   (0.10, 0.50, 0.01),
}
DEFAULT_PRICE = (5.00, 25.00, 0.50)  # unknown model: assume the expensive end


def price_for(model: str) -> tuple[float, float, float]:
    for name, price in PRICES.items():
        if model == name or model.startswith(name + "-"):
            return price
    return DEFAULT_PRICE


def cost_of(model: str, input_tokens: int, output_tokens: int,
            cache_read: int = 0, cache_write: int = 0) -> float:
    p_in, p_out, p_read = price_for(model)
    return (
        input_tokens * p_in
        + output_tokens * p_out
        + cache_read * p_read
        + cache_write * p_in * 1.25
    ) / 1_000_000


def record(db: Database, model: str, purpose: str, usage) -> float:
    """Store one API call's usage. `usage` is response.usage from the SDK."""
    inp = getattr(usage, "input_tokens", 0) or 0
    out = getattr(usage, "output_tokens", 0) or 0
    c_read = getattr(usage, "cache_read_input_tokens", 0) or 0
    c_write = getattr(usage, "cache_creation_input_tokens", 0) or 0
    cost = cost_of(model, inp, out, c_read, c_write)
    db.execute(
        "INSERT INTO api_usage(model, purpose, input_tokens, output_tokens, "
        "cache_read_tokens, cache_write_tokens, cost_usd) VALUES (?,?,?,?,?,?,?)",
        (model, purpose, inp, out, c_read, c_write, cost),
    )
    return cost


def summary(db: Database) -> dict:
    def period(where: str) -> dict:
        row = db.one(
            "SELECT COALESCE(SUM(cost_usd),0) AS cost, COUNT(*) AS calls, "
            "COALESCE(SUM(input_tokens + cache_read_tokens + cache_write_tokens),0) AS input_tokens, "
            f"COALESCE(SUM(output_tokens),0) AS output_tokens FROM api_usage {where}"
        )
        row["cost"] = round(row["cost"], 4)
        return row

    by_model = db.all(
        "SELECT model, ROUND(SUM(cost_usd), 4) AS cost, COUNT(*) AS calls "
        "FROM api_usage GROUP BY model ORDER BY cost DESC"
    )
    return {
        "today": period("WHERE date(at) = date('now')"),
        "month": period("WHERE strftime('%Y-%m', at) = strftime('%Y-%m', 'now')"),
        "total": period(""),
        "by_model": by_model,
    }
