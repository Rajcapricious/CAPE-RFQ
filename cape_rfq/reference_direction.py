from __future__ import annotations

from typing import Iterable

import numpy as np


def normalize_axis(axis_zyx: Iterable[float]) -> np.ndarray:
    axis = np.asarray(tuple(axis_zyx), dtype=float)
    norm = float(np.linalg.norm(axis))
    if norm <= 0:
        raise ValueError("Reference direction must have nonzero norm.")
    axis = axis / norm
    if axis[0] < 0:
        axis = -axis
    return axis


def angle_between_axes(a: Iterable[float], b: Iterable[float]) -> float:
    aa = normalize_axis(a)
    bb = normalize_axis(b)
    dot = float(np.clip(abs(np.dot(aa, bb)), 0.0, 1.0))
    return float(np.degrees(np.arccos(dot)))


def sample_upper_hemisphere(n: int) -> np.ndarray:
    """Fibonacci-style approximately uniform axial directions on upper hemisphere."""

    if n < 1:
        raise ValueError("n must be positive")
    directions = []
    golden = np.pi * (3.0 - np.sqrt(5.0))
    for k in range(n):
        z = (k + 0.5) / n
        radius = np.sqrt(max(0.0, 1.0 - z * z))
        phi = k * golden
        y = radius * np.sin(phi)
        x = radius * np.cos(phi)
        directions.append([z, y, x])
    return np.asarray(directions, dtype=float)


def estimate_axial_tensor_direction(
    per_fiber_directions_zyx: np.ndarray,
    weights: np.ndarray | None = None,
) -> np.ndarray:
    """Estimate dominant axial direction from unit fiber axes."""

    dirs = np.asarray(per_fiber_directions_zyx, dtype=float)
    if dirs.ndim != 2 or dirs.shape[1] != 3:
        raise ValueError("Directions must have shape (n, 3).")
    if weights is None:
        weights = np.ones(len(dirs), dtype=float)
    tensor = np.zeros((3, 3), dtype=float)
    for d, w in zip(dirs, weights):
        d = normalize_axis(d)
        tensor += float(w) * np.outer(d, d)
    values, vectors = np.linalg.eigh(tensor)
    return normalize_axis(vectors[:, int(np.argmax(values))])


def estimate_self_reference_direction(
    label_map: np.ndarray,
    voxel_size_zyx: tuple[float, float, float] = (1.0, 1.0, 1.0),
    n_candidates: int = 300,
    min_fibers: int = 3,
) -> tuple[np.ndarray, dict[str, float | int]]:
    """Estimate CAPE-RFQ self-reference by discrete upper-hemisphere search."""

    from .core import CapeConfig, compute_fiber_metrics

    labels = np.unique(label_map)
    labels = labels[labels > 0].astype(int)
    coords_by_label = {
        int(label): np.argwhere(label_map == label).astype(float) * np.asarray(voxel_size_zyx, dtype=float)
        for label in labels
    }
    candidates = sample_upper_hemisphere(n_candidates)
    cfg = CapeConfig(voxel_size_zyx=voxel_size_zyx, min_voxels=1, min_projected_length=0.0)

    best_axis = None
    best_value = np.inf
    valid_candidates = 0
    for axis in candidates:
        capes = []
        for coords in coords_by_label.values():
            if len(coords) < 2:
                continue
            metrics = compute_fiber_metrics(coords, axis, cfg)
            theta = float(metrics.get("theta_cape_deg", np.nan))
            if np.isfinite(theta):
                capes.append(theta)
        if len(capes) < min_fibers:
            continue
        valid_candidates += 1
        objective = float(np.median(capes))
        if objective < best_value:
            best_value = objective
            best_axis = axis

    if best_axis is None:
        raise RuntimeError("Self-reference failed: insufficient valid fibers for every candidate direction.")

    return normalize_axis(best_axis), {
        "objective_median_theta_deg": best_value,
        "n_candidates": int(n_candidates),
        "n_valid_candidates": int(valid_candidates),
        "n_labels": int(len(labels)),
    }

