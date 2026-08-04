# CAPE-RFQ Plugin Development Guide

This guide is for rebuilding and lightly modifying the Fiji/ImageJ plugin. It intentionally avoids personal machine paths so that a new user can adapt it to their own installation.

## Folder Contents

```text
plugin/
  src/       Java source and plugin resources
  pom.xml    Maven build file
  dist/      prebuilt release jar
```

## Requirements

- Fiji/ImageJ installation
- Java Development Kit
- Apache Maven
- Python environment with the packages listed in the root `requirements.txt` if the plugin is configured to call the Python analysis backend

The repository-preparation build environment used OpenJDK 21.0.8 and Apache Maven 3.9.15. The Maven compiler target in `pom.xml` is Java 8 for Fiji compatibility.

## Build

From the repository root:

```bash
cd plugin
mvn clean package
```

The built jar will be created in:

```text
plugin/target/Rogue_Fiber_Classifier-1.0.0.jar
```

## Install in Fiji

Copy either the prebuilt jar or the jar produced by Maven into the `plugins/` directory of your Fiji installation:

```text
path/to/Fiji.app/plugins/
```

Restart Fiji after copying the jar.

## Optional Maven Copy-To-Fiji Profile

The `pom.xml` includes a profile that can copy the jar directly into Fiji if you provide your own Fiji directory:

```bash
mvn clean package -Dfiji.app.dir="path/to/Fiji.app"
```

Use your local Fiji folder. Do not commit personal absolute paths into the repository.

## Plugin Notes

- The plugin expects 3D instance-label maps where background is 0 and each positive label is one candidate fiber.
- The Python executable can be configured as either a full path or simply `python` when it is available on `PATH`.
- Generated analysis outputs should be written to an output folder outside the source tree or to the ignored root `outputs/` folder.
- Private micro-CT stacks should not be committed to Git. Keep large or restricted data in an institutional data repository or Zenodo-style archive.

## Before a Release

1. Rebuild the jar from a clean checkout.
2. Launch Fiji and confirm the plugin appears in the expected menu.
3. Run `examples/example_instance_map.tif` using `examples/example_parameters.json`.
4. Compare the result with `examples/expected_outputs/`.
5. Update the root `CHANGELOG.md` if behavior changed.
