# Installation

CAPE-RFQ can be used either through Fiji/ImageJ or through Python. The Fiji plugin is the easiest path for interactive work. The Python package is useful for testing, batch analysis, and reproducing validation cases.

## Python Environment

Create the conda environment:

```bash
conda env create -f environment.yml
conda activate cape-rfq
```

For a pip-only setup:

```bash
python -m venv .venv
.venv\Scripts\activate
pip install -r requirements.txt
```

From the repository root, test the installation:

```bash
pytest
```

## Fiji Plugin

Use the prebuilt jar:

```text
plugin/dist/Rogue_Fiber_Classifier-1.0.0.jar
```

Copy it into your Fiji plugins folder and restart Fiji:

```text
Fiji.app/plugins/
```

On Windows, this is the `plugins` folder inside whichever Fiji directory you installed locally.

## Build the Plugin

The plugin is built with Maven:

```bash
cd plugin
mvn package
```

The compiled jar will be created in:

```text
plugin/target/
```

## Common Installation Problems

If Fiji opens but the plugin fails during analysis, check that Fiji can find a Python interpreter with the required packages: `numpy`, `pandas`, `scipy`, `tifffile`, `matplotlib`, and `scikit-image`.

If the Python package cannot import `cape_rfq`, run commands from the repository root or install the package in editable mode after adding a packaging file.

## Version Notes

The repository-preparation smoke tests were run on Windows 11 with Python 3.12.10 and the package versions pinned in `requirements.txt`. Local plugin build checks used OpenJDK 21.0.8 and Apache Maven 3.9.15. Record the exact Fiji/ImageJ version used for any manuscript reproduction run, because Fiji update sites can change over time.
