# CAPE-RFQ Algorithm

CAPE-RFQ converts a 3D fiber instance into a cross-section-corrected measure of whole-fiber deviation severity.

## Coordinate System

For fiber label `i`, let `x_ij` be the physical coordinate of voxel `j`. Coordinates are stored in ZYX order. The fiber centroid is:

```math
c_i = \frac{1}{N_i}\sum_j x_{ij}.
```

The centered coordinates are:

```math
y_{ij} = x_{ij} - c_i.
```

## Axial Projection

Given a reference axis `e_ref`, the axial coordinate is:

```math
s_{ij} = y_{ij}\cdot e_{\mathrm{ref}}.
```

The transverse residual vector is:

```math
q_{ij}=y_{ij}-s_{ij}e_{\mathrm{ref}}.
```

## Total Transverse Spread

The total transverse spread is:

```math
T_i = \mathrm{mean}_j\left(\|q_{ij}\|^2\right).
```

This quantity includes both true whole-fiber deviation and ordinary cross-sectional size.

## Slab-Wise Cross-Section Baseline

The fiber is divided into axial slabs. Within each slab, the transverse centroid is removed before computing the local spread:

```math
B_{iq} = \mathrm{mean}_{j\in q}\left(\|q_{ij}-\bar{q}_{iq}\|^2\right).
```

The cross-sectional baseline is the robust summary of valid slab values:

```math
B_i = \mathrm{median}_q(B_{iq}).
```

This is the key correction that prevents thickness, lumen, or elliptical cross-sections from being counted as fiber misalignment.

## Corrected Deviation

The corrected transverse deviation is:

```math
D_i = \max(T_i - B_i, 0).
```

## CAPE Index and CAPE Angle

The axial spread is:

```math
A_i = \mathrm{var}(s_{ij}).
```

The dimensionless CAPE index is:

```math
C_i = \frac{D_i}{A_i + \epsilon}.
```

The equivalent severity angle is:

```math
\theta_{\mathrm{CAPE},i} = \tan^{-1}\sqrt{C_i}.
```

## Rogue Classification

A fiber is classified as rogue at threshold `theta_th` when:

```math
\theta_{\mathrm{CAPE},i} > \theta_{\mathrm{th}}.
```

CAPE-RFQ reports number-, projected-length-, and volume-weighted rogue fractions.

## What Makes CAPE-RFQ Different

Centerline and orientation-tensor methods estimate a direction or path. CAPE-RFQ estimates the excess transverse deviation of the whole fiber body after subtracting the local cross-sectional baseline. This is especially useful for natural fibers where lumen and irregular cross-section can otherwise look like misalignment.

