"""Pick the market data source from settings (MARKET_PROVIDER in .env)."""
from __future__ import annotations

from ..config import Settings
from .base import MarketDataError, MarketDataProvider, SymbolSpec, TIMEFRAMES, normalize_timeframe
from .mock import MockAccountProvider, MockProvider


def make_provider(settings: Settings) -> MarketDataProvider:
    if settings.market_provider == "mt5":
        from .mt5 import MT5Provider
        return MT5Provider(settings.mt5_login, settings.mt5_password, settings.mt5_server,
                           settings.mt5_path, settings.mt5_symbol_suffix,
                           server_offset_hours=settings.mt5_server_utc_offset, state_dir=settings.data_dir)
    if settings.market_provider == "mock":
        return MockProvider()
    if settings.market_provider == "mock-account":  # demo of the Account tab without MT5
        return MockAccountProvider()
    raise MarketDataError(f"Unknown MARKET_PROVIDER '{settings.market_provider}' (use mock or mt5)")


__all__ = ["make_provider", "MarketDataError", "MarketDataProvider", "SymbolSpec",
           "TIMEFRAMES", "normalize_timeframe", "MockProvider", "MockAccountProvider"]
