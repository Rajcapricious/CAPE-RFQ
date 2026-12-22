# CAPE-RFQ

Counterfactual Axial Projection Energy–Rogue Fiber Quantification (CAPE-RFQ) is a Fiji/ImageJ plugin for measuring individual fiber deviation from three-dimensional instance-label maps. It is intended for post-segmentation analysis and does not segment raw micro-CT images.

## Features

- Known-reference and self-reference CAPE–RFQ analysis.
- Slab-wise morphology adjustment, including cross-sectional effects from fiber thickness, lumen and ellipticity.
- Centroid-centerline characterization and cross-method comparison.
- Fiber-wise geometric descriptors, CAPE angles, rogue classifications, acceptance and rejection records, audit results, population statistics and spatial severity maps.
- Parameter presets and recorded run configurations.

![Plugin workflow](docs/figures/plugin_overview.png)

## Installation and use

1. Install Fiji/ImageJ and CPython **3.12** (the study used Python 3.12.10).
2. Follow [installation instructions](docs/installation.md) to install the Python runtime dependencies.
3. Copy `plugin/dist/CAPE-RFQ-1.0.0.jar` into Fiji's `plugins` folder and restart Fiji.
4. Open **Plugins > CAPE-RFQ: Fiber Architecture Quantification**. Select the Python 3.12 executable, instance-label map, voxel spacing, reference mode and output folder.
5. Follow the [software application guide (PDF)](docs/Software_application_guide.pdf), [user guide](docs/user_guide.md), and [parameter reference](docs/parameters.md).

The distribution contains an installable Fiji/ImageJ plugin with compiled computational routines, user documentation and representative datasets. Development source files and build instructions are not included.

## Input

Provide a three-dimensional integer instance-label map in ZYX order, with background label 0 and one unique positive integer label per physical fiber. Supply physical voxel spacing using image calibration metadata or the plugin settings.

## Examples and validation

See the [manuscript supplementary material (PDF)](docs/CAPE-RFQ-Supplementary-material.pdf).

- `examples/example_instance_map.tif`: compact example; settings are provided in `examples/example_parameters.json`.
- `examples/expected_outputs/`: representative output files and summary for the compact example. Use the provided reference summary as a reproducibility check.
- `examples/synthetic_validation/`: synthetic datasets A (controlled orientation), B (cross-sectional robustness), and C (curved and kinked fibers), with ground-truth CSV files and metadata.

See [input format](docs/input_format.md), [algorithm overview](docs/algorithm.md), [troubleshooting](docs/troubleshooting.md) and [user guide](docs/user_guide.md) for further information.

## Limitations

CAPE–RFQ requires a valid instance-label map and a meaningful reference direction. The integrity audit is diagnostic and does not automatically split or merge labels. For curved or kinked fibers, CAPE measures equivalent whole-fiber deviation severity rather than a unique local tangent angle.

## License

The compiled application is distributed for non-commercial research and educational use under [LICENSE](LICENSE). Requests for commercial use, redistribution or other permissions should be directed to the corresponding author for routing to the appropriate rights holder. Historical and third-party notices are retained in [NOTICE-HISTORICAL-LICENSES.txt](NOTICE-HISTORICAL-LICENSES.txt).

## Citation and contact

See `CITATION.cff` for citation information. Primary contact: Raj Kumar, Clemson University (rkumar3@clemson.edu).
