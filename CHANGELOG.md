# Changelog

All notable changes to this project are documented here.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and the project uses [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [1.0.0] â€” 2026-08-08

First public release.

### Added

- **CAPE-RFQ measurement** in two modes. *Known-Ref* takes the nominal fiber
  direction from the user; *Self-Ref* recovers it from the fiber population by
  a hemisphere search with iterative local refinement.
- **Slab-based cross-section correction.** The transverse spread contributed by
  a fiber's own thickness is measured independently and subtracted, so a thick
  but perfectly aligned fiber is not reported as misaligned.
- **Instance-integrity audit.** Detects undersegmented labels from repeated
  multi-cluster axial slabs, and oversegmented fragments from population-relative
  size thresholds. A dilation step keeps hollow-fiber cross-sections counted as
  one cluster. Results are diagnostic â€” no automated repair is performed.
- **Reliability filtering.** Statistics are reported for the full accepted
  population and for the audit-retained subset, in separate tabs and separate
  output folders, so filtered results supplement rather than replace the
  complete set.
- **Centerline module** for trajectory-based analysis: orientation
  distributions, straightness, waviness, coherence, rose plots, and orientation
  tensors, with an Easy Mode that fixes advanced settings at validated defaults.
- **Comparative Analysis module** that brings known-reference, self-referenced,
  and centerline results into one environment without manual file exchange.
- **Reproducibility controls** â€” parameter presets, reloading a previous run,
  and an export of settings formatted for a methods section. Every run records
  its full configuration and library versions to `CAPE_parameters.json`.
- **Output maps** re-openable in Fiji: accepted and rejected labels, rogue
  classification, per-voxel severity, and integrity status.

[1.0.0]: https://github.com/Rajcapricious/CAPE-RFQ/releases/tag/v1.0.0
