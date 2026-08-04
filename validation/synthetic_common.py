from __future__ import annotations

from pathlib import Path

import numpy as np
import pandas as pd
import tifffile


def direction_zyx(theta_deg: float, azimuth_deg: float) -> np.ndarray:
    theta = np.deg2rad(theta_deg)
    phi = np.deg2rad(azimuth_deg)
    return np.array(
        [
            np.cos(theta),
            np.sin(theta) * np.sin(phi),
            np.sin(theta) * np.cos(phi),
        ],
        dtype=float,
    )


def transverse_basis(axis: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    axis = np.asarray(axis, dtype=float)
    axis /= np.linalg.norm(axis)
    seed = np.array([0.0, 1.0, 0.0])
    if abs(np.dot(seed, axis)) > 0.9:
        seed = np.array([0.0, 0.0, 1.0])
    u = np.cross(axis, seed)
    u /= np.linalg.norm(u)
    v = np.cross(axis, u)
    v /= np.linalg.norm(v)
    return u, v


def draw_straight_fiber(
    volume: np.ndarray,
    label: int,
    center_zyx: tuple[float, float, float],
    direction: np.ndarray,
    length: float,
    semi_axes: tuple[float, float] = (3.5, 3.5),
    inner_axes: tuple[float, float] | None = None,
) -> None:
    direction = np.asarray(direction, dtype=float)
    direction /= np.linalg.norm(direction)
    u, v = transverse_basis(direction)
    center = np.asarray(center_zyx, dtype=float)
    endpoints = np.vstack([center - 0.5 * length * direction, center + 0.5 * length * direction])
    radius = max(semi_axes) + 2
    lower = np.floor(np.minimum(endpoints[0], endpoints[1]) - radius).astype(int)
    upper = np.ceil(np.maximum(endpoints[0], endpoints[1]) + radius).astype(int) + 1
    lower = np.maximum(lower, 0)
    upper = np.minimum(upper, np.asarray(volume.shape))
    if np.any(upper <= lower):
        return
    zz, yy, xx = np.indices(tuple(upper - lower))
    coords = np.column_stack(
        [
            (zz + lower[0]).ravel(),
            (yy + lower[1]).ravel(),
            (xx + lower[2]).ravel(),
        ]
    ).astype(float)
    rel = coords - center
    s = rel @ direction
    a = rel @ u
    b = rel @ v
    outer = (np.abs(s) <= 0.5 * length) & ((a / semi_axes[0]) ** 2 + (b / semi_axes[1]) ** 2 <= 1.0)
    if inner_axes is not None:
        inner = ((a / inner_axes[0]) ** 2 + (b / inner_axes[1]) ** 2 <= 1.0)
        outer &= ~inner
    pts = coords[outer].astype(int)
    volume[pts[:, 0], pts[:, 1], pts[:, 2]] = int(label)


def draw_curved_fiber(
    volume: np.ndarray,
    label: int,
    center_zyx: tuple[float, float, float],
    length_z: int,
    radius: float,
    amplitude_x: float,
    wavelength: float,
) -> None:
    cz, cy, cx = center_zyx
    z0 = int(round(cz - length_z / 2))
    z1 = int(round(cz + length_z / 2))
    for z in range(max(0, z0), min(volume.shape[0], z1 + 1)):
        x0 = cx + amplitude_x * np.sin(2 * np.pi * (z - z0) / wavelength)
        y0 = cy
        y_min = max(0, int(np.floor(y0 - radius - 1)))
        y_max = min(volume.shape[1], int(np.ceil(y0 + radius + 2)))
        x_min = max(0, int(np.floor(x0 - radius - 1)))
        x_max = min(volume.shape[2], int(np.ceil(x0 + radius + 2)))
        yy, xx = np.indices((y_max - y_min, x_max - x_min))
        yy = yy + y_min
        xx = xx + x_min
        mask = (yy - y0) ** 2 + (xx - x0) ** 2 <= radius**2
        volume[z, yy[mask], xx[mask]] = int(label)


def draw_kinked_fiber(
    volume: np.ndarray,
    label: int,
    start_zyx: tuple[float, float, float],
    first_length: int,
    second_length: int,
    kink_angle_deg: float,
    radius: float = 3.5,
) -> None:
    z, y, x = map(float, start_zyx)
    slope = np.tan(np.deg2rad(kink_angle_deg))
    points = []
    for k in range(first_length):
        points.append((z + k, y, x))
    z_mid = z + first_length
    for k in range(second_length):
        points.append((z_mid + k, y, x + slope * k))
    for zc, yc, xc in points:
        z_int = int(round(zc))
        if not (0 <= z_int < volume.shape[0]):
            continue
        y_min = max(0, int(np.floor(yc - radius - 1)))
        y_max = min(volume.shape[1], int(np.ceil(yc + radius + 2)))
        x_min = max(0, int(np.floor(xc - radius - 1)))
        x_max = min(volume.shape[2], int(np.ceil(xc + radius + 2)))
        yy, xx = np.indices((y_max - y_min, x_max - x_min))
        yy = yy + y_min
        xx = xx + x_min
        mask = (yy - yc) ** 2 + (xx - xc) ** 2 <= radius**2
        volume[z_int, yy[mask], xx[mask]] = int(label)


def save_dataset(volume: np.ndarray, rows: list[dict], output_dir: str | Path, stem: str) -> None:
    out = Path(output_dir)
    out.mkdir(parents=True, exist_ok=True)
    tifffile.imwrite(out / f"{stem}.tif", volume.astype(np.uint16), imagej=True, metadata={"axes": "ZYX"})
    pd.DataFrame(rows).to_csv(out / f"{stem}_ground_truth.csv", index=False)

