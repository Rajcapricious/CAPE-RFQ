# Expected outputs for the compact example

These files were generated from `examples/example_instance_map.tif` using `examples/example_parameters.json`.
They are intended as a quick installation check, not as the full manuscript validation archive.

Expected run summary:

- Input dimensions, ZYX voxels: `(120, 260, 260)`
- Voxel spacing, ZYX: `(1.0, 1.0, 1.0)`
- Reference direction, ZYX: `(1.0, 0.0, 0.0)`
- Positive labels in map: `58`
- Accepted labels: `58`
- Rejected labels: `0`
- Reliable labels after audit: `58`
- Mean CAPE angle: `4.6273` deg
- Median CAPE angle: `0.153297` deg
- P95 CAPE angle: `14.858` deg
- Rogue fraction above 15 deg: `0` percent

Files:

- `per_fiber_results.csv`: one row per label, including acceptance and audit flags.
- `summary.csv` and `summary.json`: population-level summary statistics.
- `cape_histogram.png`: CAPE angle histogram for accepted labels.
- `cape_cdf.png`: cumulative CAPE angle distribution.
- `rogue_fractions.png`: threshold-wise rogue fraction.
- `severity_map.tif`: floating-point label map where each accepted fiber voxel stores its CAPE angle in degrees.
