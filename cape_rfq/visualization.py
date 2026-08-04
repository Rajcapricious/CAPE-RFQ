from __future__ import annotations

from pathlib import Path
from typing import Iterable

import matplotlib.pyplot as plt
import numpy as np
import pandas as pd


def save_angle_histogram(df: pd.DataFrame, output: str | Path, angle_col: str = "theta_cape_deg") -> Path:
    output = Path(output)
    values = df[angle_col].to_numpy(dtype=float)
    values = values[np.isfinite(values)]
    fig, ax = plt.subplots(figsize=(5.2, 3.6))
    ax.hist(values, bins=40, color="#2f78c4", edgecolor="white", linewidth=0.5)
    ax.set_xlabel("CAPE angle (deg)")
    ax.set_ylabel("Fiber count")
    ax.set_title("CAPE-RFQ angle distribution")
    fig.tight_layout()
    fig.savefig(output, dpi=300)
    plt.close(fig)
    return output


def save_angle_cdf(df: pd.DataFrame, output: str | Path, angle_col: str = "theta_cape_deg") -> Path:
    output = Path(output)
    values = np.sort(df[angle_col].to_numpy(dtype=float))
    values = values[np.isfinite(values)]
    y = 100.0 * np.arange(1, len(values) + 1) / max(len(values), 1)
    fig, ax = plt.subplots(figsize=(5.2, 3.6))
    ax.plot(values, y, color="#2f78c4", linewidth=2)
    ax.set_xlabel("CAPE angle (deg)")
    ax.set_ylabel("Cumulative fibers (%)")
    ax.set_ylim(0, 100)
    ax.set_title("CAPE-RFQ cumulative distribution")
    fig.tight_layout()
    fig.savefig(output, dpi=300)
    plt.close(fig)
    return output


def save_rogue_fraction_bars(
    df: pd.DataFrame,
    output: str | Path,
    thresholds_deg: Iterable[float] = (5, 10, 15, 20),
    angle_col: str = "theta_cape_deg",
) -> Path:
    output = Path(output)
    values = df[angle_col].to_numpy(dtype=float)
    values = values[np.isfinite(values)]
    labels = [f">{float(t):g} deg" for t in thresholds_deg]
    fractions = [100.0 * float(np.mean(values > float(t))) if len(values) else np.nan for t in thresholds_deg]
    fig, ax = plt.subplots(figsize=(5.2, 3.6))
    ax.bar(labels, fractions, color="#f47c24", edgecolor="white", linewidth=0.5)
    ax.set_ylabel("Fibers classified rogue (%)")
    ax.set_title("Threshold-wise rogue fraction")
    ax.set_ylim(0, max(100, np.nanmax(fractions) * 1.15 if len(fractions) else 100))
    fig.tight_layout()
    fig.savefig(output, dpi=300)
    plt.close(fig)
    return output

