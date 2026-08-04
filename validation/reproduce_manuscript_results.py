from __future__ import annotations

import argparse
import sys
from pathlib import Path

import pandas as pd
import tifffile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from cape_rfq import CapeConfig, analyze_label_map
from cape_rfq.outputs import save_results
from cape_rfq.visualization import save_angle_cdf, save_angle_histogram, save_rogue_fraction_bars


DATASETS = [
    "A_majority_Z_controlled_angles",
    "B_cross_section_robustness",
    "C_curved_kinked_rogue_severity",
]


def main() -> None:
    parser = argparse.ArgumentParser(description="Run CAPE-RFQ on bundled synthetic validation maps.")
    parser.add_argument("--data-dir", default="../examples/synthetic_validation")
    parser.add_argument("--output-dir", default="manuscript_reproduction")
    args = parser.parse_args()

    data_dir = Path(args.data_dir).resolve()
    out_dir = Path(args.output_dir).resolve()
    cfg = CapeConfig(voxel_size_zyx=(1.0, 1.0, 1.0), reference_direction_zyx=(1.0, 0.0, 0.0))
    summary_rows = []

    for stem in DATASETS:
        label_map = tifffile.imread(data_dir / f"{stem}.tif")
        per_fiber, summary = analyze_label_map(label_map, cfg)
        ds_out = out_dir / stem
        save_results(per_fiber, summary, ds_out, stem="cape_rfq")
        save_angle_histogram(per_fiber[per_fiber["status"] == "accepted"], ds_out / "cape_histogram.png")
        save_angle_cdf(per_fiber[per_fiber["status"] == "accepted"], ds_out / "cape_cdf.png")
        save_rogue_fraction_bars(per_fiber[per_fiber["status"] == "accepted"], ds_out / "cape_rogue_fractions.png")
        summary_rows.append({"dataset": stem, **summary})

    out_dir.mkdir(parents=True, exist_ok=True)
    pd.DataFrame(summary_rows).to_csv(out_dir / "summary_all_datasets.csv", index=False)


if __name__ == "__main__":
    main()
