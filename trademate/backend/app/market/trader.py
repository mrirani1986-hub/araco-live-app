"""
Order sending (Phase 5). The ONLY file in TradeMate that can place or close trades.

Nothing here decides WHETHER to trade - execution.py checks your limits and your
confirmation first, then calls these functions. Two implementations:

  MT5Trader    real orders through your MetaTrader 5 terminal (demo or live account)
  PaperTrader  simulated orders on the mock account (tests and demos)

Every order is a MARKET order with a stop-loss, magic number 260505 and the comment
"TradeMate", so you can recognise them in MT5.
"""
from __future__ import annotations

import threading
from dataclasses import dataclass

from .base import MarketDataError

MAGIC = 260505
COMMENT = "TradeMate"


@dataclass
class OrderResult:
    ok: bool
    message: str
    ticket: int | None = None      # position/order ticket at the broker
    price: float | None = None     # fill price
    volume: float | None = None
    raw: dict | None = None
    # True when MT5 gave no answer to order_send: the order MAY have reached the broker.
    # execution.confirm then checks the open positions before calling it failed.
    uncertain: bool = False


class MT5Trader:
    def __init__(self, provider):
        self.provider = provider          # the MT5Provider (shares its connection and lock)
        self.mt5 = provider.mt5
        self._lock: threading.Lock = provider._lock

    def _filling(self, info) -> int:
        """Pick a filling mode the broker allows for this symbol (IOC, else FOK, else RETURN)."""
        m = self.mt5
        mode = getattr(info, "filling_mode", 0)
        if mode & 2:
            return m.ORDER_FILLING_IOC
        if mode & 1:
            return m.ORDER_FILLING_FOK
        return m.ORDER_FILLING_RETURN

    def _send(self, request: dict) -> OrderResult:
        m = self.mt5
        check = m.order_check(request)
        if check is None or check.retcode not in (0, m.TRADE_RETCODE_DONE):
            comment = getattr(check, "comment", "") if check else str(m.last_error())
            return OrderResult(False, f"Broker check failed: {comment}", raw={"check": str(check)})
        res = m.order_send(request)
        if res is None:
            return OrderResult(False, f"No answer from MT5 ({m.last_error()})", uncertain=True)
        if res.retcode not in (m.TRADE_RETCODE_DONE, m.TRADE_RETCODE_PLACED):
            return OrderResult(False, f"Rejected by broker: {res.comment} (code {res.retcode})",
                               raw={"retcode": res.retcode, "comment": res.comment})
        return OrderResult(True, "Executed", ticket=getattr(res, "order", None) or getattr(res, "deal", None),
                           price=res.price, volume=res.volume,
                           raw={"retcode": res.retcode, "order": res.order, "deal": res.deal})

    def market_order(self, symbol: str, direction: str, volume: float, sl: float, tp: float | None) -> OrderResult:
        m = self.mt5
        s = self.provider.resolve_symbol(symbol)
        with self._lock:
            self.provider._connect()
            info = m.symbol_info(s)
            tick = m.symbol_info_tick(s)
            if info is None or tick is None or tick.bid <= 0:
                return OrderResult(False, "No live price - market closed?")
            buy = direction == "buy"
            request = {
                "action": m.TRADE_ACTION_DEAL, "symbol": s, "volume": float(volume),
                "type": m.ORDER_TYPE_BUY if buy else m.ORDER_TYPE_SELL,
                "price": tick.ask if buy else tick.bid, "sl": float(sl), "tp": float(tp or 0.0),
                "deviation": 20, "magic": MAGIC, "comment": COMMENT,
                "type_time": m.ORDER_TIME_GTC, "type_filling": self._filling(info),
            }
            return self._send(request)

    def close_position(self, ticket: int) -> OrderResult:
        m = self.mt5
        with self._lock:
            self.provider._connect()
            found = m.positions_get(ticket=ticket)
            if not found:
                return OrderResult(False, f"Position {ticket} not found (already closed?)")
            p = found[0]
            info = m.symbol_info(p.symbol)
            tick = m.symbol_info_tick(p.symbol)
            if info is None or tick is None or tick.bid <= 0:
                return OrderResult(False, f"No live price for {p.symbol} - market closed?")
            closing_buy = p.type == 1  # closing a sell = buy
            request = {
                "action": m.TRADE_ACTION_DEAL, "symbol": p.symbol, "volume": p.volume, "position": p.ticket,
                "type": m.ORDER_TYPE_BUY if closing_buy else m.ORDER_TYPE_SELL,
                "price": tick.ask if closing_buy else tick.bid, "deviation": 30, "magic": MAGIC,
                "comment": "TradeMate close", "type_time": m.ORDER_TIME_GTC, "type_filling": self._filling(info),
            }
            return self._send(request)


class PaperTrader:
    """Simulated execution on MockAccountProvider: adds/removes its open positions."""

    def __init__(self, provider):
        self.provider = provider
        self._next = 5000

    def market_order(self, symbol, direction, volume, sl, tp) -> OrderResult:
        p = self.provider.get_price(symbol)
        price = p["ask"] if direction == "buy" else p["bid"]
        self._next += 1
        self.provider.paper.append({"ticket": self._next, "symbol": p["symbol"], "direction": direction,
                                    "volume": volume, "price_open": price, "sl": sl, "tp": tp})
        return OrderResult(True, "Executed (paper)", ticket=self._next, price=price, volume=volume)

    def close_position(self, ticket) -> OrderResult:
        before = len(self.provider.paper)
        self.provider.paper[:] = [x for x in self.provider.paper if x["ticket"] != ticket]
        if len(self.provider.paper) == before:
            # built-in sample positions can be "closed" too
            self.provider.closed_samples.add(ticket)
        return OrderResult(True, "Closed (paper)", ticket=ticket)


def make_trader(provider):
    """MT5 -> MT5Trader, mock account -> PaperTrader, anything else -> None (no trading).
    One trader per provider (cached), so paper tickets stay consistent."""
    cached = getattr(provider, "_trader", None)
    if cached is not None:
        return cached
    trader = None
    if provider.name == "mt5":
        trader = MT5Trader(provider)
    elif getattr(provider, "supports_account", False) and provider.is_mock:
        trader = PaperTrader(provider)
    provider._trader = trader
    return trader


__all__ = ["MT5Trader", "PaperTrader", "OrderResult", "make_trader", "MarketDataError"]
