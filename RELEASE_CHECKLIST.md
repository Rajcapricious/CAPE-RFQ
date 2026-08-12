# Release Checklist

Use this short checklist before making the GitHub repository public.

## Human approvals

- [ ] Coauthors and software contributors have agreed to public release.
- [ ] Clemson University, collaborators, sponsors, and technology-transfer requirements have been checked.
- [ ] No patent, nondisclosure, export-control, or journal-review restriction prevents public release.
- [ ] The selected MIT License has been approved for this project and is compatible with plugin dependencies.

## Repository contents

- [x] Root documentation exists: `README.md`, `LICENSE`, `CITATION.cff`, `CHANGELOG.md`, `CONTRIBUTING.md`.
- [x] Python environment files exist: `requirements.txt`, `environment.yml`, `pyproject.toml`.
- [x] Fiji/ImageJ plugin source and a compiled jar are included under `plugin/`.
- [x] Python CAPE-RFQ implementation is included under `cape_rfq/`.
- [x] Synthetic validation scripts and datasets are included under `validation/` and `examples/synthetic_validation/`.
- [x] A compact example map and expected outputs are included under `examples/`.
- [x] User-facing documentation exists under `docs/`.
- [x] Basic tests exist under `tests/`.
- [x] Generated outputs, caches, local environments, and private data folders are ignored by `.gitignore`.

## Final local checks

- [ ] Clone or copy the folder to a clean location.
- [ ] Create a fresh Python environment from `requirements.txt` or `environment.yml`.
- [ ] Run the tests with `pytest`.
- [ ] Run the bundled example and compare against `examples/expected_outputs/`.
- [ ] Build the Fiji plugin with Maven if you plan to release a newly compiled jar.
- [ ] Confirm no private micro-CT data, local paths, or temporary outputs are staged for upload.
- [ ] Replace or confirm the GitHub URL in `CITATION.cff` if the repository will not be `https://github.com/Rajcapricious/CAPE-RFQ`.
