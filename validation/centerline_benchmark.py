from __future__ import annotations

import argparse
import sys
from pathlib import Path

import numpy as np
import pandas as pd
import tifffile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from cape_rfq.reference_direction import angle_between_axes, normalize_axis


def pca_axis(coords: np.ndarray) -> np.ndarray:
    centered = coords - coords.mean(axis=0, keepdims=True)
    values, vectors = np.linalg.eigh(np.cov(centered.T))
    return normalize_axis(vectors[:, int(np.argmax(values))])


def run(label_map: np.ndarray, voxel_size_zyx=(1.0, 1.0, 1.0), ref=(1.0, 0.0, 0.0)) -> pd.DataFrame:
    rows = []
    voxel = np.asarray(voxel_size_zyx, dtype=float)
    for label in np.unique(label_map):
        if label == 0:
            continue
        coords = np.argwhere(label_map == label).astype(float) * voxel
        if len(coords) < 3:
            continue
        axis = pca_axis(coords)
        rows.append(
            {
                "fiber_id": int(label),
                "pca_axis_z": float(axis[0]),
                "pca_axis_y": float(axis[1]),
                "pca_axis_x": float(axis[2]),
                "pca_misalignment_deg": angle_between_axes(axis, ref),
                "voxel_count": int(len(coords)),
            }
        )
    return pd.DataFrame(rows)


def main() -> None:
    parser = argparse.ArgumentParser(description="Simple PCA/centerline-style benchmark for instance maps.")
    parser.add_argument("input_tif")
    parser.add_argument("--output-csv", default="centerline_benchmark.csv")
    args = parser.parse_args()
    label_map = tifffile.imread(args.input_tif)
    df = run(label_map)
    Path(args.output_csv).parent.mkdir(parents=True, exist_ok=True)
    df.to_csv(args.output_csv, index=False)


if __name__ == "__main__":
    main()
