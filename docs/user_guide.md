# User Guide

## 1. Prepare the Instance Map

CAPE-RFQ starts after segmentation. The input should be a 3D label map in which:

- background voxels are `0`;
- each fiber has one unique positive integer label;
- the image stack is interpreted in ZYX order.

The method is not tied to one segmentation method. The label map can come from Fiji, ilastik, Python, machine-learning segmentation, manual correction, or another workflow.

## 2. Choose the Reference Direction

Use known-reference mode when the nominal fiber direction is known. For most Z-aligned micro-CT stacks, use:

```text
reference_direction_zyx = [1, 0, 0]
```

Use self-referenced mode when the dominant fiber direction should be estimated from the population. Self-reference is useful only when enough reliable fibers share a dominant direction.

## 3. Run CAPE-RFQ

The analysis computes per-fiber quantities:

- voxel count;
- volume;
- projected length;
- axial spread;
- total transverse spread;
- slab-wise cross-sectional baseline;
- corrected deviation;
- CAPE index;
- CAPE angle;
- integrity status;
- rogue classification at selected thresholds.

## 4. Inspect the Audit

The reliability audit flags suspicious labels. It does not automatically fix them.

Typical labels:

- `reliable`: label is suitable for reliable-fiber statistics;
- `undersegmented_suspect`: more than one physical fiber may share a label;
- `oversegmented_suspect`: one physical fiber may have been split into fragments;
- `degenerate`: label is too small or trivial to define a fiber geometry.

Use the audit outputs as a screening tool. Confirmed problems should be corrected in the instance map and the analysis rerun.

## 5. Interpret the CAPE Angle

For a straight fiber, the CAPE angle should approximately match the fiber's inclination relative to the reference direction.

For a curved or kinked fiber, the CAPE angle is not a local tangent angle. It is an equivalent whole-fiber deviation-severity angle.

## 6. Report Results

For publication, report at least:

- number of accepted fibers;
- number of reliable fibers;
- mean, median, P95, and maximum CAPE angle;
- threshold-wise rogue fractions;
- whether fractions are number-, length-, or volume-weighted;
- reference direction and voxel spacing;
- audit-mode setting.

