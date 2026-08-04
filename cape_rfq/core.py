from __future__ import annotations

from dataclasses import dataclass
from typing import Iterable

import numpy as np
import pandas as pd

from .classification import classify_rogue_fibers, rogue_fractions
from .integrity_audit import IntegrityAuditConfig, audit_instances
from .reference_direction import normalize_axis


@dataclass(frozen=True)
class CapeConfig:
    """Configuration for CAPE-RFQ analysis.

    Axis order is ZYX because ImageJ/Fiji TIFF stacks are commonly stored as
    Z-slices, Y-rows, X-columns.
    """

    voxel_size_zyx: tuple[float, float, float] = (1.0, 1.0, 1.0)
    reference_direction_zyx: tuple[float, float, float] = (1.0, 0.0, 0.0)
    n_slabs: int = 10
    min_voxels: int = 200
    min_projected_length: float = 5.0
    min_voxels_per_slab: int = 5
    min_valid_slabs: int = 1
    thresholds_deg: tuple[float, ...] = (5.0, 10.0, 15.0, 20.0)
    epsilon: float = 1e-9
    audit_mode: str = "filter"  # "filter" or "audit"


def _positive_labels(label_map: np.ndarray) -> np.ndarray:
    labels = np.unique(label_map)
    return labels[labels > 0].astype(int)


def _physical_coordinates(mask: np.ndarray, voxel_size_zyx: Iterable[float]) -> np.ndarray:
    voxel = np.asarray(tuple(voxel_size_zyx), dtype=float)
    return np.argwhere(mask).astype(float) * voxel


def _transverse_basis(axis_zyx: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    axis = normalize_axis(axis_zyx)
    seed = np.array([0.0, 1.0, 0.0])
    if abs(float(np.dot(seed, axis))) > 0.9:
        seed = np.array([0.0, 0.0, 1.0])
    u = np.cross(axis, seed)
    u /= np.linalg.norm(u)
    v = np.cross(axis, u)
    v /= np.linalg.norm(v)
    return u, v


def compute_cross_section_baseline(
    residuals: np.ndarray,
    axial_positions: np.ndarray,
    n_slabs: int = 10,
    min_voxels_per_slab: int = 5,
    robust_method: str = "median",
) -> tuple[float, int]:
    """Estimate slab-wise cross-sectional baseline B_i.

    The baseline is computed after subtracting the centroid of each slab in the
    transverse plane, so the local cross-sectional radius/shape is not counted
    as whole-fiber misalignment.
    """

    if residuals.size == 0:
        return float("nan"), 0
    s_min = float(np.min(axial_positions))
    s_max = float(np.max(axial_positions))
    if s_max - s_min <= 1e-12:
        return float("nan"), 0

    values: list[float] = []
    edges = np.linspace(s_min, s_max, n_slabs + 1)
    for q in range(n_slabs):
        lo, hi = edges[q], edges[q + 1]
        in_slab = (axial_positions >= lo) & (axial_positions < hi)
        if q == n_slabs - 1:
            in_slab |= np.isclose(axial_positions, s_max, atol=1e-12)
        if int(np.sum(in_slab)) < min_voxels_per_slab:
            continue
        q_res = residuals[in_slab]
        q_centered = q_res - q_res.mean(axis=0, keepdims=True)
        values.append(float(np.mean(np.sum(q_centered * q_centered, axis=1))))

    if not values:
        return float("nan"), 0
    if robust_method == "mean":
        return float(np.mean(values)), len(values)
    return float(np.median(values)), len(values)


def compute_fiber_metrics(
    coords_zyx: np.ndarray,
    reference_direction_zyx: Iterable[float],
    config: CapeConfig | None = None,
) -> dict[str, float | int]:
    """Compute CAPE-RFQ descriptors for one fiber voxel cloud."""

    cfg = config or CapeConfig()
    e_ref = normalize_axis(reference_direction_zyx)
    coords = np.asarray(coords_zyx, dtype=float)
    n_voxels = int(len(coords))

    if n_voxels == 0:
        return {
            "voxel_count": 0,
            "status": "rejected",
            "rejection_reason": "empty_label",
        }

    centroid = coords.mean(axis=0)
    y = coords - centroid
    s = y @ e_ref
    residuals = y - np.outer(s, e_ref)

    total_transverse_spread = float(np.mean(np.sum(residuals * residuals, axis=1)))
    axial_spread = float(np.var(s))
    projected_length = float(np.percentile(s, 95) - np.percentile(s, 5))
    volume = float(n_voxels * np.prod(np.asarray(cfg.voxel_size_zyx, dtype=float)))

    baseline, n_valid_slabs = compute_cross_section_baseline(
        residuals,
        s,
        n_slabs=cfg.n_slabs,
        min_voxels_per_slab=cfg.min_voxels_per_slab,
    )
    corrected_deviation = float(max(total_transverse_spread - baseline, 0.0)) if np.isfinite(baseline) else float("nan")
    cape_index = corrected_deviation / (axial_spread + cfg.epsilon) if np.isfinite(corrected_deviation) else float("nan")
    theta_cape = float(np.degrees(np.arctan(np.sqrt(max(cape_index, 0.0))))) if np.isfinite(cape_index) else float("nan")

    status = "accepted"
    reason = ""
    if n_voxels < cfg.min_voxels:
        status = "rejected"
        reason = f"voxel_count={n_voxels}<{cfg.min_voxels}"
    elif projected_length < cfg.min_projected_length:
        status = "rejected"
        reason = f"projected_length={projected_length:.4g}<{cfg.min_projected_length}"
    elif n_valid_slabs < cfg.min_valid_slabs:
        status = "rejected"
        reason = f"valid_slabs={n_valid_slabs}<{cfg.min_valid_slabs}"

    return {
        "voxel_count": n_voxels,
        "volume_um3": volume,
        "projected_length_um": projected_length,
        "centroid_z": float(centroid[0]),
        "centroid_y": float(centroid[1]),
        "centroid_x": float(centroid[2]),
        "axial_spread": axial_spread,
        "total_transverse_spread": total_transverse_spread,
        "cross_section_baseline": baseline,
        "corrected_deviation": corrected_deviation,
        "cape_index": cape_index,
        "theta_cape_deg": theta_cape,
        "n_valid_slabs": int(n_valid_slabs),
        "status": status,
        "rejection_reason": reason,
    }


def analyze_label_map(
    label_map: np.ndarray,
    config: CapeConfig | None = None,
    reference_direction_zyx: Iterable[float] | None = None,
    run_audit: bool = True,
) -> tuple[pd.DataFrame, dict[str, float | int | str]]:
    """Run CAPE-RFQ on a 3D instance-label map.

    Returns a per-fiber table and a compact summary dictionary.
    """

    cfg = config or CapeConfig()
    e_ref = normalize_axis(cfg.reference_direction_zyx if reference_direction_zyx is None else reference_direction_zyx)
    labels = _positive_labels(label_map)

    rows = []
    for label in labels:
        coords = _physical_coordinates(label_map == label, cfg.voxel_size_zyx)
        metrics = compute_fiber_metrics(coords, e_ref, cfg)
        rows.append({"fiber_id": int(label), **metrics})

    df = pd.DataFrame(rows)

    if run_audit and len(labels):
        audit_df = audit_instances(
            label_map,
            labels=labels,
            voxel_size_zyx=cfg.voxel_size_zyx,
            reference_direction_zyx=e_ref,
            config=IntegrityAuditConfig(
                n_slabs=cfg.n_slabs,
                min_voxels_per_slab=cfg.min_voxels_per_slab,
            ),
        )
        df = df.merge(audit_df, on="fiber_id", how="left")
    else:
        df["integrity_status"] = "not_audited"
        df["excluded_from_reliable_statistics"] = False

    accepted = df[df["status"] == "accepted"].copy()
    if cfg.audit_mode == "filter" and "excluded_from_reliable_statistics" in accepted:
        reliable = accepted[~accepted["excluded_from_reliable_statistics"].fillna(False)].copy()
    else:
        reliable = accepted

    df = classify_rogue_fibers(df, angle_col="theta_cape_deg", thresholds_deg=cfg.thresholds_deg)
    summary = {
        "n_labels": int(len(labels)),
        "n_accepted": int(len(accepted)),
        "n_reliable": int(len(reliable)),
        "reference_z": float(e_ref[0]),
        "reference_y": float(e_ref[1]),
        "reference_x": float(e_ref[2]),
    }
    if len(accepted):
        theta = accepted["theta_cape_deg"].to_numpy(float)
        summary.update(
            mean_theta=float(np.nanmean(theta)),
            median_theta=float(np.nanmedian(theta)),
            p95_theta=float(np.nanpercentile(theta, 95)),
            max_theta=float(np.nanmax(theta)),
        )
        summary.update(rogue_fractions(accepted, cfg.thresholds_deg, angle_col="theta_cape_deg"))
    return df, summary
