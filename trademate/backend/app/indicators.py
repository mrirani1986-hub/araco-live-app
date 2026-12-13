"""
Technical indicators, computed in code with pandas (never estimated by the AI).

Formulas follow the standard definitions used by MetaTrader / TradingView:
- EMA: exponential moving average, alpha = 2 / (period + 1)
- RSI: Wilder's smoothing (first value = simple average of `period` bars, then
  avg = (prev_avg * (period - 1) + new) / period) - same as TradingView
- MACD: EMA12 - EMA26, signal = EMA9 of MACD, histogram = MACD - signal
- ATR: Wilder's smoothing of the True Range (TradingView's ATR; MT5's built-in ATR
  uses a simple average, so it can differ slightly)
Small differences vs your platform can appear if it has more history loaded.
"""
from __future__ import annotations

import numpy as np
import pandas as pd


def ema(series: pd.Series, period: int) -> pd.Series:
    return series.ewm(span=period, adjust=False).mean()


def wilder(series: pd.Series, period: int) -> pd.Series:
    """Wilder's moving average (RMA), seeded with a simple average."""
    values = series.to_numpy(dtype=float)
    out = np.full(len(values), np.nan)
    valid = np.flatnonzero(~np.isnan(values))
    if len(valid) < period:
        return pd.Series(out, index=series.index)
    start = valid[0] + period - 1
    out[start] = values[valid[0]:start + 1].mean()
    for i in range(start + 1, len(values)):
        out[i] = (out[i - 1] * (period - 1) + values[i]) / period
    return pd.Series(out, index=series.index)


def rsi(close: pd.Series, period: int = 14) -> pd.Series:
    delta = close.diff()
    gain = delta.clip(lower=0)
    loss = -delta.clip(upper=0)
    avg_gain = wilder(gain, period)
    avg_loss = wilder(loss, period)
    rs = avg_gain / avg_loss
    out = 100 - 100 / (1 + rs)
    # No losses at all -> RSI 100; flat market -> 50
    out = out.where(avg_loss != 0, 100.0)
    out = out.where(~((avg_gain == 0) & (avg_loss == 0)), 50.0)
    return out.where(avg_gain.notna())


def macd(close: pd.Series, fast: int = 12, slow: int = 26, signal: int = 9) -> pd.DataFrame:
    line = ema(close, fast) - ema(close, slow)
    sig = ema(line, signal)
    return pd.DataFrame({"macd": line, "signal": sig, "hist": line - sig})


def atr(df: pd.DataFrame, period: int = 14) -> pd.Series:
    prev_close = df["close"].shift(1)
    tr = pd.concat([
        df["high"] - df["low"],
        (df["high"] - prev_close).abs(),
        (df["low"] - prev_close).abs(),
    ], axis=1).max(axis=1)
    tr.iloc[0] = df["high"].iloc[0] - df["low"].iloc[0]  # no previous close on bar 0
    return wilder(tr, period)


def swing_points(df: pd.DataFrame, window: int = 5) -> tuple[list[float], list[float]]:
    """Swing highs/lows: a bar higher (lower) than `window` bars on each side."""
    highs, lows = df["high"].to_numpy(), df["low"].to_numpy()
    sh, sl = [], []
    for i in range(window, len(df) - window):
        if highs[i] == highs[i - window:i + window + 1].max():
            sh.append(float(highs[i]))
        if lows[i] == lows[i - window:i + window + 1].min():
            sl.append(float(lows[i]))
    return sh, sl


def support_resistance(df: pd.DataFrame, atr_value: float, max_levels: int = 3,
                       window: int = 5) -> dict:
    """
    Group nearby swing points (within 0.5 x ATR) into levels. A level touched more
    often is stronger. Returns the nearest levels below (support) and above
    (resistance) the last close.
    """
    sh, sl = swing_points(df, window)
    points = sorted(sh + sl)
    tol = max(atr_value * 0.5, 1e-12)
    clusters: list[list[float]] = []
    for p in points:
        if clusters and p - clusters[-1][-1] <= tol:
            clusters[-1].append(p)
        else:
            clusters.append([p])
    levels = [{"price": float(np.mean(c)), "touches": len(c)} for c in clusters]
    last = float(df["close"].iloc[-1])
    support = sorted([lv for lv in levels if lv["price"] < last], key=lambda lv: -lv["price"])
    resist = sorted([lv for lv in levels if lv["price"] > last], key=lambda lv: lv["price"])
    return {"support": support[:max_levels], "resistance": resist[:max_levels]}


def trend_label(close: float, ema20: float, ema50: float, ema200: float | None,
                ema20_slope: float) -> str:
    """Simple, explainable trend rule based on EMA alignment."""
    if ema200 is not None:
        if close > ema20 > ema50 > ema200 and ema20_slope > 0:
            return "strong uptrend"
        if close < ema20 < ema50 < ema200 and ema20_slope < 0:
            return "strong downtrend"
    if close > ema50 and ema20 > ema50:
        return "uptrend"
    if close < ema50 and ema20 < ema50:
        return "downtrend"
    return "range / unclear"


def compute_all(df: pd.DataFrame, digits: int = 5) -> dict:
    """Everything the agent needs for one symbol/timeframe, as plain numbers."""
    if len(df) < 60:
        raise ValueError("Need at least 60 candles to compute indicators.")
    close = df["close"]
    e20, e50 = ema(close, 20), ema(close, 50)
    e200 = ema(close, 200) if len(df) >= 200 else None
    r = rsi(close)
    m = macd(close)
    a = atr(df)
    a_last = float(a.iloc[-1])
    last = float(close.iloc[-1])
    slope = float(e20.iloc[-1] - e20.iloc[-6])
    rnd = lambda x: None if x is None or pd.isna(x) else round(float(x), digits)  # noqa: E731

    rsi_v = float(r.iloc[-1])
    hist_now, hist_prev = float(m["hist"].iloc[-1]), float(m["hist"].iloc[-2])
    recent = df.tail(50)
    return {
        "last_close": rnd(last),
        "last_candle_time": str(df["time"].iloc[-1]),
        "candles_used": len(df),
        "trend": trend_label(last, float(e20.iloc[-1]), float(e50.iloc[-1]),
                             None if e200 is None else float(e200.iloc[-1]), slope),
        "ema": {"ema20": rnd(e20.iloc[-1]), "ema50": rnd(e50.iloc[-1]),
                "ema200": None if e200 is None else rnd(e200.iloc[-1])},
        "rsi14": round(rsi_v, 1),
        "rsi_state": "overbought" if rsi_v >= 70 else "oversold" if rsi_v <= 30 else "neutral",
        "macd": {"macd": rnd(m["macd"].iloc[-1]), "signal": rnd(m["signal"].iloc[-1]),
                 "hist": rnd(hist_now),
                 "momentum": ("rising" if hist_now > hist_prev else "falling")
                             + (" (above zero)" if hist_now > 0 else " (below zero)")},
        "atr14": rnd(a_last),
        "atr_percent": round(a_last / last * 100, 3),
        "range_50_bars": {"high": rnd(recent["high"].max()), "low": rnd(recent["low"].min())},
        "levels": {k: [{"price": rnd(lv["price"]), "touches": lv["touches"]} for lv in v]
                   for k, v in support_resistance(df, a_last).items()},
    }
