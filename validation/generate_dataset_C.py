from __future__ import annotations

import argparse

import numpy as np

from synthetic_common import draw_curved_fiber, draw_kinked_fiber, draw_straight_fiber, save_dataset


def build_dataset(seed: int = 44) -> tuple[np.ndarray, list[dict]]:
    rng = np.random.default_rng(seed)
    volume = np.zeros((150, 280, 280), dtype=np.uint16)
    rows: list[dict] = []
    label = 1

    centers = [(75, y, x) for y in range(35, 250, 42) for x in range(35, 250, 42)]
    rng.shuffle(centers)
    for _ in range(24):
        center = centers.pop()
        draw_straight_fiber(volume, label, center, np.array([1.0, 0.0, 0.0]), 88, (3.5, 3.5))
        rows.append(
            {
                "dataset": "C_curved_kinked_rogue_severity",
                "fiber_id": label,
                "case": "straight_aligned_reference",
                "geometry_type": "straight",
                "cross_section": "solid circular",
                "true_angle_deg_to_Z": 0,
                "curvature_amplitude_vox": 0,
            }
        )
        label += 1

    for case, amplitude in [
        ("mild_curved_Z_axis", 6),
        ("moderate_curved_Z_axis", 13),
        ("strong_curved_Z_axis", 22),
    ]:
        for _ in range(4):
            center = centers.pop()
            draw_curved_fiber(volume, label, center, 99, 3.5, amplitude, 118)
            rows.append(
                {
                    "dataset": "C_curved_kinked_rogue_severity",
                    "fiber_id": label,
                    "case": case,
                    "geometry_type": "curved",
                    "cross_section": "solid circular",
                    "true_angle_deg_to_Z": "curved_global_axis_Z",
                    "curvature_amplitude_vox": amplitude,
                }
            )
            label += 1

    for case, angle, count in [("kink_20deg", 20, 3), ("kink_35deg", 35, 3), ("kink_50deg", 50, 2)]:
        for _ in range(count):
            _, y, x = centers.pop()
            draw_kinked_fiber(volume, label, (28, y, x), 40, 40, angle, radius=3.5)
            rows.append(
                {
                    "dataset": "C_curved_kinked_rogue_severity",
                    "fiber_id": label,
                    "case": case,
                    "geometry_type": "kinked",
                    "cross_section": "solid circular",
                    "true_angle_deg_to_Z": f"piecewise_0_to_{angle}",
                    "curvature_amplitude_vox": "",
                }
            )
            label += 1
    return volume, rows


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--output-dir", default="synthetic_output")
    parser.add_argument("--seed", type=int, default=44)
    args = parser.parse_args()
    volume, rows = build_dataset(args.seed)
    save_dataset(volume, rows, args.output_dir, "C_curved_kinked_rogue_severity")


if __name__ == "__main__":
    main()

