# Fiji/ImageJ Plugin

This folder contains the Fiji/ImageJ implementation of CAPE-RFQ and the companion fiber-architecture tools used during manuscript validation.

## Prebuilt Jar

The current compiled jar is included at:

```text
plugin/dist/Rogue_Fiber_Classifier-1.0.0.jar
```

To install:

1. Copy the jar into the Fiji `plugins/` folder.
2. Restart Fiji.
3. Open the CAPE-RFQ tool from the plugin menu.

## Build From Source

The plugin is a Maven project.

```bash
cd plugin
mvn package
```

The compiled jar will be written to `plugin/target/`.

## What the Plugin Runs

The Java interface launches Python analysis scripts embedded under:

```text
plugin/src/main/resources/sc/fiji/rogueFiber/
```

Important scripts:

- `cape_rfq_pipeline.py`: known-reference and self-referenced CAPE-RFQ;
- `cape_rfq_compare.py`: comparison plots and summary tables;
- `fiber_analysis_pipeline.py`: centerline/PCA orientation benchmark;
- `fiber_centerline_pipeline.py`: centerline extraction workflow;
- `fiber_morph_pipeline.py`: supplementary morphology descriptors.

## Notes for Users

The plugin expects an instance-label image. It does not perform raw micro-CT segmentation. If the reliability audit flags labels, inspect the exported diagnostic maps before interpreting the filtered statistics.

