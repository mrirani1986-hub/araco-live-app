"""
The interface every market-data source implements (mock, MT5, maybe Binance later).

The agent and tools only talk to this interface, so switching from mock data to
your real MT5 terminal is one line in .env:  MARKET_PROVIDER=mt5
"""
from __future__ import annotations

from abc import ABC, abstractmethod
from dataclasses import asdict, dataclass

import pandas as pd

# Timeframes the app understands, with their length in minutes.
TIMEFRAMES = {
    "M1": 1, "M5": 5, "M15": 15, "M30": 30,
    "H1": 60, "H4": 240, "D1": 1440, "W1": 10080,
}


class MarketDataError(Exception):
    """A clear, user-facing problem (unknown symbol, terminal closed, ...)."""


@dataclass
class SymbolSpec:
    """Contract details needed for position sizing (all from the broker in MT5)."""
    symbol: str
    description: str
    digits: int             # decimals in the price
    contract_size: float    # units per 1.00 lot (e.g. 100 oz gold)
    tick_size: float        # smallest price move
    tick_value: float       # profit/loss of 1 tick for 1.00 lot, in account currency
    volume_min: float
    volume_max: float
    volume_step: float
    currency_profit: str = "USD"
    asset_class: str = "forex"

    def to_dict(self) -> dict:
        return asdict(self)


def normalize_timeframe(tf: str) -> str:
    tf = (tf or "").strip().upper()
    aliases = {"1H": "H1", "4H": "H4", "1D": "D1", "D": "D1", "W": "W1", "1W": "W1",
               "15M": "M15", "5M": "M5", "30M": "M30", "1M": "M1"}
    tf = aliases.get(tf, tf)
    if tf not in TIMEFRAMES:
        raise MarketDataError(f"Unknown timeframe '{tf}'. Use one of: {', '.join(TIMEFRAMES)}")
    return tf


class MarketDataProvider(ABC):
    name: str = "base"
    is_mock: bool = False

    @abstractmethod
    def resolve_symbol(self, symbol: str) -> str:
        """Turn 'gold', 'XAUUSD', 'الذهب' into the broker's exact symbol name."""

    @abstractmethod
    def get_price(self, symbol: str) -> dict:
        """{'symbol', 'bid', 'ask', 'spread', 'time'}"""

    @abstractmethod
    def get_candles(self, symbol: str, timeframe: str, count: int) -> pd.DataFrame:
        """DataFrame with columns: time, open, high, low, close, volume (oldest first)."""

    @abstractmethod
    def symbol_spec(self, symbol: str) -> SymbolSpec:
        ...

    @abstractmethod
    def list_symbols(self) -> list[str]:
        ...

    def status(self) -> dict:
        return {"provider": self.name, "connected": True, "mock": self.is_mock}

    # --- account (Phase 4, READ-ONLY: there is deliberately no order code here) -------
    supports_account: bool = False

    def account_info(self) -> dict:
        """{'login','server','currency','balance','equity','margin','free_margin',
        'margin_level','leverage','account_type': 'demo'|'real'}"""
        raise MarketDataError("This data source has no trading account.")

    def positions(self) -> list[dict]:
        """Open positions: {'ticket','symbol','direction','volume','price_open','sl','tp',
        'price_current','profit','swap','opened_at'}"""
        raise MarketDataError("This data source has no trading account.")

    def closed_positions(self, days: int = 7) -> list[dict]:
        """Positions closed in the last `days` days, one row per position:
        {'position_id','symbol','direction','volume','entry','exit','stop_loss','take_profit',
        'opened_at','closed_at','profit'}  (profit includes commission + swap)."""
        raise MarketDataError("This data source has no trading account.")
