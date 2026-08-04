# Contributing

Thank you for taking an interest in CAPE-RFQ. This project is research software, so useful contributions are often practical rather than large: a clear bug report, a small reproducible dataset, a failing test, or a documentation fix can be very valuable.

## Reporting Issues

When reporting a problem, please include:

- the CAPE-RFQ version or commit hash;
- whether you used the Fiji plugin or Python package;
- the operating system;
- voxel size and axis order;
- a small instance-label map if sharing is possible;
- the relevant output CSV, log file, or screenshot.

Please avoid sharing unpublished or proprietary micro-CT data unless you are allowed to do so.

## Development Setup

```bash
conda env create -f environment.yml
conda activate cape-rfq
pip install -e .
pytest
```

The Fiji plugin is a Maven project under `plugin/`:

```bash
cd plugin
mvn package
```

## Coding Style

- Keep algorithm changes small and testable.
- Prefer explicit physical units in variable names.
- Preserve ZYX coordinate convention unless a function clearly says otherwise.
- Do not silently repair instance maps. If a routine changes labels, make that behavior explicit and write a new output file.

## Scientific Changes

If you modify the CAPE-RFQ formula, slab correction, self-reference search, or reliability audit, please include:

- a short explanation of the mathematical change;
- a synthetic validation case showing the expected behavior;
- a note about whether old results remain comparable.

