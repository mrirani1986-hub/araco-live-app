"""
MetaTrader 5 market data (works with Amana or any MT5 broker).

Requirements (Windows only):
  1. MetaTrader 5 terminal installed, open, and logged in to your account.
  2. `pip install MetaTrader5` (included in requirements.txt on Windows).

Two ways to connect:
  A) Recommended: leave MT5_LOGIN / MT5_PASSWORD empty in .env. TradeMate attaches
     to the terminal you already logged into - no broker password stored anywhere.
  B) Fill MT5_LOGIN, MT5_PASSWORD (encrypted), MT5_SERVER to log in automatically.

This module is READ-ONLY: prices, candles, account, positions and history.
Nothing here can place, modify or close orders (there is no order_send call).
Note: candle times from MT5 are in your broker's SERVER time zone.
"""
from __future__ import annotations

import threading
import time
from datetime import datetime, timedelta, timezone
from pathlib import Path

import pandas as pd

from .aliases import canonical
from .base import TIMEFRAMES, MarketDataError, MarketDataProvider, SymbolSpec, normalize_timeframe

try:  # the package only exists on Windows
    import MetaTrader5 as mt5  # type: ignore
except ImportError:  # pragma: no cover - exercised on Windows only
    mt5 = None


def _fmt_time(ts: int) -> str:
    return datetime.fromtimestamp(ts, tz=timezone.utc).strftime("%Y-%m-%d %H:%M:%S")


class MT5Provider(MarketDataProvider):
    name = "mt5"

    def __init__(self, login: str = "", password: str = "", server: str = "",
                 path: str = "", symbol_suffix: str = "", module=None,
                 server_offset_hours: float | None = None, state_dir: Path | None = None,
                 clock=time.time, sleep=time.sleep):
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
        # Broker server clock vs UTC, needed to tell a live quote from Friday's last one.
        # MT5 stamps ticks in SERVER time. We learn the offset only from a tick that MOVES
        # while we watch (proof the market is live), round it to 30 min, and remember it.
        self._clock = clock
        self._sleep = sleep
        self._offset_file = (state_dir / "mt5_server_offset.txt") if state_dir else None
        self._last_tick: dict[str, int] = {}
        self.server_offset: int | None = None
        if server_offset_hours is not None:
            self.server_offset = int(round(server_offset_hours * 3600))
        elif self._offset_file and self._offset_file.exists():
            try:
                self.server_offset = int(self._offset_file.read_text().strip())
            except ValueError:
                pass

    STALE_SECONDS = 600  # a quote older than 10 minutes = market closed (or symbol halted)
    CANDLE_RETRIES = 3

    def _quote_is_live(self, symbol: str, tick_time: int) -> bool | None:
        """True live / False stale / None unknown (offset not learned yet)."""
        now = self._clock()
        prev = self._last_tick.get(symbol)
        self._last_tick[symbol] = tick_time
        if prev is not None and tick_time > prev:            # the price moved: market is live
            offset = int(round((tick_time - now) / 1800) * 1800)
            if abs(offset) <= 14 * 3600 and offset != self.server_offset:
                self.server_offset = offset
                if self._offset_file:
                    try:
                        self._offset_file.write_text(str(offset))
                    except OSError:
                        pass
        if self.server_offset is None:
            return None
        return (now + self.server_offset) - tick_time <= self.STALE_SECONDS

    def trading_permissions(self) -> dict:
        """MT5's own switches: the 'Algo Trading' toolbar button and the account's trade right."""
        with self._lock:
            self._connect()
            term = self.mt5.terminal_info()
            acc = self.mt5.account_info()
        return {"algo_trading": bool(getattr(term, "trade_allowed", False)),
                "account_trade_allowed": bool(getattr(acc, "trade_allowed", True)),
                "expert_allowed": bool(getattr(acc, "trade_expert", True))}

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
        if info is None:
            raise MarketDataError(f"No contract details for {s} (symbol disabled?).")
        if tick is not None and tick.bid > 0 and tick.ask > 0:
            live = self._quote_is_live(s, int(tick.time))
            out = {
                "symbol": s, "bid": tick.bid, "ask": tick.ask,
                "spread": round(tick.ask - tick.bid, info.digits),
                "time": _fmt_time(tick.time) + " (server)",
                "market_open": live is not False,
            }
            if live is False:
                out["note"] = ("Last quote is old - market is closed. These are the LAST prices, "
                               "not live ones.")
            return out
        # No live quote (weekend, holiday, or symbol just added to Market Watch):
        # use the last closed price from candles - and say so clearly. Never return 0.
        with self._lock:
            rates = self.mt5.copy_rates_from_pos(s, self.mt5.TIMEFRAME_M1, 0, 1)
        if rates is None or len(rates) == 0:
            raise MarketDataError(
                f"No price for {s}: no live quote and no candle history. Open {s} in MT5 "
                "(Market Watch) once so the terminal downloads its data, then try again.")
        close = float(rates[-1]["close"])
        return {
            "symbol": s, "bid": close, "ask": close, "spread": None,
            "time": _fmt_time(int(rates[-1]["time"])) + " (server, last candle)",
            "market_open": False,
            "note": "No live quote - market is probably closed. This is the LAST CLOSE, not a live price.",
        }

    def get_candles(self, symbol: str, timeframe: str, count: int) -> pd.DataFrame:
        s = self.resolve_symbol(symbol)
        tf = normalize_timeframe(timeframe)
        count = max(10, min(int(count), 2000))
        tf_seconds = TIMEFRAMES[tf] * 60
        stale_note = None
        # MT5 downloads history per timeframe ON DEMAND: the first request can return old
        # cached candles while the download runs. Compare the last candle with the latest
        # tick (same server clock) and retry a few times before giving up.
        for attempt in range(self.CANDLE_RETRIES + 1):
            with self._lock:
                rates = self.mt5.copy_rates_from_pos(s, getattr(self.mt5, f"TIMEFRAME_{tf}"), 0, count)
                tick = self.mt5.symbol_info_tick(s)
            if rates is None or len(rates) == 0:
                raise MarketDataError(f"No candles for {s} {tf} ({self.mt5.last_error()}).")
            last_bar = int(rates[-1]["time"])
            if tick is None or not tick.time or last_bar + 2 * tf_seconds >= int(tick.time):
                stale_note = None
                break
            stale_note = (f"{tf} candles may be OUTDATED: the last candle is from {_fmt_time(last_bar)[:16]} "
                          f"but the latest price is from {_fmt_time(int(tick.time))[:16]} (server time). "
                          f"Open a {s} {tf} chart in MT5 to download the history.")
            if attempt < self.CANDLE_RETRIES:
                self._sleep(0.5 * (attempt + 1))
        df = pd.DataFrame(rates)
        df["time"] = pd.to_datetime(df["time"], unit="s", utc=True)
        df = df.rename(columns={"tick_volume": "volume"})
        out = df[["time", "open", "high", "low", "close", "volume"]].reset_index(drop=True)
        if stale_note:
            out.attrs["warning"] = stale_note
        return out

    # --- account (Phase 4, read-only) -------------------------------------------------------
    supports_account = True

    def account_info(self) -> dict:
        with self._lock:
            self._connect()
            a = self.mt5.account_info()
        if a is None:
            raise MarketDataError(f"MT5 returned no account info ({self.mt5.last_error()}). Is it logged in?")
        return {
            "login": a.login, "server": a.server, "currency": a.currency, "name": getattr(a, "name", ""),
            "balance": a.balance, "equity": a.equity, "margin": a.margin, "free_margin": a.margin_free,
            "margin_level": a.margin_level if a.margin else None, "leverage": a.leverage,
            "profit": a.profit, "account_type": {0: "demo", 1: "contest"}.get(a.trade_mode, "real"),
        }

    def positions(self) -> list[dict]:
        with self._lock:
            self._connect()
            rows = self.mt5.positions_get()
        if rows is None:
            raise MarketDataError(f"Could not read positions ({self.mt5.last_error()}).")
        return [{
            "ticket": p.ticket, "symbol": p.symbol, "direction": "buy" if p.type == 0 else "sell",
            "volume": p.volume, "price_open": p.price_open, "sl": p.sl or None, "tp": p.tp or None,
            "price_current": p.price_current, "profit": p.profit, "swap": p.swap,
            "opened_at": _fmt_time(p.time)[:16] + " (server)",
        } for p in rows]

    def closed_positions(self, days: int = 7) -> list[dict]:
        """Group history deals by position: entry deal(s) IN, exit deal(s) OUT."""
        now = datetime.now()
        with self._lock:
            self._connect()
            deals = self.mt5.history_deals_get(now - timedelta(days=days), now + timedelta(days=2))
        if deals is None:
            raise MarketDataError(f"Could not read trade history ({self.mt5.last_error()}).")
        by_pos: dict[int, list] = {}
        for d in deals:
            if d.type in (0, 1) and d.position_id:  # 0 buy, 1 sell (skip balance/credit deals)
                by_pos.setdefault(d.position_id, []).append(d)
        out = []
        for pid, ds in by_pos.items():
            if any(d.entry == 2 for d in ds):
                continue  # reversed in one deal (netting accounts): too ambiguous to import safely
            ins = [d for d in ds if d.entry == 0]
            outs = [d for d in ds if d.entry in (1, 3)]
            if not ins or not outs:
                continue  # still open, or opened before the window
            in_vol = sum(d.volume for d in ins)
            out_vol = sum(d.volume for d in outs)
            if out_vol + 1e-9 < in_vol:
                continue  # partly closed: import when fully closed
            entry = sum(d.price * d.volume for d in ins) / in_vol
            exit_ = sum(d.price * d.volume for d in outs) / out_vol
            profit = sum(d.profit + d.commission + d.swap + getattr(d, "fee", 0.0) for d in ds)
            sl = tp = None
            with self._lock:
                orders = self.mt5.history_orders_get(position=pid) or []
            for o in orders:  # SL/TP as set on the opening order (later edits aren't in history)
                if o.sl and sl is None:
                    sl = o.sl
                if o.tp and tp is None:
                    tp = o.tp
            out.append({
                "position_id": pid, "symbol": ins[0].symbol,
                "direction": "buy" if ins[0].type == 0 else "sell", "volume": round(in_vol, 8),
                "entry": entry, "exit": exit_, "stop_loss": sl, "take_profit": tp,
                "opened_at": _fmt_time(min(d.time for d in ins))[:16],
                "closed_at": _fmt_time(max(d.time for d in outs))[:16],
                "profit": round(profit, 2),
            })
        return sorted(out, key=lambda r: r["closed_at"])
