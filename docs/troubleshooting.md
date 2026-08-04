# Troubleshooting

## Most Fibers Have Very High Angles

Check the reference direction and axis order. A common mistake is to use XYZ direction values for a ZYX image stack.

For Z-aligned TIFF stacks, use:

```text
[1, 0, 0]
```

## CAPE-RFQ Reports Too Few Reliable Fibers

Inspect the reliability audit. A low reliable count can be caused by:

- very small labels;
- broken or fragmented instance maps;
- labels touching image boundaries;
- overly strict voxel or projected-length filters;
- undersegmentation flags caused by merged fibers.

## Lumen Fibers Are Flagged as Undersegmented

Increase the transverse gap-bridging parameter cautiously. In the Fiji plugin this is the undersegmentation gap/dilation parameter. It exists so lumen and small holes are not counted as separate objects.

Do not increase it so much that truly separate neighboring fibers are merged during the audit.

## Centerline and CAPE-RFQ Results Do Not Match Exactly

They measure related but different things.

Centerline methods follow the path or tangent of a fiber. CAPE-RFQ measures corrected whole-fiber transverse deviation. For wavy or kinked fibers, the centerline method often gives a stronger high-angle tail because it is sensitive to local path changes.

## The Plugin Runs But No Output Appears

Check:

- the output folder path;
- whether Fiji has write permission;
- whether the Python environment used by Fiji has the required packages;
- the plugin log panel;
- paths containing special characters or very long names.

## The Instance Map Looks Correct but Results Are Strange

Open the instance map and verify:

- background is exactly zero;
- labels are positive integers;
- no probability map or binary mask was loaded by mistake;
- voxel size is correct;
- the stack was not transposed during export.

