"""
MetaTrader 5 market data (works with Amana or any MT5 broker).

Requirements (Windows only):
  1. MetaTrader 5 terminal installed, open, and logged in to your account.
  2. `pip install MetaTrader5` (included in requirements.txt on Windows).

Two ways to connect:
  A) Recommended: leave MT5_LOGIN / MT5_PASSWORD empty in .env. TradeMate attaches
     to the terminal you already logged into - no broker password stored anywhere.
  B) Fill MT5_LOGIN, MT5_PASSWORD (encrypted), MT5_SERVER to log in automatically.

Phase 1 uses MT5 for READ-ONLY prices and candles. Nothing here can place orders.
Note: candle times from MT5 are in your broker's SERVER time zone.
"""
from __future__ import annotations

import threading
from datetime import datetime, timezone

import pandas as pd

from .aliases import canonical
from .base import MarketDataError, MarketDataProvider, SymbolSpec, normalize_timeframe

try:  # the package only exists on Windows
    import MetaTrader5 as mt5  # type: ignore
except ImportError:  # pragma: no cover - exercised on Windows only
    mt5 = None


class MT5Provider(MarketDataProvider):
    name = "mt5"

    def __init__(self, login: str = "", password: str = "", server: str = "",
                 path: str = "", symbol_suffix: str = "", module=None):
        # `module` lets tests pass a fake MetaTrader5 module.
        self.mt5 = module or mt5
        if self.mt5 is None:
            raise MarketDataError(
                "The MetaTrader5 Python package is not installed. It only works on Windows: "
                "run  pip install MetaTrader5  on the PC where MT5 is installed.")
        self.login, self.password, self.server = login, password, server
        self.path, self.suffix = path, symbol_suffix
        self._lock = threading.Lock()  # the MT5 library is not thread-safe
        self._symbol_cache: dict[str, str] = {}

    # --- connection ---------------------------------------------------------
    def _connect(self) -> None:
        m = self.mt5
        if m.terminal_info() is not None:
            return
        kwargs = {}
        if self.path:
            kwargs["path"] = self.path
        if self.login:
            kwargs.update(login=int(self.login), password=self.password, server=self.server)
        if not m.initialize(**kwargs):
            raise MarketDataError(
                f"Cannot connect to MetaTrader 5 ({m.last_error()}). Is the terminal open and logged in?")

    def status(self) -> dict:
        with self._lock:
            try:
                self._connect()
                acc = self.mt5.account_info()
                term = self.mt5.terminal_info()
                return {
                    "provider": self.name, "connected": True, "mock": False,
                    "server": getattr(acc, "server", ""),
                    "account_type": "demo" if getattr(acc, "trade_mode", 0) == 0 else "real",
                    "terminal_connected": bool(getattr(term, "connected", False)),
                }
            except MarketDataError as e:
                return {"provider": self.name, "connected": False, "mock": False, "error": str(e)}

    # --- symbols ------------------------------------------------------------
    def resolve_symbol(self, symbol: str) -> str:
        want = canonical(symbol)
        if want in self._symbol_cache:
            return self._symbol_cache[want]
        with self._lock:
            self._connect()
            m = self.mt5
            candidates = [want + self.suffix, want] if self.suffix else [want]
            found = next((c for c in candidates if m.symbol_info(c) is not None), None)
            if found is None:  # brokers sometimes add prefixes/suffixes: search
                matches = m.symbols_get(f"*{want}*") or []
                names = sorted((s.name for s in matches), key=len)
                found = names[0] if names else None
            if found is None:
                raise MarketDataError(f"Symbol '{symbol}' not found at your broker.")
            m.symbol_select(found, True)  # make sure it's in Market Watch
        self._symbol_cache[want] = found
        return found

    def list_symbols(self) -> list[str]:
        with self._lock:
            self._connect()
            return sorted(s.name for s in (self.mt5.symbols_get() or []) if getattr(s, "visible", True))

    def symbol_spec(self, symbol: str) -> SymbolSpec:
        s = self.resolve_symbol(symbol)
        with self._lock:
            info = self.mt5.symbol_info(s)
        if info is None:
            raise MarketDataError(f"No contract details for {s}.")
        return SymbolSpec(
            symbol=s, description=info.description, digits=info.digits,
            contract_size=info.trade_contract_size, tick_size=info.trade_tick_size,
            tick_value=info.trade_tick_value, volume_min=info.volume_min,
            volume_max=info.volume_max, volume_step=info.volume_step,
            currency_profit=info.currency_profit, asset_class="broker",
        )

    # --- prices -------------------------------------------------------------
    def get_price(self, symbol: str) -> dict:
        s = self.resolve_symbol(symbol)
        with self._lock:
            tick = self.mt5.symbol_info_tick(s)
            info = self.mt5.symbol_info(s)
        if tick is None or info is None:
            raise MarketDataError(f"No live price for {s} (market closed or symbol disabled?).")
        return {
            "symbol": s, "bid": tick.bid, "ask": tick.ask,
            "spread": round(tick.ask - tick.bid, info.digits),
            "time": datetime.fromtimestamp(tick.time, tz=timezone.utc).strftime("%Y-%m-%d %H:%M:%S") + " (server)",
        }

    def get_candles(self, symbol: str, timeframe: str, count: int) -> pd.DataFrame:
        s = self.resolve_symbol(symbol)
        tf = normalize_timeframe(timeframe)
        count = max(10, min(int(count), 2000))
        with self._lock:
            rates = self.mt5.copy_rates_from_pos(s, getattr(self.mt5, f"TIMEFRAME_{tf}"), 0, count)
        if rates is None or len(rates) == 0:
            raise MarketDataError(f"No candles for {s} {tf} ({self.mt5.last_error()}).")
        df = pd.DataFrame(rates)
        df["time"] = pd.to_datetime(df["time"], unit="s", utc=True)
        df = df.rename(columns={"tick_volume": "volume"})
        return df[["time", "open", "high", "low", "close", "volume"]].reset_index(drop=True)
