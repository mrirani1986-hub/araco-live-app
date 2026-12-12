"""
Mock market data: realistic-looking but FAKE prices, for tests and for trying the
app before MT5 is connected. Every result is labelled  source: "MOCK".

The data is deterministic (same symbol + timeframe -> same candles within a time
bucket), and all timeframes end at the same current price, so the agent never
sees contradictory numbers.
"""
from __future__ import annotations

import hashlib
from datetime import datetime, timedelta, timezone

import numpy as np
import pandas as pd

from .aliases import canonical
from .base import TIMEFRAMES, MarketDataError, MarketDataProvider, SymbolSpec, normalize_timeframe

# symbol: (base price, spec-kwargs)
_SPECS = {
    "XAUUSD": (2650.0, dict(description="Gold vs US Dollar", digits=2, contract_size=100,
                            tick_size=0.01, tick_value=1.0, asset_class="metal")),
    "XAGUSD": (31.0, dict(description="Silver vs US Dollar", digits=3, contract_size=5000,
                          tick_size=0.001, tick_value=5.0, asset_class="metal")),
    "EURUSD": (1.0800, dict(description="Euro vs US Dollar", digits=5, contract_size=100000,
                            tick_size=0.00001, tick_value=1.0)),
    "GBPUSD": (1.2700, dict(description="Pound vs US Dollar", digits=5, contract_size=100000,
                            tick_size=0.00001, tick_value=1.0)),
    "USDJPY": (150.00, dict(description="US Dollar vs Yen", digits=3, contract_size=100000,
                            tick_size=0.001, tick_value=0.6667)),
    "BTCUSD": (95000.0, dict(description="Bitcoin vs US Dollar", digits=2, contract_size=1,
                             tick_size=0.01, tick_value=0.01, asset_class="crypto")),
    "ETHUSD": (3400.0, dict(description="Ethereum vs US Dollar", digits=2, contract_size=1,
                            tick_size=0.01, tick_value=0.01, asset_class="crypto")),
    "US500": (5800.0, dict(description="US 500 Index CFD", digits=2, contract_size=10,
                           tick_size=0.01, tick_value=0.1, asset_class="index")),
    "US100": (20500.0, dict(description="US Tech 100 Index CFD", digits=2, contract_size=1,
                            tick_size=0.01, tick_value=0.01, asset_class="index")),
    "USOIL": (70.0, dict(description="WTI Crude Oil CFD", digits=2, contract_size=1000,
                         tick_size=0.01, tick_value=10.0, asset_class="energy")),
    "AAPL": (230.0, dict(description="Apple Inc. CFD", digits=2, contract_size=1,
                         tick_size=0.01, tick_value=0.01, asset_class="stock",
                         volume_min=1, volume_step=1, volume_max=1000)),
}

# Typical % volatility per 1-minute bar (rough, just to look plausible)
_VOL = {"forex": 0.00012, "metal": 0.00025, "crypto": 0.0007, "index": 0.0002,
        "energy": 0.0004, "stock": 0.0004}


def _seed(*parts: str) -> int:
    return int(hashlib.sha256("|".join(parts).encode()).hexdigest()[:8], 16)


class MockProvider(MarketDataProvider):
    name = "mock"
    is_mock = True

    def __init__(self, now: datetime | None = None):
        # `now` can be fixed in tests for fully repeatable data.
        self._fixed_now = now

    def _now(self) -> datetime:
        return self._fixed_now or datetime.now(timezone.utc)

    def resolve_symbol(self, symbol: str) -> str:
        s = canonical(symbol)
        if s not in _SPECS:
            raise MarketDataError(
                f"Unknown symbol '{symbol}'. Available: {', '.join(sorted(_SPECS))}")
        return s

    def list_symbols(self) -> list[str]:
        return sorted(_SPECS)

    def symbol_spec(self, symbol: str) -> SymbolSpec:
        s = self.resolve_symbol(symbol)
        kw = dict(volume_min=0.01, volume_max=100.0, volume_step=0.01)
        kw.update(_SPECS[s][1])
        return SymbolSpec(symbol=s, **kw)

    def _current_price(self, s: str) -> float:
        """Slowly drifting 'live' price: changes every minute, deterministic."""
        base = _SPECS[s][0]
        minute = int(self._now().timestamp() // 60)
        rng = np.random.default_rng(_seed(s, "drift", str(minute // 1440)))
        day_drift = rng.normal(0, 0.01)
        rng2 = np.random.default_rng(_seed(s, "tick", str(minute)))
        return base * (1 + day_drift + rng2.normal(0, 0.0005))

    def get_price(self, symbol: str) -> dict:
        s = self.resolve_symbol(symbol)
        spec = self.symbol_spec(s)
        mid = self._current_price(s)
        spread = max(spec.tick_size * 10, mid * 0.00008)
        return {
            "symbol": s,
            "bid": round(mid - spread / 2, spec.digits),
            "ask": round(mid + spread / 2, spec.digits),
            "spread": round(spread, spec.digits),
            "time": self._now().strftime("%Y-%m-%d %H:%M:%S UTC"),
        }

    def get_candles(self, symbol: str, timeframe: str, count: int) -> pd.DataFrame:
        s = self.resolve_symbol(symbol)
        tf = normalize_timeframe(timeframe)
        want = max(10, min(int(count), 2000))
        # Always build the same 2000-candle history and return its tail, so asking for
        # 100 or 300 candles gives the SAME recent candles (no contradictions).
        count = 2000
        spec = self.symbol_spec(s)
        minutes = TIMEFRAMES[tf]
        now = self._now()
        bucket = int(now.timestamp() // (minutes * 60))
        rng = np.random.default_rng(_seed(s, tf, str(bucket)))

        # Random walk with gentle regimes (trend up / down / range) so indicators
        # have something to find. Built backwards from today's price.
        vol = _VOL[spec.asset_class] * np.sqrt(minutes)
        regime = np.repeat(rng.normal(0, vol * 0.35, size=count // 40 + 1), 40)[:count]
        rets = rng.normal(0, vol, size=count) + regime
        closes = np.empty(count)
        closes[-1] = self._current_price(s)
        for i in range(count - 2, -1, -1):
            closes[i] = closes[i + 1] / (1 + rets[i + 1])
        opens = np.concatenate([[closes[0] * (1 - rets[0])], closes[:-1]])
        wick = np.abs(rng.normal(0, vol * 0.6, size=(2, count)))
        highs = np.maximum(opens, closes) * (1 + wick[0])
        lows = np.minimum(opens, closes) * (1 - wick[1])

        end = datetime.fromtimestamp(bucket * minutes * 60, tz=timezone.utc)
        times = [end - timedelta(minutes=minutes * (count - 1 - i)) for i in range(count)]
        d = spec.digits
        return pd.DataFrame({
            "time": pd.to_datetime(times, utc=True),
            "open": np.round(opens, d), "high": np.round(highs, d),
            "low": np.round(lows, d), "close": np.round(closes, d),
            "volume": rng.integers(100, 5000, size=count),
        }).tail(want).reset_index(drop=True)


class MockAccountProvider(MockProvider):
    """Mock prices PLUS a fake demo account with two open positions and some history.
    Used for demos/tests of the Account tab (Phase 4). All values are labelled MOCK."""

    supports_account = True

    # (symbol, direction, volume, open offset from current price, sl offset, tp offset)
    OPEN = [("XAUUSD", "buy", 0.10, -8.0, -20.0, 25.0),
            ("EURUSD", "sell", 0.50, 0.0012, None, -0.0040)]   # no stop-loss -> a warning
    balance = 10_000.0

    def __init__(self, now=None):
        super().__init__(now)
        self.paper: list[dict] = []          # positions opened by PaperTrader (Phase 5)
        self.closed_samples: set[int] = set()  # sample positions "closed" by PaperTrader

    def _profit(self, symbol, direction, volume, price_open, price_now) -> float:
        spec = self.symbol_spec(symbol)
        sign = 1 if direction == "buy" else -1
        return round(sign * (price_now - price_open) / spec.tick_size * spec.tick_value * volume, 2)

    def positions(self) -> list[dict]:
        out = []
        for i, (sym, d, vol, off, sl, tp) in enumerate(self.OPEN):
            p = self.get_price(sym)
            now = p["bid"] if d == "buy" else p["ask"]
            spec = self.symbol_spec(sym)
            mid = (p["bid"] + p["ask"]) / 2
            open_ = round(mid + off, spec.digits)
            out.append({
                "ticket": 1000 + i, "symbol": sym, "direction": d, "volume": vol, "price_open": open_,
                "sl": None if sl is None else round(open_ + sl, spec.digits),
                "tp": None if tp is None else round(open_ + tp, spec.digits),
                "price_current": now, "profit": self._profit(sym, d, vol, open_, now), "swap": 0.0,
                "opened_at": self._now().strftime("%Y-%m-%d 08:00") + " (server)",
            })
        out = [p for p in out if p["ticket"] not in self.closed_samples]
        for x in self.paper:
            p = self.get_price(x["symbol"])
            now = p["bid"] if x["direction"] == "buy" else p["ask"]
            out.append({**x, "price_current": now, "swap": 0.0, "opened_at": "paper",
                        "profit": self._profit(x["symbol"], x["direction"], x["volume"], x["price_open"], now)})
        return out

    def account_info(self) -> dict:
        floating = sum(p["profit"] for p in self.positions())
        margin = 450.0
        equity = self.balance + floating
        return {"login": 12345678, "server": "MOCK-Demo", "currency": "USD", "name": "Demo",
                "balance": self.balance, "equity": round(equity, 2), "margin": margin,
                "free_margin": round(equity - margin, 2), "margin_level": round(equity / margin * 100, 1),
                "leverage": 100, "profit": round(floating, 2), "account_type": "demo"}

    def closed_positions(self, days: int = 7) -> list[dict]:
        today = self._now()
        day = lambda n: (today - timedelta(days=n)).strftime("%Y-%m-%d")  # noqa: E731
        rows = [
            {"position_id": 501, "symbol": "XAUUSD", "direction": "buy", "volume": 0.1, "entry": 2640.0,
             "exit": 2660.0, "stop_loss": 2630.0, "take_profit": 2660.0,
             "opened_at": day(3) + " 09:15", "closed_at": day(3) + " 13:40", "profit": 196.5},
            {"position_id": 502, "symbol": "EURUSD", "direction": "sell", "volume": 0.3, "entry": 1.0850,
             "exit": 1.0870, "stop_loss": 1.0870, "take_profit": 1.0800,
             "opened_at": day(2) + " 10:00", "closed_at": day(2) + " 11:30", "profit": -62.1},
            {"position_id": 503, "symbol": "XAUUSD", "direction": "sell", "volume": 0.05, "entry": 2665.0,
             "exit": 2655.0, "stop_loss": None, "take_profit": None,
             "opened_at": day(1) + " 14:00", "closed_at": day(1) + " 16:20", "profit": 48.9},
        ]
        return [r for r in rows if r["closed_at"] >= day(days)]
