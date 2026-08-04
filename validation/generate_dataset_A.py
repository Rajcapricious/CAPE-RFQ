from __future__ import annotations

import argparse

import numpy as np

from synthetic_common import direction_zyx, draw_straight_fiber, save_dataset


def build_dataset(seed: int = 42) -> tuple[np.ndarray, list[dict]]:
    rng = np.random.default_rng(seed)
    volume = np.zeros((140, 300, 300), dtype=np.uint16)
    rows: list[dict] = []
    label = 1
    classes = [
        ("solid_aligned_0deg", "solid circular", 0, 42, (3.5, 3.5), None),
        ("lumen_aligned_0deg", "hollow circular lumen", 0, 8, (4.5, 4.5), (1.8, 1.8)),
        ("solid_mild_5deg", "solid circular", 5, 18, (3.5, 3.5), None),
        ("solid_mild_10deg", "solid circular", 10, 14, (3.5, 3.5), None),
        ("elliptical_mild_10deg", "elliptical", 10, 7, (6.5, 3.3), None),
        ("hollow_elliptical_mild_10deg", "hollow elliptical lumen", 10, 5, (7.0, 3.5), (2.7, 1.2)),
        ("solid_rogue_20deg", "solid circular", 20, 8, (3.5, 3.5), None),
        ("solid_rogue_30deg", "solid circular", 30, 5, (3.5, 3.5), None),
        ("solid_severe_45deg", "solid circular", 45, 3, (3.5, 3.5), None),
    ]
    centers = [(70, y, x) for y in range(25, 280, 35) for x in range(25, 280, 35)]
    rng.shuffle(centers)
    for case, cross_section, theta, count, axes, inner in classes:
        for _ in range(count):
            center = centers.pop()
            azimuth = 0.0 if theta == 0 else float(rng.uniform(0, 360))
            direction = direction_zyx(theta, azimuth)
            draw_straight_fiber(volume, label, center, direction, 88, axes, inner)
            rows.append(
                {
                    "dataset": "A_majority_Z_controlled_angles",
                    "fiber_id": label,
                    "case": case,
                    "geometry_type": "straight",
                    "cross_section": cross_section,
                    "true_angle_deg_to_Z": theta,
                    "direction_Z": direction[0],
                    "direction_Y": direction[1],
                    "direction_X": direction[2],
                }
            )
            label += 1
    return volume, rows


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--output-dir", default="synthetic_output")
    parser.add_argument("--seed", type=int, default=42)
    args = parser.parse_args()
    volume, rows = build_dataset(args.seed)
    save_dataset(volume, rows, args.output_dir, "A_majority_Z_controlled_angles")


if __name__ == "__main__":
    main()

