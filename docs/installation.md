# Installation

The Fiji/ImageJ plugin requires CPython **3.12**. The study's earlier implementation verification used Python 3.12.10; this distribution uses CPython 3.12 bytecode and cannot be run using a different Python minor version.

## 1. Install the Python dependencies

From the extracted distribution folder, create a dedicated conda environment:

```bash
conda env create -f environment.yml
conda activate cape-rfq
python --version
```

Alternatively, use a CPython 3.12 installation with a virtual environment. On Windows:

```powershell
py -3.12 -m venv .venv
.venv\Scripts\python.exe -m pip install -r requirements.txt
.venv\Scripts\python.exe --version
```

On Linux/macOS:

```bash
python3.12 -m venv .venv
.venv/bin/python -m pip install -r requirements.txt
.venv/bin/python --version
```

For optional interactive 3D HTML visualization and the skeleton-graph implementation, install Plotly and NetworkX in the same Python environment:

```bash
python -m pip install plotly networkx
```

If these optional libraries are absent, the interactive HTML output may be skipped or the morphometry pipeline may use its fallback implementation.

## 2. Install in Fiji

Copy `plugin/dist/CAPE-RFQ-1.0.0.jar` to your Fiji installation's `plugins/` folder (remove older CAPE-RFQ JARs to prevent duplicate plugin registrations). Restart Fiji and open Plugins > CAPE-RFQ: Fiber Architecture Quantification.

In the plugin's input/settings panel, select the Python executable from the environment created above. Confirm that the interpreter is Python 3.12 and has the dependencies installed.

## 3. Check the example

Open `examples/example_instance_map.tif`, set the fields according to `examples/example_parameters.json`, choose known-reference mode and a fresh writable output directory. Compare the per-fiber and population results with `examples/expected_outputs/`. The expected values are historical reference data, not a substitute for validating the current plugin build.

## Troubleshooting

If analysis fails, check the selected Python executable, interpreter version, installed packages, plugin log and output permissions. See [troubleshooting](troubleshooting.md).
