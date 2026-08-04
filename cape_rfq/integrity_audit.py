from __future__ import annotations

from dataclasses import dataclass
from itertools import combinations
from typing import Iterable

import numpy as np
import pandas as pd
from scipy.ndimage import binary_dilation, label as connected_components

from .reference_direction import angle_between_axes, normalize_axis


@dataclass(frozen=True)
class IntegrityAuditConfig:
    n_slabs: int = 10
    min_voxels_per_slab: int = 5
    underseg_min_slabs: int = 3
    underseg_fraction_threshold: float = 0.25
    underseg_gap_voxels: int = 3
    overseg_max_voxel_ratio: float = 0.30
    overseg_max_length_ratio: float = 0.40
    endpoint_gap_um: float = 50.0
    endpoint_angle_deg: float = 20.0
    radius_ratio: float = 0.50


def _transverse_basis(axis_zyx: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    seed = np.array([0.0, 1.0, 0.0])
    if abs(float(np.dot(seed, axis_zyx))) > 0.9:
        seed = np.array([0.0, 0.0, 1.0])
    u = np.cross(axis_zyx, seed)
    u /= np.linalg.norm(u)
    v = np.cross(axis_zyx, u)
    v /= np.linalg.norm(v)
    return u, v


def _count_transverse_clusters(t1: np.ndarray, t2: np.ndarray, gap_voxels: int, cell_um: float) -> int:
    if len(t1) == 0:
        return 0
    cell = max(float(cell_um), 1e-9)
    a = np.round(t1 / cell).astype(int)
    b = np.round(t2 / cell).astype(int)
    a -= int(a.min())
    b -= int(b.min())
    grid = np.zeros((int(a.max()) + 1, int(b.max()) + 1), dtype=bool)
    grid[a, b] = True
    if gap_voxels > 0:
        r = int(gap_voxels)
        grid = binary_dilation(grid, structure=np.ones((2 * r + 1, 2 * r + 1), dtype=bool))
    _, n_components = connected_components(grid)
    return int(n_components)


def _endpoint_data(coords: np.ndarray, axis: np.ndarray) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    s = coords @ axis
    near = coords[s <= np.percentile(s, 5)].mean(axis=0)
    far = coords[s >= np.percentile(s, 95)].mean(axis=0)
    d = far - near
    norm = float(np.linalg.norm(d))
    return near, far, d / norm if norm > 1e-12 else d


def audit_instances(
    label_map: np.ndarray,
    labels: Iterable[int] | None = None,
    voxel_size_zyx: tuple[float, float, float] = (1.0, 1.0, 1.0),
    reference_direction_zyx: Iterable[float] = (1.0, 0.0, 0.0),
    config: IntegrityAuditConfig | None = None,
) -> pd.DataFrame:
    """Audit whether each positive label behaves like one physical fiber."""

    cfg = config or IntegrityAuditConfig()
    axis = normalize_axis(reference_direction_zyx)
    u, v = _transverse_basis(axis)
    voxel = np.asarray(voxel_size_zyx, dtype=float)
    cell_um = float(np.mean(voxel))
    if labels is None:
        labels = np.unique(label_map)
        labels = labels[labels > 0].astype(int)

    rows = []
    for label in labels:
        mask = label_map == int(label)
        n_voxels = int(mask.sum())
        if n_voxels < 2:
            rows.append(
                {
                    "fiber_id": int(label),
                    "voxel_count_audit": n_voxels,
                    "projected_length_audit_um": 0.0,
                    "equivalent_radius_um": 0.0,
                    "n_valid_slabs_audit": 0,
                    "fraction_multicluster_slabs": 0.0,
                    "slab_continuity_score": 0.0,
                    "underseg_suspect": False,
                    "overseg_suspect_fragment": False,
                    "integrity_status": "degenerate",
                    "reliability_score": 0.0,
                    "excluded_from_reliable_statistics": True,
                }
            )
            continue

        coords = np.argwhere(mask).astype(float) * voxel
        centered = coords - coords.mean(axis=0, keepdims=True)
        s = centered @ axis
        t1 = centered @ u
        t2 = centered @ v
        projected_length = float(np.percentile(s, 95) - np.percentile(s, 5))
        residual = centered - np.outer(s, axis)
        radius = float(np.mean(np.sqrt(np.sum(residual * residual, axis=1))))

        n_valid = 0
        n_multi = 0
        if float(s.max() - s.min()) > 1e-12:
            edges = np.linspace(float(s.min()), float(s.max()), cfg.n_slabs + 1)
            for q in range(cfg.n_slabs):
                lo, hi = edges[q], edges[q + 1]
                in_slab = (s >= lo) & (s < hi)
                if q == cfg.n_slabs - 1:
                    in_slab |= np.isclose(s, s.max(), atol=1e-12)
                if int(np.sum(in_slab)) < cfg.min_voxels_per_slab:
                    continue
                n_valid += 1
                if _count_transverse_clusters(t1[in_slab], t2[in_slab], cfg.underseg_gap_voxels, cell_um) >= 2:
                    n_multi += 1

        frac_multi = n_multi / n_valid if n_valid else 0.0
        underseg = n_valid >= cfg.underseg_min_slabs and frac_multi >= cfg.underseg_fraction_threshold
        near, far, direction = _endpoint_data(coords, axis)
        rows.append(
            {
                "fiber_id": int(label),
                "voxel_count_audit": n_voxels,
                "projected_length_audit_um": projected_length,
                "equivalent_radius_um": radius,
                "n_valid_slabs_audit": int(n_valid),
                "fraction_multicluster_slabs": float(frac_multi),
                "slab_continuity_score": float(n_valid / cfg.n_slabs),
                "ep_near_z": float(near[0]),
                "ep_near_y": float(near[1]),
                "ep_near_x": float(near[2]),
                "ep_far_z": float(far[0]),
                "ep_far_y": float(far[1]),
                "ep_far_x": float(far[2]),
                "ep_dir_z": float(direction[0]),
                "ep_dir_y": float(direction[1]),
                "ep_dir_x": float(direction[2]),
                "underseg_suspect": bool(underseg),
                "overseg_suspect_fragment": False,
                "integrity_status": "",
            }
        )

    audit = pd.DataFrame(rows)
    med_vox = float(np.median(audit["voxel_count_audit"])) if len(audit) else 1.0
    valid_lengths = audit["projected_length_audit_um"].replace(0, np.nan).dropna()
    med_len = float(np.median(valid_lengths)) if len(valid_lengths) else 1.0

    nondeg = audit["integrity_status"] != "degenerate"
    audit.loc[nondeg, "overseg_suspect_fragment"] = (
        (audit.loc[nondeg, "voxel_count_audit"] < med_vox * cfg.overseg_max_voxel_ratio)
        | (audit.loc[nondeg, "projected_length_audit_um"] < med_len * cfg.overseg_max_length_ratio)
    ) & (~audit.loc[nondeg, "underseg_suspect"].astype(bool))

    def status(row: pd.Series) -> str:
        if row.get("integrity_status") == "degenerate":
            return "degenerate"
        if bool(row.get("underseg_suspect", False)):
            return "undersegmented_suspect"
        if bool(row.get("overseg_suspect_fragment", False)):
            return "oversegmented_suspect"
        return "reliable"

    audit["integrity_status"] = audit.apply(status, axis=1)
    audit["reliability_score"] = audit.apply(
        lambda r: _reliability_score(r, med_vox),
        axis=1,
    )
    audit["excluded_from_reliable_statistics"] = audit["integrity_status"].isin(
        ["undersegmented_suspect", "oversegmented_suspect", "degenerate"]
    )
    return audit


def _reliability_score(row: pd.Series, median_voxel_count: float) -> float:
    if row.get("integrity_status") == "degenerate":
        return 0.0
    continuity = float(row.get("slab_continuity_score", 0.0))
    compactness = 1.0 - float(row.get("fraction_multicluster_slabs", 0.0))
    size = min(1.0, float(row.get("voxel_count_audit", 0.0)) / max(median_voxel_count, 1.0))
    score = 0.4 * continuity + 0.4 * compactness + 0.2 * size
    if bool(row.get("underseg_suspect", False)):
        score *= 0.3
    elif bool(row.get("overseg_suspect_fragment", False)):
        score *= 0.5
    return float(np.clip(score, 0.0, 1.0))


def find_oversegmentation_candidates(audit_df: pd.DataFrame, config: IntegrityAuditConfig | None = None) -> pd.DataFrame:
    """Report fragment pairs that may be manual merge candidates."""

    cfg = config or IntegrityAuditConfig()
    frags = audit_df[audit_df.get("overseg_suspect_fragment", False) == True].copy()
    rows = []
    for _, a in frags.iterrows():
        for _, b in frags.iterrows():
            if int(a["fiber_id"]) >= int(b["fiber_id"]):
                continue
            a_near = np.array([a.ep_near_z, a.ep_near_y, a.ep_near_x], dtype=float)
            a_far = np.array([a.ep_far_z, a.ep_far_y, a.ep_far_x], dtype=float)
            b_near = np.array([b.ep_near_z, b.ep_near_y, b.ep_near_x], dtype=float)
            b_far = np.array([b.ep_far_z, b.ep_far_y, b.ep_far_x], dtype=float)
            gap = min(
                np.linalg.norm(a_near - b_near),
                np.linalg.norm(a_near - b_far),
                np.linalg.norm(a_far - b_near),
                np.linalg.norm(a_far - b_far),
            )
            da = np.array([a.ep_dir_z, a.ep_dir_y, a.ep_dir_x], dtype=float)
            db = np.array([b.ep_dir_z, b.ep_dir_y, b.ep_dir_x], dtype=float)
            angle = angle_between_axes(da, db)
            radius_mismatch = abs(float(a.equivalent_radius_um) - float(b.equivalent_radius_um)) / (
                max(float(a.equivalent_radius_um), float(b.equivalent_radius_um), 1e-9)
            )
            if gap <= cfg.endpoint_gap_um and angle <= cfg.endpoint_angle_deg and radius_mismatch <= cfg.radius_ratio:
                rows.append(
                    {
                        "fiber_id_a": int(a.fiber_id),
                        "fiber_id_b": int(b.fiber_id),
                        "endpoint_gap_um": float(gap),
                        "direction_mismatch_deg": float(angle),
                        "radius_mismatch": float(radius_mismatch),
                    }
                )
    return pd.DataFrame(rows)

