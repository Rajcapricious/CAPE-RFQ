from __future__ import annotations

import argparse

import numpy as np

from synthetic_common import direction_zyx, draw_straight_fiber, save_dataset


def build_dataset(seed: int = 43) -> tuple[np.ndarray, list[dict]]:
    rng = np.random.default_rng(seed)
    volume = np.zeros((120, 260, 260), dtype=np.uint16)
    rows: list[dict] = []
    label = 1
    classes = [
        ("solid_circular_0deg", "solid circular", 0, 8, (3.5, 3.5), None),
        ("large_solid_circular_0deg", "large solid circular", 0, 8, (7.0, 7.0), None),
        ("hollow_lumen_0deg", "hollow circular lumen", 0, 8, (5.5, 5.5), (2.4, 2.4)),
        ("elliptical_0deg", "elliptical", 0, 8, (7.0, 3.0), None),
        ("hollow_elliptical_0deg", "hollow elliptical lumen", 0, 8, (7.5, 3.0), (3.0, 1.1)),
        ("solid_circular_15deg", "solid circular", 15, 6, (3.5, 3.5), None),
        ("hollow_lumen_15deg", "hollow circular lumen", 15, 6, (5.5, 5.5), (2.4, 2.4)),
        ("elliptical_15deg", "elliptical", 15, 6, (7.0, 3.0), None),
    ]
    centers = [(60, y, x) for y in range(20, 245, 32) for x in range(20, 245, 32)]
    rng.shuffle(centers)
    for case, cross_section, theta, count, axes, inner in classes:
        for _ in range(count):
            center = centers.pop()
            azimuth = 0.0 if theta == 0 else float(rng.uniform(0, 360))
            direction = direction_zyx(theta, azimuth)
            draw_straight_fiber(volume, label, center, direction, 76, axes, inner)
            rows.append(
                {
                    "dataset": "B_cross_section_robustness",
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
    parser.add_argument("--seed", type=int, default=43)
    args = parser.parse_args()
    volume, rows = build_dataset(args.seed)
    save_dataset(volume, rows, args.output_dir, "B_cross_section_robustness")


if __name__ == "__main__":
    main()

