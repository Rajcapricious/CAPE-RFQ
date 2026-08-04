# Parameters

This page lists the main parameters used by CAPE-RFQ. Names may differ slightly between the Fiji interface and Python API, but the meaning is the same.

## Geometry

| Parameter | Typical value | Meaning |
|---|---:|---|
| `voxel_size_zyx` | dataset-specific | Physical voxel spacing in Z, Y, X order. |
| `reference_direction_zyx` | `[1, 0, 0]` | Known fiber reference axis in ZYX coordinates. |
| `n_slabs` | `10` | Number of axial slabs used for cross-section correction. |
| `min_voxels_per_slab` | `5` | Minimum voxel support for a slab to be analyzed. |
| `min_valid_slabs` | `1` | Minimum valid slabs required for a CAPE result. |

## Fiber Acceptance

| Parameter | Typical value | Meaning |
|---|---:|---|
| `min_voxels` | `200` | Reject labels below this voxel count. |
| `min_projected_length` | `5.0` | Reject labels with very small projected length. |

These filters prevent tiny labels or near-point objects from being interpreted as fibers.

## Self-Reference

| Parameter | Typical value | Meaning |
|---|---:|---|
| `n_candidates` | `300` | Number of upper-hemisphere candidate axes. |
| `min_self_ref_fibers` | `3` | Minimum number of valid fibers needed for self-reference. |
| `convergence_tol_deg` | `0.5` | Stopping tolerance for refinement in the Fiji plugin. |

## Integrity Audit

| Parameter | Typical value | Meaning |
|---|---:|---|
| `underseg_min_slabs` | `3` | Minimum valid slabs needed to evaluate repeated multi-cluster behavior. |
| `underseg_fraction_threshold` | `0.25` | Fraction of valid slabs that must show multiple clusters. |
| `underseg_gap_voxels` | `3` | Transverse dilation radius used to bridge small gaps/lumen before cluster counting. |
| `overseg_max_voxel_ratio` | `0.30` | Fragment-candidate threshold relative to median voxel count. |
| `overseg_max_length_ratio` | `0.40` | Fragment-candidate threshold relative to median projected length. |

## Rogue Thresholds

Common thresholds are:

```text
5, 10, 15, 20 degrees
```

The threshold choice should be reported in the manuscript or dataset notes.

