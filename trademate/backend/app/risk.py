"""
Position size calculator.

    money at risk = balance x risk%
    loss per 1.00 lot = (stop distance / tick size) x tick value
    lots = money at risk / loss per 1.00 lot      (rounded DOWN to the broker's lot step)

Rounding down means the real risk is always equal to or a little below what you asked.
"""
from __future__ import annotations

import math

from .market.base import SymbolSpec


class RiskError(ValueError):
    pass


def position_size(spec: SymbolSpec, balance: float, risk_percent: float,
                  entry: float, stop_loss: float, max_risk_percent: float | None = None) -> dict:
    if balance <= 0:
        raise RiskError("Balance must be greater than 0.")
    if not 0 < risk_percent <= 100:
        raise RiskError("Risk % must be between 0 and 100.")
    distance = abs(entry - stop_loss)
    if distance <= 0:
        raise RiskError("Stop-loss must be different from the entry price.")
    if spec.tick_size <= 0 or spec.tick_value <= 0:
        raise RiskError(f"Broker did not provide tick size/value for {spec.symbol}.")

    warnings: list[str] = []
    if max_risk_percent is not None and risk_percent > max_risk_percent:
        warnings.append(f"Risk {risk_percent}% is above your limit of {max_risk_percent}%. "
                        f"Calculated with {max_risk_percent}% instead.")
        risk_percent = max_risk_percent

    risk_money = balance * risk_percent / 100
    ticks = distance / spec.tick_size
    loss_per_lot = ticks * spec.tick_value
    raw_lots = risk_money / loss_per_lot

    step = spec.volume_step
    lots = math.floor(raw_lots / step + 1e-9) * step
    lots = round(min(lots, spec.volume_max), 8)

    if lots < spec.volume_min:
        warnings.append(
            f"Calculated size {raw_lots:.4f} lots is below the minimum {spec.volume_min}. "
            f"Even the minimum lot would risk {spec.volume_min * loss_per_lot:.2f} "
            f"({spec.volume_min * loss_per_lot / balance * 100:.2f}% of balance). "
            "Consider skipping this trade.")
        lots = 0.0
    if raw_lots > spec.volume_max:
        warnings.append(f"Size capped at the broker maximum of {spec.volume_max} lots.")

    actual_risk = lots * loss_per_lot
    return {
        "symbol": spec.symbol,
        "direction": "buy" if stop_loss < entry else "sell",
        "entry": entry,
        "stop_loss": stop_loss,
        "lots": lots,
        "risk_money": round(risk_money, 2),
        "actual_risk_money": round(actual_risk, 2),
        "actual_risk_percent": round(actual_risk / balance * 100, 3),
        "stop_distance": round(distance, spec.digits),
        "stop_distance_ticks": round(ticks, 1),
        "loss_per_lot": round(loss_per_lot, 2),
        "balance": balance,
        "risk_percent_used": risk_percent,
        "warnings": warnings,
    }


def risk_reward(entry: float, stop_loss: float, take_profit: float) -> float | None:
    risk = abs(entry - stop_loss)
    if risk == 0:
        return None
    return round(abs(take_profit - entry) / risk, 2)
