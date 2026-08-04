# Input Format

## Required Input

CAPE-RFQ expects a 3D instance-label image.

```text
0 = background
1, 2, 3, ... = individual fiber instances
```

The expected axis convention is ZYX:

```text
label_map[z, y, x]
```

## Voxel Spacing

Always provide voxel spacing in the same axis order:

```text
voxel_size_zyx = [dz, dy, dx]
```

For isotropic synthetic validation maps:

```text
voxel_size_zyx = [1.0, 1.0, 1.0]
```

For real micro-CT data, use the calibrated physical voxel spacing from acquisition or reconstruction.

## File Type

TIFF stacks are the most common input format. The Python scripts use `tifffile`, and the Fiji plugin reads ImageJ-compatible stacks.

Recommended data type:

- `uint16` for up to 65,535 labels;
- `uint32` if more labels are needed.

## Instance-Map Quality

The method assumes one label corresponds to one physical fiber. The reliability audit helps identify possible violations, but it is not a replacement for good segmentation.

Check for:

- labels touching image boundaries;
- merged neighboring fibers;
- fragmented fiber pieces;
- one-voxel labels or speckles;
- missing fiber regions;
- inconsistent axis orientation.

## Reference Direction

For a Z-aligned stack, the known reference direction is:

```text
[1, 0, 0]
```

For a Y-aligned stack:

```text
[0, 1, 0]
```

For an X-aligned stack:

```text
[0, 0, 1]
```

