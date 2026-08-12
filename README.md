# CAPE-RFQ

Counterfactual Axial Projection Energy - Rogue Fiber Quantification (CAPE-RFQ) is a post-segmentation method for measuring fiber-level misalignment severity from three-dimensional instance-label maps. It was developed for natural-fiber micro-CT datasets where lumen, elliptical cross-sections, fiber-thickness variation, waviness, and segmentation uncertainty can make simple orientation-only classification difficult to interpret.

CAPE-RFQ is not a raw-image segmentation method. It starts after segmentation, when every physical fiber is expected to have its own positive integer label.

## Key Features

- Computes a physically interpretable CAPE angle for each labeled fiber.
- Supports known-reference analysis, for example a prescribed global Z direction.
- Supports self-referenced analysis when the dominant reinforcement direction must be estimated from the population.
- Applies slab-wise cross-section correction so fiber radius, lumen, and ellipticity are not counted as misalignment by themselves.
- Reports fixed-threshold rogue fractions and per-fiber severity metrics.
- Includes an instance-integrity audit for suspected undersegmentation, oversegmentation, and degenerate labels.
- Provides both a Fiji/ImageJ plugin and a lightweight Python implementation for validation and reproducibility.

## Repository Layout

```text
CAPE-RFQ/
  cape_rfq/                 Python implementation of the core method
  plugin/                   Fiji/ImageJ plugin source and compiled jar
  validation/               Synthetic validation and centerline benchmark scripts
  examples/                 Compact example map, parameters, and expected outputs
  docs/                     Installation, input-format, algorithm, and parameter notes
  tests/                    Basic algorithm behavior tests
  figures/                  Workflow and plugin-interface figures
  outputs/                  Default destination for generated results (git-ignored)
  .github/workflows/        CI: builds the plugin jar and checks the Python package
```

## Input Requirements

The primary input is a 3D instance-label map:

- axis order: `ZYX`;
- background label: `0`;
- fiber labels: unique positive integers;
- voxel spacing: supplied by the user in physical units;
- instance convention: one positive label should correspond to one physical fiber.

The label map may come from any segmentation workflow, including thresholding, watershed, ilastik, machine-learning segmentation, or manual correction.

## Quick Start: Python

Create the environment:

```bash
conda env create -f environment.yml
conda activate cape-rfq
```

Run CAPE-RFQ on the bundled synthetic validation maps:

```bash
python validation/reproduce_manuscript_results.py ^
  --data-dir examples/synthetic_validation ^
  --output-dir outputs/synthetic_validation
```

Run the compact example and compare against `examples/expected_outputs/`:

```python
import tifffile
from cape_rfq import CapeConfig, analyze_label_map

label_map = tifffile.imread("examples/example_instance_map.tif")

config = CapeConfig(
    voxel_size_zyx=(1.0, 1.0, 1.0),
    reference_direction_zyx=(1.0, 0.0, 0.0),
    thresholds_deg=(5, 10, 15, 20),
)

per_fiber, summary = analyze_label_map(label_map, config)
per_fiber.to_csv("cape_rfq_per_fiber.csv", index=False)
print(summary)
```

## Quick Start: Fiji/ImageJ Plugin

The compiled plugin jar is included at:

```text
plugin/dist/CAPE-RFQ_-1.0.0.jar
```

Copy the jar into the `plugins/` folder of a Fiji installation and restart Fiji. The plugin then appears as:

```text
Plugins > CAPE-RFQ: Fiber Architecture Quantification
```

Source code and build instructions are in `plugin/`. To build from source and install in one step:

```bash
cd plugin
mvn clean package -Dfiji.app.dir="C:/Fiji"
```

![Plugin workflow](figures/plugin_overview.png)

The interface takes the same instance-label map described above, provides known-reference, self-referenced, centerline, and comparative modules, and keeps reliability-filtered results in a separate tab so they supplement rather than replace the full-population statistics.

## Outputs

Typical outputs include:

- `per_fiber_results.csv`: fiber ID, voxel count, projected length, corrected deviation, CAPE angle, rogue flags, and reliability/audit status;
- `summary.csv` or `summary.json`: population-level mean, median, P95, maximum angle, and threshold-wise rogue fractions;
- angle-distribution plots: histogram, CDF, violin or comparison plots depending on the workflow;
- `severity_map.tif`: optional voxel map where each accepted fiber is colored by its CAPE angle;
- rejection and audit fields: reasons for degenerate, too-small, too-short, undersegmentation-suspect, or oversegmentation-suspect labels.

## Validation Data

The bundled synthetic validation set is in:

```text
examples/synthetic_validation/
```

It includes:

- Dataset A: controlled straight-fiber angle recovery;
- Dataset B: cross-section, lumen, and ellipticity robustness;
- Dataset C: curved and kinked rogue-severity response.

Ground-truth CSV files and publication metadata are included beside the TIFF stacks. The compact installation-check dataset is `examples/example_instance_map.tif`, with expected outputs in `examples/expected_outputs/`.

## Software Requirements

The Python repository verification was run on Windows 11 with Python 3.12.10 and the pinned package versions in `requirements.txt`.

The plugin source is built with Maven and the SciJava parent POM. Local build checks used:

- Java: OpenJDK 21.0.8;
- Maven: Apache Maven 3.9.15;
- Fiji/ImageJ dependency stack detected locally: Fiji 2.17.1-SNAPSHOT, ImageJ 2.16.0, ImageJ1 `ij-1.54p`.

Please record the exact Fiji build used for any manuscript reproduction run, because installed Fiji update sites can change plugin behavior over time.

## Known Limitations

- CAPE-RFQ requires an instance-label map; it does not segment raw micro-CT data by itself.
- A meaningful reference direction must exist, either known or estimated from the fiber population.
- The instance-integrity audit is diagnostic. It flags suspicious labels but does not automatically split or merge them.
- Curved and kinked fibers do not have a single exact ground-truth orientation angle. CAPE-RFQ reports an equivalent whole-fiber severity angle.
- Very poor instance maps should be corrected upstream before CAPE-RFQ metrics are used for scientific conclusions.

## Citation

Please use `CITATION.cff` when citing this software. Add the final software DOI and paper DOI after they are available.

## License

The repository currently uses the MIT License. Confirm institutional, sponsor, coauthor, and third-party compatibility before making the repository public.

## Authors and Contact

Primary contact: Raj Kumar, Clemson University, `rkumar3@clemson.edu`.
