# CAPE-RFQ Publication Synthetic Validation Dataset

This package contains synthetic 3D instance label maps designed for publication-quality validation of:

1. Known-Reference CAPE-RFQ
2. Self-Referenced CAPE-RFQ
3. Centroid-centerline orientation extraction
4. Comparative analysis

## Coordinate convention

- Stack axis order: ZYX
- Background label: 0
- Fiber instance labels: positive integers
- Voxel spacing: dx = dy = dz = 1.0 µm
- Known reference direction for Known-Ref CAPE: Z-axis

## Included datasets

### Dataset A: `A_majority_Z_controlled_angles.tif`

Primary all-method comparison dataset. It contains a clear majority population aligned near Z and smaller known rogue groups.

Expected straight-fiber angle counts:
true_angle_deg_to_Z
0.0     50
5.0     18
10.0    26
20.0     8
30.0     5
45.0     3

Use this dataset to show that Known-Ref CAPE, Self-Ref CAPE, and Centerline give compatible angle distributions when the dominant reinforcement axis exists.

### Dataset B: `B_cross_section_robustness.tif`

Cross-section robustness dataset. It contains solid, thick, hollow/lumen, elliptical, and hollow-elliptical fibers at 0° and 15°.

Expected straight-fiber angle counts:
true_angle_deg_to_Z
0.0     40
15.0    18

Use this dataset to show that CAPE's arbitrary cross-section correction prevents false rogue classification caused by fiber thickness, lumen, or non-circular geometry.

### Dataset C: `C_curved_kinked_rogue_severity.tif`

Curved/kinked rogue-severity dataset. It contains aligned reference fibers plus mild, moderate, and strongly curved fibers and kinked fibers.

Use this dataset to show that CAPE increases with geometric deviation severity. Curved/kinked fibers do not have a single exact ground-truth angle, so they should be interpreted as severity cases, not exact angle-recovery cases.

## Ground-truth files

- `A_ground_truth.csv`
- `B_ground_truth.csv`
- `C_ground_truth.csv`
- `ALL_ground_truth_master.csv`

## Expected plots

The folder `expected_plots/` contains expected histogram figures generated from the ground-truth definitions.

## Recommended validation claims for the paper

1. Dataset A validates angle-distribution recovery and all-method comparability.
2. Dataset B validates arbitrary cross-section/lumen robustness.
3. Dataset C validates rogue-severity response for curved and kinked fibers.
