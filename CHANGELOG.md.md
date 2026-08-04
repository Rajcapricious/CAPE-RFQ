# Changelog

## 1.0.0 - 2026-08-04

Initial public release structure for CAPE-RFQ.

Included:

- Fiji/ImageJ plugin source and compiled jar.
- Python implementation of the CAPE-RFQ core calculation.
- Instance-integrity audit for suspected undersegmentation, oversegmentation, and degenerate labels.
- Synthetic validation datasets used for manuscript development.
- Basic reproducibility scripts and unit tests.
- User documentation for installation, input format, parameters, and troubleshooting.

Notes:

- The plugin and Python package are intended to report the same core CAPE-RFQ quantities, but the Fiji plugin remains the primary manuscript implementation.
- The audit is diagnostic. It does not automatically repair instance maps.

