from __future__ import annotations

from typing import Iterable

import numpy as np
import pandas as pd


def classify_rogue_fibers(
    df: pd.DataFrame,
    angle_col: str = "theta_cape_deg",
    thresholds_deg: Iterable[float] = (5, 10, 15, 20),
) -> pd.DataFrame:
    out = df.copy()
    for threshold in thresholds_deg:
        name = f"rogue_gt_{float(threshold):g}deg"
        out[name] = out[angle_col].astype(float) > float(threshold)
    return out


def rogue_fractions(
    df: pd.DataFrame,
    thresholds_deg: Iterable[float] = (5, 10, 15, 20),
    angle_col: str = "theta_cape_deg",
    length_col: str = "projected_length_um",
    volume_col: str = "volume_um3",
) -> dict[str, float | int]:
    values = df[angle_col].to_numpy(dtype=float)
    finite = np.isfinite(values)
    values = values[finite]
    sub = df.loc[finite]
    result: dict[str, float | int] = {"n_for_rogue_fraction": int(len(values))}
    for threshold in thresholds_deg:
        thr = float(threshold)
        rogue = values > thr
        key = f"{thr:g}deg"
        result[f"number_fraction_gt_{key}"] = float(np.mean(rogue)) if len(values) else float("nan")
        result[f"n_rogue_gt_{key}"] = int(np.sum(rogue))
        if length_col in sub:
            w = sub[length_col].to_numpy(dtype=float)
            result[f"length_fraction_gt_{key}"] = _weighted_fraction(rogue, w)
        if volume_col in sub:
            w = sub[volume_col].to_numpy(dtype=float)
            result[f"volume_fraction_gt_{key}"] = _weighted_fraction(rogue, w)
    return result


def _weighted_fraction(mask: np.ndarray, weights: np.ndarray) -> float:
    valid = np.isfinite(weights) & (weights > 0)
    if not np.any(valid):
        return float("nan")
    return float(np.sum(weights[valid] * mask[valid]) / np.sum(weights[valid]))

