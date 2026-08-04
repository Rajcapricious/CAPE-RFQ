#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""
Fiber 3D Morphometry & Diameter Analysis Pipeline
==================================================
Computes comprehensive per-fiber descriptors from a 3D instance label map:
  diameter statistics, length, volume, surface area, aspect ratio,
  shape descriptors, PCA/ellipsoid, bounding box, quality flags,
  AND full orientation analysis (angles, tensor, dispersion, entropy).

Patched parameters at the top are overwritten by FiberMorphRunner before execution.
"""

# ── Patched parameters (overwritten by Java runner) ──────────────────────────
INPUT_LABEL_MAP       = r""
OUTPUT_DIR            = r""
VOXEL_X               = 1.895
VOXEL_Y               = 1.895
VOXEL_Z               = 1.895
MIN_FIBER_VOLUME      = 0.0
MIN_FIBER_LENGTH      = 0.0
COMPUTE_SURFACE_AREA  = True
COMPUTE_CROSS_SECTION = False
SAVE_CENTERLINE_POINTS= True
SAVE_DIAMETER_MAP     = False

# ── Imports ───────────────────────────────────────────────────────────────────
import os
import sys
import traceback
import warnings
import itertools

import numpy as np
import pandas as pd

warnings.filterwarnings("ignore")


def log(msg):
    print(msg, flush=True)


log("[FM] ============================================================")
log("[FM]  Fiber 3D Morphometry & Diameter Analysis Pipeline")
log("[FM] ============================================================")
log(f"[FM] Input:  {INPUT_LABEL_MAP}")
log(f"[FM] Output: {OUTPUT_DIR}")
log(f"[FM] Voxel size (X,Y,Z): {VOXEL_X}, {VOXEL_Y}, {VOXEL_Z} µm")

# ── Dependency check ──────────────────────────────────────────────────────────
def check_import(pkg, pip_name=None):
    try:
        return __import__(pkg)
    except ImportError:
        name = pip_name or pkg
        log(f"[FM] ERROR: '{pkg}' not installed.  Run:  pip install {name}")
        sys.exit(1)

tifffile = check_import("tifffile")
scipy    = check_import("scipy")
skimage  = check_import("skimage", "scikit-image")

from scipy.ndimage import distance_transform_edt
from skimage.morphology import skeletonize as _skeletonize
try:
    from skimage.measure import marching_cubes, mesh_surface_area
    MC_OK = True
except ImportError:
    MC_OK = False
    log("[FM] WARNING: marching_cubes unavailable; using voxel-boundary surface area.")

try:
    import networkx as nx
    NX_OK = True
except ImportError:
    NX_OK = False
    log("[FM] WARNING: networkx not installed; skeleton graph uses fast fallback.")

try:
    import matplotlib
    matplotlib.use("Agg")
    import matplotlib.pyplot as plt
    MPL_OK = True
except ImportError:
    MPL_OK = False
    log("[FM] WARNING: matplotlib not installed; no plots generated.")

# ── Output directory ──────────────────────────────────────────────────────────
os.makedirs(OUTPUT_DIR, exist_ok=True)

# ── Load label map ────────────────────────────────────────────────────────────
log("[FM] Loading label map …")
try:
    label_map = tifffile.imread(INPUT_LABEL_MAP)
except Exception as e:
    log(f"[FM] ERROR loading label map: {e}")
    sys.exit(1)

# Ensure 3-D (Z, Y, X)
if label_map.ndim == 2:
    label_map = label_map[np.newaxis, :]
if label_map.ndim != 3:
    log(f"[FM] ERROR: expected 3-D array, got shape {label_map.shape}")
    sys.exit(1)

log(f"[FM] Label map shape: {label_map.shape}  dtype: {label_map.dtype}")

# Physical spacing: voxel_size[axis] = µm/pixel for axis 0=Z, 1=Y, 2=X
voxel_size   = np.array([float(VOXEL_Z), float(VOXEL_Y), float(VOXEL_X)])
voxel_volume = float(VOXEL_X) * float(VOXEL_Y) * float(VOXEL_Z)

unique_labels = np.unique(label_map)
unique_labels = unique_labels[unique_labels > 0]
log(f"[FM] Found {len(unique_labels)} fiber labels")

# ── Helper functions ──────────────────────────────────────────────────────────

def compute_pca(coords_phys):
    """PCA on N×3 physical coordinate array (ZYX).
    Returns (centroid, eigenvalues_desc, eigenvectors_col_major) or None."""
    n = len(coords_phys)
    if n < 3:
        return None
    centroid = coords_phys.mean(axis=0)
    cc = coords_phys - centroid
    C  = (cc.T @ cc) / n
    eigvals, eigvecs = np.linalg.eigh(C)
    idx    = np.argsort(eigvals)[::-1]
    return centroid, eigvals[idx], eigvecs[:, idx]


def compute_tangent_vectors(phys_cl):
    """Compute unit tangent vectors along a centerline for saving to CSV.
    Returns unit_tangents array (N×3) or None if fewer than 2 points."""
    if len(phys_cl) < 2:
        return None
    tangents = np.diff(phys_cl, axis=0)
    norms    = np.linalg.norm(tangents, axis=1, keepdims=True)
    norms    = np.where(norms > 1e-12, norms, 1.0)
    unit_t   = tangents / norms
    return np.vstack([unit_t, unit_t[-1:]])   # repeat last tangent to match N points


def surface_area_mc(binary_mask, vs):
    """Marching-cubes surface area in physical units."""
    if not MC_OK:
        return np.nan
    try:
        padded = np.pad(binary_mask.astype(np.float32), 1,
                        mode="constant", constant_values=0)
        verts, faces, _, _ = marching_cubes(
            padded, level=0.5, spacing=(vs[0], vs[1], vs[2]))
        return float(mesh_surface_area(verts, faces))
    except Exception:
        return np.nan


def surface_area_voxel(binary_mask, vs):
    """Face-counting surface area estimate."""
    sa = 0.0
    face_areas = [vs[1]*vs[2], vs[0]*vs[2], vs[0]*vs[1]]
    for axis in range(3):
        shifted   = np.roll(binary_mask, 1, axis=axis)
        boundary  = binary_mask.astype(np.int8) - shifted.astype(np.int8)
        sa       += float(np.count_nonzero(boundary)) * face_areas[axis]
    return sa


def build_skeleton_graph(skel_vox, vs):
    """Build a weighted 26-connected graph of skeleton voxels."""
    if not NX_OK or len(skel_vox) == 0:
        return None, skel_vox
    coord_to_idx = {tuple(c): i for i, c in enumerate(skel_vox)}
    G = nx.Graph()
    for i, c in enumerate(skel_vox):
        G.add_node(i, pos=c)
    offsets = [(dz, dy, dx)
               for dz in (-1, 0, 1) for dy in (-1, 0, 1) for dx in (-1, 0, 1)
               if not (dz == 0 and dy == 0 and dx == 0)]
    for idx, c in enumerate(skel_vox):
        for off in offsets:
            nb = (c[0]+off[0], c[1]+off[1], c[2]+off[2])
            if nb in coord_to_idx:
                nb_idx = coord_to_idx[nb]
                if idx < nb_idx:
                    d = float(np.sqrt(sum((off[i]*vs[i])**2 for i in range(3))))
                    G.add_edge(idx, nb_idx, weight=d)
    return G, skel_vox


def find_longest_path(G, skel_vox):
    """Find the longest geodesic path between any two endpoints."""
    if G is None or len(skel_vox) == 0:
        return skel_vox, 0.0

    endpoints = [n for n in G.nodes() if G.degree(n) == 1]
    if len(endpoints) < 2:
        endpoints = list(G.nodes())
    if len(endpoints) < 2:
        return skel_vox[[0]], 0.0

    best_len, best_path = 0.0, []
    for u, v in itertools.islice(itertools.combinations(endpoints[:20], 2),
                                 min(190, len(endpoints)**2)):
        try:
            path   = nx.shortest_path(G, u, v, weight="weight")
            length = sum(G[path[i]][path[i+1]]["weight"]
                         for i in range(len(path) - 1))
            if length > best_len:
                best_len, best_path = length, path
        except nx.NetworkXNoPath:
            continue

    if not best_path:
        return skel_vox, 0.0
    return skel_vox[np.array(best_path)], best_len


def path_length_phys(ordered_vox, vs):
    """Compute arc-length of an ordered voxel path in physical units."""
    if len(ordered_vox) < 2:
        return 0.0
    phys  = ordered_vox.astype(float) * vs[np.newaxis, :]
    diffs = np.diff(phys, axis=0)
    return float(np.sum(np.linalg.norm(diffs, axis=1)))


def sample_diameter_along_centerline(cl_vox_crop, edt_crop):
    """Sample EDT (already in µm) at each centerline voxel position → diameter."""
    diameters = np.full(len(cl_vox_crop), np.nan)
    for i, pt in enumerate(cl_vox_crop):
        z = int(np.clip(round(pt[0]), 0, edt_crop.shape[0]-1))
        y = int(np.clip(round(pt[1]), 0, edt_crop.shape[1]-1))
        x = int(np.clip(round(pt[2]), 0, edt_crop.shape[2]-1))
        diameters[i] = 2.0 * edt_crop[z, y, x]
    return diameters


def diameter_stats(diameters):
    """Return a dict of comprehensive diameter statistics."""
    keys = ("mean","median","min","max","std","cv","range",
            "p05","p25","p75","p95")
    d = diameters[~np.isnan(diameters)] if len(diameters) else np.array([])
    if len(d) == 0:
        return {k: np.nan for k in keys}
    cv = float(np.std(d) / np.mean(d)) if np.mean(d) > 0 else np.nan
    return {
        "mean":   float(np.mean(d)),
        "median": float(np.median(d)),
        "min":    float(np.min(d)),
        "max":    float(np.max(d)),
        "std":    float(np.std(d)),
        "cv":     cv,
        "range":  float(np.max(d) - np.min(d)),
        "p05":    float(np.percentile(d, 5)),
        "p25":    float(np.percentile(d, 25)),
        "p75":    float(np.percentile(d, 75)),
        "p95":    float(np.percentile(d, 95)),
    }


def touches_boundary(mask):
    """Return True if any voxel of mask touches the volume boundary."""
    return bool(
        mask[0,:,:].any() or mask[-1,:,:].any() or
        mask[:,0,:].any() or mask[:,-1,:].any() or
        mask[:,:,0].any() or mask[:,:,-1].any())

# ── Main loop ─────────────────────────────────────────────────────────────────

results             = []
all_cl_rows         = []
qc_issues           = []
diameter_map_global = (np.zeros(label_map.shape, dtype=np.float32)
                       if SAVE_DIAMETER_MAP else None)

log(f"[FM] Processing {len(unique_labels)} fibers …")

for fiber_idx, label_id in enumerate(unique_labels):
    log(f"[FM]  Fiber {int(label_id):>6d}  ({fiber_idx+1}/{len(unique_labels)})")
    row = {"fiber_id": int(label_id)}

    try:
        # ── 1. Extract mask & basic volume ───────────────────────────────────
        mask        = (label_map == label_id)
        voxel_count = int(mask.sum())
        volume      = float(voxel_count * voxel_volume)
        row["voxel_count"] = voxel_count
        row["volume"]      = volume

        if MIN_FIBER_VOLUME > 0 and volume < MIN_FIBER_VOLUME:
            log(f"[FM]    volume {volume:.2f} < threshold — skipped")
            row["skeleton_failure_flag"]  = 0
            row["boundary_touching_flag"] = int(touches_boundary(mask))
            row["branched_object_flag"]   = 0
            row["small_object_flag"]      = int(voxel_count < 50)
            results.append(row)
            continue

        # ── 2. Bounding box (voxel) ──────────────────────────────────────────
        vox_idx = np.argwhere(mask)
        zmin, ymin, xmin = vox_idx.min(axis=0)
        zmax, ymax, xmax = vox_idx.max(axis=0)

        row.update({
            "bbox_z_min":  float(zmin * voxel_size[0]),
            "bbox_z_max":  float(zmax * voxel_size[0]),
            "bbox_y_min":  float(ymin * voxel_size[1]),
            "bbox_y_max":  float(ymax * voxel_size[1]),
            "bbox_x_min":  float(xmin * voxel_size[2]),
            "bbox_x_max":  float(xmax * voxel_size[2]),
            "bbox_size_z": float((zmax - zmin + 1) * voxel_size[0]),
            "bbox_size_y": float((ymax - ymin + 1) * voxel_size[1]),
            "bbox_size_x": float((xmax - xmin + 1) * voxel_size[2]),
        })

        # ── 3. Centroid & physical coordinates ───────────────────────────────
        coords_phys = vox_idx.astype(float) * voxel_size[np.newaxis, :]
        centroid    = coords_phys.mean(axis=0)
        row.update({
            "centroid_z": float(centroid[0]),
            "centroid_y": float(centroid[1]),
            "centroid_x": float(centroid[2]),
        })

        # ── 4. PCA / inertia-tensor descriptors ─────────────────────────────
        pca = compute_pca(coords_phys)
        if pca is not None:
            pca_centroid, eigvals, eigvecs = pca
            pv = eigvecs[:, 0]   # principal eigenvector (largest eigenvalue)

            # Ellipsoid semi-axes: a = sqrt(5 * λ)  (95% confidence ellipsoid)
            semi  = np.sqrt(np.maximum(5.0 * eigvals, 0.0))
            major = 2.0 * semi[0]
            inter = 2.0 * semi[1]
            minor = 2.0 * semi[2]

            eig_sum = eigvals.sum()
            row.update({
                "pca_eigenvalue_1":      float(eigvals[0]),
                "pca_eigenvalue_2":      float(eigvals[1]),
                "pca_eigenvalue_3":      float(eigvals[2]),
                "principal_direction_z": float(pv[0]),
                "principal_direction_y": float(pv[1]),
                "principal_direction_x": float(pv[2]),
                "major_axis_length":         float(major),
                "intermediate_axis_length":  float(inter),
                "minor_axis_length":         float(minor),
                "ellipsoid_aspect_ratio":    float(major / minor)       if minor > 0 else np.nan,
                "elongation_index":          float(1.0 - minor / major) if major > 0 else np.nan,
                "flatness_index":            float(1.0 - inter / major) if major > 0 else np.nan,
                "anisotropy_index":          float((eigvals[0] - eigvals[2]) / eig_sum)
                                             if eig_sum > 0 else np.nan,
                "aspect_ratio_pca":          float(major / inter) if inter > 0 else np.nan,
                "eccentricity":              float(np.sqrt(1.0 - (inter/major)**2))
                                             if major > 0 else np.nan,
                "ellipticity":               float(1.0 - minor / inter) if inter > 0 else np.nan,
                "elongation":                float(major / inter) if inter > 0 else np.nan,
            })
            # Oriented bounding box
            cc        = coords_phys - pca_centroid
            proj      = cc @ eigvecs
            obb_spans = proj.max(axis=0) - proj.min(axis=0)
            row.update({
                "oriented_bbox_length": float(obb_spans[0]),
                "oriented_bbox_width":  float(obb_spans[1]),
                "oriented_bbox_height": float(obb_spans[2]),
                "oriented_bbox_volume": float(np.prod(obb_spans)),
            })

        else:
            for k in ("pca_eigenvalue_1","pca_eigenvalue_2","pca_eigenvalue_3",
                      "principal_direction_z","principal_direction_y","principal_direction_x",
                      "major_axis_length","intermediate_axis_length","minor_axis_length",
                      "ellipsoid_aspect_ratio","elongation_index","flatness_index",
                      "anisotropy_index","aspect_ratio_pca","eccentricity","ellipticity",
                      "elongation","oriented_bbox_length","oriented_bbox_width",
                      "oriented_bbox_height","oriented_bbox_volume"):
                row[k] = np.nan
            major = inter = minor = np.nan

        # ── 5. Surface area ──────────────────────────────────────────────────
        if COMPUTE_SURFACE_AREA:
            sa = surface_area_mc(mask, voxel_size)
            if np.isnan(sa):
                sa = surface_area_voxel(mask, voxel_size)
        else:
            sa = surface_area_voxel(mask, voxel_size)

        row.update({
            "surface_area":            float(sa)               if not np.isnan(sa) else np.nan,
            "surface_to_volume_ratio": float(sa / volume)      if (not np.isnan(sa) and volume > 0) else np.nan,
            "specific_surface_area":   float(sa / voxel_count) if voxel_count > 0 else np.nan,
        })

        # ── 6. Cropped EDT ───────────────────────────────────────────────────
        pad = 2
        sl = tuple(slice(max(0, int(mn)-pad),
                         min(label_map.shape[ax], int(mx)+pad+1))
                   for ax, (mn, mx) in enumerate(zip(
                       [zmin, ymin, xmin], [zmax, ymax, xmax])))
        mask_crop = mask[sl]
        edt_crop  = distance_transform_edt(mask_crop, sampling=voxel_size)
        edt_max   = float(edt_crop.max())

        # ── 7. 3-D Skeletonization ───────────────────────────────────────────
        skel_crop     = _skeletonize(mask_crop)
        skel_crop_vox = np.argwhere(skel_crop)

        _skel_nan_keys = (
            "centerline_length","end_to_end_length","tortuosity",
            "projected_length_z","projected_length_y","projected_length_x",
            "mean_diameter","median_diameter","min_diameter","max_diameter",
            "std_diameter","cv_diameter","diameter_range",
            "diameter_p05","diameter_p25","diameter_p75","diameter_p95",
            "equivalent_diameter","equivalent_diameter_from_volume",
            "mean_cross_sectional_area","equivalent_cross_sectional_area",
            "mean_cross_sectional_area_from_volume",
            "aspect_ratio_centerline","aspect_ratio_end_to_end","aspect_ratio_equivalent",
            "diameter_gradient_mean","diameter_gradient_max","diameter_tapering_ratio",
            "diameter_variation_index","local_swelling_count","local_constriction_count",
            "diameter_smoothness_index")

        if len(skel_crop_vox) == 0:
            log(f"[FM]    skeletonization returned empty — flagged")
            row.update({k: np.nan for k in _skel_nan_keys})
            row["skeleton_failure_flag"]  = 1
            row["branched_object_flag"]   = 0
            row["boundary_touching_flag"] = int(touches_boundary(mask))
            row["small_object_flag"]      = int(voxel_count < 50)
            qc_issues.append(f"Fiber {label_id}: skeleton failure")
            results.append(row)
            continue

        crop_origin   = np.array([s.start for s in sl])
        skel_full_vox = skel_crop_vox + crop_origin[np.newaxis, :]

        # ── 8. Skeleton graph → ordered centerline ───────────────────────────
        G, skel_nodes = build_skeleton_graph(skel_full_vox, voxel_size)

        branched_flag = 0
        if G is not None:
            branched_nodes = [n for n in G.nodes() if G.degree(n) > 2]
            if branched_nodes:
                branched_flag = 1
                qc_issues.append(f"Fiber {label_id}: branched skeleton "
                                  f"({len(branched_nodes)} branch nodes)")
        centerline, _ = find_longest_path(G, skel_nodes)

        # ── 9. Length metrics ────────────────────────────────────────────────
        cl_length  = path_length_phys(centerline, voxel_size)
        phys_cl    = centerline.astype(float) * voxel_size[np.newaxis, :]
        end_to_end = (float(np.linalg.norm(phys_cl[-1] - phys_cl[0]))
                      if len(phys_cl) >= 2 else 0.0)
        tortuosity = (cl_length / end_to_end if end_to_end > 1e-9 else np.nan)
        cl_span    = ((centerline.max(axis=0) - centerline.min(axis=0)).astype(float)
                      * voxel_size if len(centerline) >= 2 else np.zeros(3))

        row.update({
            "centerline_length":  float(cl_length),
            "end_to_end_length":  float(end_to_end),
            "tortuosity":         tortuosity,
            "projected_length_z": float(cl_span[0]),
            "projected_length_y": float(cl_span[1]),
            "projected_length_x": float(cl_span[2]),
        })

        # ── 9b. Centerline tangent vectors (for optional centerline CSV export) ──
        tangent_pts = compute_tangent_vectors(phys_cl)

        if MIN_FIBER_LENGTH > 0 and cl_length < MIN_FIBER_LENGTH:
            log(f"[FM]    length {cl_length:.2f} < threshold — flagged")
            row["boundary_touching_flag"] = int(touches_boundary(mask))
            row["skeleton_failure_flag"]  = 0
            row["branched_object_flag"]   = branched_flag
            row["small_object_flag"]      = int(voxel_count < 50)
            results.append(row)
            continue

        # ── 10. Diameter along centerline (EDT-based) ────────────────────────
        cl_crop_vox = centerline.astype(float) - crop_origin[np.newaxis, :]
        diameters   = sample_diameter_along_centerline(cl_crop_vox, edt_crop)

        ds     = diameter_stats(diameters)
        mean_d = ds["mean"]
        row.update({
            "mean_diameter":   mean_d,
            "median_diameter": ds["median"],
            "min_diameter":    ds["min"],
            "max_diameter":    ds["max"],
            "std_diameter":    ds["std"],
            "cv_diameter":     ds["cv"],
            "diameter_range":  ds["range"],
            "diameter_p05":    ds["p05"],
            "diameter_p25":    ds["p25"],
            "diameter_p75":    ds["p75"],
            "diameter_p95":    ds["p95"],
        })

        eff_d = mean_d if not np.isnan(mean_d) else 2.0 * edt_max
        csa_d = float(np.pi * (eff_d / 2.0)**2)
        csa_v = float(volume / cl_length) if cl_length > 0 else np.nan
        d_v   = float(2.0 * np.sqrt(csa_v / np.pi)) if not np.isnan(csa_v) else np.nan

        row.update({
            "equivalent_diameter":                   float(eff_d),
            "equivalent_diameter_from_volume":        float(d_v) if not np.isnan(d_v) else np.nan,
            "mean_cross_sectional_area":              float(csa_d),
            "equivalent_cross_sectional_area":        float(csa_d),
            "mean_cross_sectional_area_from_volume":  float(csa_v) if not np.isnan(csa_v) else np.nan,
        })

        # ── 11. Aspect ratios ────────────────────────────────────────────────
        row.update({
            "aspect_ratio_centerline": float(cl_length / eff_d) if eff_d > 0 else np.nan,
            "aspect_ratio_end_to_end": float(end_to_end / eff_d) if eff_d > 0 else np.nan,
            "aspect_ratio_equivalent": float(cl_length / eff_d) if eff_d > 0 else np.nan,
        })

        # ── 12. Diameter variation along fiber ───────────────────────────────
        d_clean = diameters[~np.isnan(diameters)]
        if len(d_clean) > 1:
            gradients = np.abs(np.diff(d_clean))
            mean_dc   = float(np.mean(d_clean))
            std_dc    = float(np.std(d_clean))
            thr_hi    = mean_dc + 1.5 * std_dc
            thr_lo    = mean_dc - 1.5 * std_dc
            tap_ratio = float((d_clean.max() - d_clean.min()) / cl_length) if cl_length > 0 else np.nan
            var_idx   = float(std_dc / mean_dc) if mean_dc > 0 else np.nan
            tv        = float(np.sum(np.abs(np.diff(d_clean))) / (len(d_clean) - 1))
            smooth    = float(1.0 - min(1.0, tv / mean_dc)) if mean_dc > 0 else np.nan
            row.update({
                "diameter_gradient_mean":    float(np.mean(gradients)),
                "diameter_gradient_max":     float(np.max(gradients)),
                "diameter_tapering_ratio":   tap_ratio,
                "diameter_variation_index":  var_idx,
                "local_swelling_count":      int(np.sum(d_clean > thr_hi)),
                "local_constriction_count":  int(np.sum(d_clean < thr_lo)),
                "diameter_smoothness_index": smooth,
            })
        else:
            for k in ("diameter_gradient_mean","diameter_gradient_max","diameter_tapering_ratio",
                      "diameter_variation_index","local_swelling_count","local_constriction_count",
                      "diameter_smoothness_index"):
                row[k] = np.nan

        # ── 13. Shape descriptors ────────────────────────────────────────────
        sa_val = row.get("surface_area", np.nan)
        if not np.isnan(sa_val) and sa_val > 0 and volume > 0:
            r_eq      = (3.0 * volume / (4.0 * np.pi)) ** (1.0 / 3.0)
            sa_sphere = 4.0 * np.pi * r_eq**2
            row["sphericity"]  = float(sa_sphere / sa_val)
            r_s = np.sqrt(sa_val / (4.0 * np.pi))
            v_s = (4.0/3.0) * np.pi * r_s**3
            row["compactness"] = float(volume / v_s) if v_s > 0 else np.nan
        else:
            row["sphericity"] = row["compactness"] = np.nan

        bbox_vol = row["bbox_size_z"] * row["bbox_size_y"] * row["bbox_size_x"]
        row["solidity"]    = float(volume / bbox_vol) if bbox_vol > 0 else np.nan
        row["circularity"] = (float(4.0 * np.pi * csa_d / (np.pi * eff_d)**2)
                              if eff_d > 0 else np.nan)

        # ── 14. Quality flags ────────────────────────────────────────────────
        min_vs  = float(np.min(voxel_size))
        d_vox   = eff_d / min_vs if min_vs > 0 and not np.isnan(eff_d) else np.nan
        mean_vs = float(np.mean(voxel_size))
        row.update({
            "mean_diameter_in_voxels":     float(d_vox)      if not np.isnan(d_vox) else np.nan,
            "minimum_diameter_in_voxels":  float(ds["min"] / min_vs) if not np.isnan(ds["min"]) else np.nan,
            "voxels_across_mean_diameter": float(eff_d / mean_vs)    if not np.isnan(eff_d) else np.nan,
            "partial_volume_risk_flag":    int(d_vox < 3) if not np.isnan(d_vox) else 0,
            "small_object_flag":           int(voxel_count < 50),
            "boundary_touching_flag":      int(touches_boundary(mask)),
            "skeleton_failure_flag":       0,
            "branched_object_flag":        branched_flag,
        })

        d_rel = float(min(1.0, d_vox / 5.0)) if not np.isnan(d_vox) else 0.0
        l_rel = float(min(1.0, len(centerline) / 10.0)) if len(centerline) > 0 else 0.0
        if branched_flag:                          l_rel *= 0.7
        if row["boundary_touching_flag"]:          d_rel *= 0.8; l_rel *= 0.8
        if row.get("partial_volume_risk_flag", 0): d_rel *= 0.5
        row.update({
            "diameter_reliability_score": d_rel,
            "length_reliability_score":   l_rel,
        })

        # ── 15. Centerline points (optional save) ────────────────────────────
        if SAVE_CENTERLINE_POINTS and len(centerline) > 0:
            d_padded = (diameters if len(diameters) == len(centerline)
                        else np.full(len(centerline), np.nan))
            for pt_i, (pt, d) in enumerate(zip(phys_cl, d_padded)):
                cl_row = {
                    "fiber_id":         int(label_id),
                    "point_order":      pt_i,
                    "z_um":             float(pt[0]),
                    "y_um":             float(pt[1]),
                    "x_um":             float(pt[2]),
                    "local_diameter_um":float(d),
                    "local_radius_um":  float(d / 2.0),
                }
                # Local tangent direction (orientation field along centerline)
                if tangent_pts is not None and pt_i < len(tangent_pts):
                    tv = tangent_pts[pt_i]
                    cl_row["tangent_z"] = float(tv[0])
                    cl_row["tangent_y"] = float(tv[1])
                    cl_row["tangent_x"] = float(tv[2])
                else:
                    cl_row["tangent_z"] = cl_row["tangent_y"] = cl_row["tangent_x"] = np.nan
                all_cl_rows.append(cl_row)

        # ── 16. Diameter map (optional) ──────────────────────────────────────
        if SAVE_DIAMETER_MAP and diameter_map_global is not None:
            d_padded = (diameters if len(diameters) == len(centerline)
                        else np.full(len(centerline), 0.0))
            for pt, d in zip(centerline, d_padded):
                z, y, x = int(round(pt[0])), int(round(pt[1])), int(round(pt[2]))
                if (0 <= z < diameter_map_global.shape[0] and
                        0 <= y < diameter_map_global.shape[1] and
                        0 <= x < diameter_map_global.shape[2]):
                    diameter_map_global[z, y, x] = float(d) if not np.isnan(d) else 0.0

        results.append(row)
        log(f"[FM]    L={cl_length:8.2f} µm  D_mean={eff_d:6.2f} µm  "
            f"vol={volume:10.1f} µm³")

    except Exception as exc:
        log(f"[FM]  ERROR fiber {label_id}: {exc}")
        traceback.print_exc()
        qc_issues.append(f"Fiber {label_id}: EXCEPTION — {exc}")
        row.update({
            "skeleton_failure_flag":  1,
            "boundary_touching_flag": 0,
            "branched_object_flag":   0,
            "small_object_flag":      0,
        })
        results.append(row)

# ── Assemble results DataFrame ────────────────────────────────────────────────
log("[FM] Saving results …")
df = pd.DataFrame(results)

COLUMN_ORDER = [
    "fiber_id", "voxel_count", "volume", "surface_area",
    "surface_to_volume_ratio", "specific_surface_area",
    "centroid_z", "centroid_y", "centroid_x",
    # Diameter
    "mean_diameter", "median_diameter", "min_diameter", "max_diameter",
    "std_diameter", "cv_diameter", "diameter_range",
    "diameter_p05", "diameter_p25", "diameter_p75", "diameter_p95",
    "equivalent_diameter", "equivalent_diameter_from_volume",
    # Cross-section
    "mean_cross_sectional_area", "equivalent_cross_sectional_area",
    "mean_cross_sectional_area_from_volume",
    # Length
    "centerline_length", "end_to_end_length",
    "projected_length_z", "projected_length_y", "projected_length_x",
    "tortuosity",
    # Aspect ratio
    "aspect_ratio_centerline", "aspect_ratio_end_to_end",
    "aspect_ratio_equivalent", "aspect_ratio_pca",
    # Bounding box
    "bbox_z_min", "bbox_z_max", "bbox_y_min", "bbox_y_max",
    "bbox_x_min", "bbox_x_max",
    "bbox_size_z", "bbox_size_y", "bbox_size_x",
    "oriented_bbox_length", "oriented_bbox_width",
    "oriented_bbox_height", "oriented_bbox_volume",
    # PCA / ellipsoid
    "principal_direction_z", "principal_direction_y", "principal_direction_x",
    "pca_eigenvalue_1", "pca_eigenvalue_2", "pca_eigenvalue_3",
    "major_axis_length", "intermediate_axis_length", "minor_axis_length",
    "ellipsoid_aspect_ratio", "elongation_index", "flatness_index",
    "anisotropy_index",
    # Shape
    "eccentricity", "ellipticity", "elongation",
    "compactness", "sphericity", "solidity", "circularity",
    # Diameter variation
    "diameter_gradient_mean", "diameter_gradient_max",
    "diameter_tapering_ratio", "diameter_variation_index",
    "local_swelling_count", "local_constriction_count",
    "diameter_smoothness_index",
    # Quality
    "mean_diameter_in_voxels", "minimum_diameter_in_voxels",
    "voxels_across_mean_diameter", "partial_volume_risk_flag",
    "small_object_flag", "boundary_touching_flag",
    "branched_object_flag", "skeleton_failure_flag",
    "diameter_reliability_score", "length_reliability_score",
]

present = [c for c in COLUMN_ORDER if c in df.columns]
extra   = [c for c in df.columns   if c not in COLUMN_ORDER]
df      = df[present + extra]

# ── Save main CSV ─────────────────────────────────────────────────────────────
csv_main = os.path.join(OUTPUT_DIR, "fiber_morphometry.csv")
df.to_csv(csv_main, index=False, float_format="%.6f")
log(f"[FM] Saved main table   → {csv_main}")

# ── Save centerline points ────────────────────────────────────────────────────
if SAVE_CENTERLINE_POINTS and all_cl_rows:
    cl_df  = pd.DataFrame(all_cl_rows)
    cl_csv = os.path.join(OUTPUT_DIR, "centerline_points.csv")
    cl_df.to_csv(cl_csv, index=False, float_format="%.6f")
    log(f"[FM] Saved centerline points → {cl_csv}")

# ── Save diameter map ─────────────────────────────────────────────────────────
if SAVE_DIAMETER_MAP and diameter_map_global is not None:
    dm_path = os.path.join(OUTPUT_DIR, "diameter_map.tif")
    tifffile.imwrite(dm_path, diameter_map_global)
    log(f"[FM] Saved diameter map → {dm_path}")

# ── Summary statistics ────────────────────────────────────────────────────────
numeric_cols = df.select_dtypes(include=[np.number]).columns.tolist()
if numeric_cols:
    summary = df[numeric_cols].agg(["mean","std","min","max","median"]).T
    summary.columns = ["mean","std","min","max","median"]
    summary.index.name = "metric"
    summary_csv = os.path.join(OUTPUT_DIR, "summary_statistics.csv")
    summary.to_csv(summary_csv, float_format="%.6f")
    log(f"[FM] Saved summary stats → {summary_csv}")

# ── QC log ────────────────────────────────────────────────────────────────────
qc_path = os.path.join(OUTPUT_DIR, "quality_control_log.txt")
with open(qc_path, "w") as f:
    f.write("Fiber 3D Morphometry — Quality Control Log\n")
    f.write("==========================================\n\n")
    f.write(f"Total fibers attempted : {len(results)}\n")
    flags = {k: int(df[k].sum()) for k in
             ("skeleton_failure_flag","boundary_touching_flag",
              "branched_object_flag","small_object_flag",
              "partial_volume_risk_flag")
             if k in df.columns}
    for k, v in flags.items():
        f.write(f"  {k:<35}: {v}\n")
    f.write("\nIndividual issues:\n")
    for q in qc_issues:
        f.write(f"  {q}\n")
log(f"[FM] Saved QC log → {qc_path}")

# ── Plots ─────────────────────────────────────────────────────────────────────
if MPL_OK and len(df) > 0:
    BLUE = "#1565C0"
    ORNG = "#E65100"
    GREY = "#37474F"
    TEAL = "#00695C"

    def hist_plot(col, xlabel, title, fname, color=BLUE):
        if col not in df.columns:
            return
        vals = df[col].dropna()
        if len(vals) == 0:
            return
        fig, ax = plt.subplots(figsize=(8, 5))
        ax.hist(vals, bins=min(50, max(5, len(vals)//2 + 1)),
                color=color, edgecolor="white", alpha=0.88, linewidth=0.5)
        ax.set_xlabel(xlabel, fontsize=12)
        ax.set_ylabel("Count", fontsize=12)
        ax.set_title(title, fontsize=14, fontweight="bold")
        ax.grid(True, axis="y", alpha=0.3, linestyle="--")
        fig.tight_layout()
        fig.savefig(os.path.join(OUTPUT_DIR, fname), dpi=150)
        plt.close(fig)

    def scatter_plot(xcol, ycol, xlabel, ylabel, title, fname, color=GREY):
        if xcol not in df.columns or ycol not in df.columns:
            return
        tmp = df[[xcol, ycol]].dropna()
        if len(tmp) == 0:
            return
        fig, ax = plt.subplots(figsize=(8, 5))
        ax.scatter(tmp[xcol], tmp[ycol],
                   c=color, alpha=0.65, s=25, edgecolors="none")
        ax.set_xlabel(xlabel, fontsize=12)
        ax.set_ylabel(ylabel, fontsize=12)
        ax.set_title(title, fontsize=14, fontweight="bold")
        ax.grid(True, alpha=0.3, linestyle="--")
        fig.tight_layout()
        fig.savefig(os.path.join(OUTPUT_DIR, fname), dpi=150)
        plt.close(fig)

    # ── Existing plots ────────────────────────────────────────────────────────
    hist_plot("mean_diameter",           "Mean Diameter (µm)",     "Fiber Diameter Distribution",         "hist_diameter.png",      BLUE)
    hist_plot("centerline_length",       "Centerline Length (µm)", "Fiber Length Distribution",           "hist_length.png",        BLUE)
    hist_plot("aspect_ratio_centerline", "Aspect Ratio (L/D)",     "Aspect Ratio Distribution",           "hist_aspect_ratio.png",  BLUE)
    hist_plot("tortuosity",              "Tortuosity",             "Tortuosity Distribution",             "hist_tortuosity.png",    BLUE)
    hist_plot("volume",                  "Volume (µm³)",           "Fiber Volume Distribution",           "hist_volume.png",        BLUE)
    hist_plot("cv_diameter",             "CV of Diameter",         "Diameter Coefficient of Variation",   "hist_cv_diameter.png",   ORNG)
    hist_plot("surface_area",            "Surface Area (µm²)",     "Fiber Surface Area Distribution",     "hist_surface_area.png",  ORNG)
    hist_plot("sphericity",              "Sphericity (0–1)",       "Fiber Sphericity Distribution",       "hist_sphericity.png",    GREY)

    scatter_plot("mean_diameter",  "centerline_length",       "Mean Diameter (µm)",    "Length (µm)",        "Fiber Length vs. Diameter",           "scatter_length_vs_diameter.png",        GREY)
    scatter_plot("tortuosity",     "aspect_ratio_centerline", "Tortuosity",            "Aspect Ratio (L/D)", "Aspect Ratio vs. Tortuosity",          "scatter_aspectratio_vs_tortuosity.png", BLUE)
    scatter_plot("volume",         "surface_area",            "Volume (µm³)",          "Surface Area (µm²)", "Surface Area vs. Volume",              "scatter_sa_vs_volume.png",              ORNG)
    scatter_plot("mean_diameter",  "cv_diameter",             "Mean Diameter (µm)",    "CV of Diameter",     "Diameter Variation vs. Mean Diameter",  "scatter_cv_vs_diameter.png",            GREY)

    log("[FM] Saved all plots.")

log("[FM] ============================================================")
log(f"[FM]  Pipeline complete.  Results in: {OUTPUT_DIR}")
log("[FM] ============================================================")
