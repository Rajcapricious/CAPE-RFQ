#!/usr/bin/env python3
"""
CAPE-RFQ: Counterfactual Axial Projection Energy for Rogue Fiber Quantification
Clemson University | Raj Kumar  v3.0

Supports two modes:
  Algorithm 1 — Known-Reference CAPE-RFQ
  Algorithm 2 — Self-Referenced CAPE-RFQ

v3.0 adds Stage 2: Instance Integrity Audit before the main CAPE-RFQ computation.
The audit checks whether each label satisfies the one-label = one-fiber assumption
by detecting undersegmented and oversegmented labels. Flagged labels are reported
in instance_audit.csv and can be excluded from reliable-fiber statistics.

The correct workflow when problems are found:
  Inspect flagged labels in integrity_status_map.tif → fix instance map
  → re-run CAPE-RFQ for the final publication result.

Pipeline:
  Input label map
  → Stage 2: Instance Integrity Audit
  → Stage 3: Reliability Filtering  (audit | filter)
  → Stage 4: CAPE-RFQ computation
  → Stage 5: Rogue-fiber classification
  → Output: all-fiber results, reliable-fiber results, audit diagnostics
"""

import numpy as np
import pandas as pd
import tifffile
import os, sys, time, json, warnings, platform
warnings.filterwarnings('ignore')

import matplotlib
matplotlib.use('Agg')
import matplotlib.pyplot as plt

from scipy.ndimage import label as _scipy_label, binary_dilation

if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8', errors='replace')
if hasattr(sys.stderr, 'reconfigure'):
    sys.stderr.reconfigure(encoding='utf-8', errors='replace')

# ============================================================
# PARAMETERS  -- patched by plugin at runtime
# ============================================================
SOFTWARE_VERSION      = "3.0"
COORDINATE_ORDER      = "ZYX"
INPUT_LABELMAP        = r""
OUTPUT_DIR            = r""

VOXEL_SIZE_X          = 1.895
VOXEL_SIZE_Y          = 1.895
VOXEL_SIZE_Z          = 1.895

# Algorithm mode: "known" | "self"
ALGORITHM_MODE        = "known"

# --- Known-reference direction (ZYX, used only in 'known' mode) ---
REF_DIR_Z             = 1.0
REF_DIR_Y             = 0.0
REF_DIR_X             = 0.0

# --- Self-referenced mode parameters ---
N_SPHERE_CANDIDATES   = 300
MAX_ITER_REFINEMENT   = 5
MAX_REFINE_ITER       = 3
CONVERGENCE_TOL_DEG   = 0.5
CONE_HALF_ANGLE_DEG   = 10.0
JUMP_GUARD_DEG        = 15.0
REFINE_OUTLIER_K      = 2.5

# --- Slab-based cross-section correction (B_i) ---
N_SLABS               = 10
MIN_VOXELS_PER_SLAB   = 5
MIN_VALID_SLABS       = 1
ROBUST_METHOD         = "median"

# --- Fiber acceptance filters ---
MIN_VOXELS            = 200
MIN_PROJ_LENGTH       = 5.0
MIN_SELF_REF_FIBERS   = 3

# --- Classification ---
THRESHOLDS_DEG        = [5, 10, 15, 20]
USE_ADAPTIVE          = True
ADAPTIVE_K            = 1.5
EPSILON               = 1e-9

# --- Output ---
HIST_BINS             = 60
PLOT_DPI              = 200

# ============================================================
# STAGE 2 — Instance Integrity Audit parameters
# ============================================================
# Audit mode:
#   "audit"  — flag labels; include all in CAPE statistics
#   "filter" — flag labels; exclude suspected labels from reliable-fiber statistics
AUDIT_MODE              = "filter"

# Undersegmentation detection
# A label is flagged when the fraction of valid slabs showing >=2 separate
# transverse clusters exceeds this threshold.
UNDEREG_FRAC_THRESHOLD  = 0.25   # default 25%
UNDEREG_MIN_SLABS       = 3      # min valid slabs required to evaluate
UNDEREG_GAP_VOXELS      = 3      # dilation radius (voxels) in transverse grid
                                  # — bridges hollow-fiber lumen gaps

# Oversegmentation / fragment detection
# A label is flagged when its size is much smaller than the population median.
OVEREG_MAX_LENGTH_RATIO = 0.4    # L_proj < ratio * median(all) → suspect
OVEREG_MAX_VOXELS_RATIO = 0.3    # voxels  < ratio * median(all) → suspect

# Oversegmentation merge-candidate reporting thresholds
# (diagnostic only — no repair is performed)
OVEREG_ENDPOINT_GAP_UM  = 50.0
OVEREG_ANGLE_DEG        = 20.0
OVEREG_RADIUS_RATIO     = 0.5
# ============================================================


def log(msg):
    try:
        print(msg, flush=True)
    except UnicodeEncodeError:
        print(msg.encode('ascii', errors='replace').decode('ascii'), flush=True)


def _imsave(path, arr):
    arr = np.asarray(arr)
    if np.issubdtype(arr.dtype, np.floating):
        tifffile.imwrite(path, arr.astype(np.float32, copy=False), imagej=True)
    elif arr.dtype == np.bool_:
        tifffile.imwrite(path, arr.astype(np.uint8), imagej=True)
    elif np.issubdtype(arr.dtype, np.integer):
        if arr.dtype in (np.uint8, np.uint16, np.int16):
            tifffile.imwrite(path, arr, imagej=True)
        else:
            tifffile.imwrite(path, arr)
    else:
        raise TypeError(f"Unsupported output array dtype: {arr.dtype}")


def validate_parameters():
    if ALGORITHM_MODE not in {'known', 'self'}:
        raise ValueError("ALGORITHM_MODE must be 'known' or 'self'.")
    if any(v <= 0 for v in (VOXEL_SIZE_X, VOXEL_SIZE_Y, VOXEL_SIZE_Z)):
        raise ValueError("All voxel dimensions must be positive.")
    if N_SLABS < 1:
        raise ValueError("N_SLABS must be at least 1.")
    if MIN_VOXELS_PER_SLAB < 1:
        raise ValueError("MIN_VOXELS_PER_SLAB must be at least 1.")
    if not 1 <= MIN_VALID_SLABS <= N_SLABS:
        raise ValueError("MIN_VALID_SLABS must lie between 1 and N_SLABS.")
    if MIN_VOXELS < 1 or MIN_PROJ_LENGTH < 0:
        raise ValueError("Fiber acceptance thresholds are invalid.")
    if MIN_SELF_REF_FIBERS < 3:
        raise ValueError("MIN_SELF_REF_FIBERS must be at least 3.")
    if N_SPHERE_CANDIDATES < 4 or MAX_REFINE_ITER < 0:
        raise ValueError("Self-reference search parameters are invalid.")
    if CONVERGENCE_TOL_DEG <= 0 or CONE_HALF_ANGLE_DEG <= 0:
        raise ValueError("Angular refinement parameters must be positive.")
    if JUMP_GUARD_DEG <= 0:
        raise ValueError("JUMP_GUARD_DEG must be positive.")
    if ROBUST_METHOD not in {'mean', 'median', 'trimmed'}:
        raise ValueError("ROBUST_METHOD must be 'mean', 'median', or 'trimmed'.")
    if not THRESHOLDS_DEG or any(float(t) < 0 for t in THRESHOLDS_DEG):
        raise ValueError("THRESHOLDS_DEG must contain non-negative values.")
    if USE_ADAPTIVE and ADAPTIVE_K < 0:
        raise ValueError("ADAPTIVE_K must be non-negative.")
    if EPSILON <= 0:
        raise ValueError("EPSILON must be positive.")
    if not OUTPUT_DIR:
        raise ValueError("OUTPUT_DIR is mandatory.")
    if AUDIT_MODE not in {'audit', 'filter'}:
        raise ValueError("AUDIT_MODE must be 'audit' or 'filter'.")


def save_run_configuration(out, runtime_seconds=None, summary=None):
    config = {
        'software': {'name': 'CAPE-RFQ', 'version': SOFTWARE_VERSION,
                     'coordinate_order': COORDINATE_ORDER},
        'environment': {
            'python_version': platform.python_version(),
            'platform': platform.platform(),
            'numpy_version': np.__version__,
            'pandas_version': pd.__version__,
        },
        'inputs': {
            'input_labelmap': INPUT_LABELMAP,
            'output_dir': OUTPUT_DIR,
            'voxel_size_x': VOXEL_SIZE_X,
            'voxel_size_y': VOXEL_SIZE_Y,
            'voxel_size_z': VOXEL_SIZE_Z,
            'algorithm_mode': ALGORITHM_MODE,
            'reference_direction_zyx': [REF_DIR_Z, REF_DIR_Y, REF_DIR_X],
        },
        'self_reference': {
            'n_sphere_candidates': N_SPHERE_CANDIDATES,
            'max_refine_iter': MAX_REFINE_ITER,
            'convergence_tol_deg': CONVERGENCE_TOL_DEG,
            'cone_half_angle_deg': CONE_HALF_ANGLE_DEG,
            'cumulative_jump_guard_deg': JUMP_GUARD_DEG,
            'refine_outlier_k': REFINE_OUTLIER_K,
            'minimum_valid_fibers': MIN_SELF_REF_FIBERS,
        },
        'cross_section_correction': {
            'n_slabs': N_SLABS,
            'min_voxels_per_slab': MIN_VOXELS_PER_SLAB,
            'min_valid_slabs': MIN_VALID_SLABS,
            'robust_method': ROBUST_METHOD,
        },
        'fiber_acceptance': {
            'min_voxels': MIN_VOXELS,
            'min_projected_length': MIN_PROJ_LENGTH,
        },
        'classification': {
            'thresholds_deg': list(THRESHOLDS_DEG),
            'use_adaptive': USE_ADAPTIVE,
            'adaptive_k': ADAPTIVE_K,
            'epsilon': EPSILON,
        },
        'instance_integrity_audit': {
            'audit_mode': AUDIT_MODE,
            'undereg_frac_threshold': UNDEREG_FRAC_THRESHOLD,
            'undereg_min_slabs': UNDEREG_MIN_SLABS,
            'undereg_gap_voxels': UNDEREG_GAP_VOXELS,
            'overeg_max_length_ratio': OVEREG_MAX_LENGTH_RATIO,
            'overeg_max_voxels_ratio': OVEREG_MAX_VOXELS_RATIO,
            'overeg_endpoint_gap_um': OVEREG_ENDPOINT_GAP_UM,
            'overeg_angle_deg': OVEREG_ANGLE_DEG,
            'overeg_radius_ratio': OVEREG_RADIUS_RATIO,
        },
        'output': {'hist_bins': HIST_BINS, 'plot_dpi': PLOT_DPI},
    }
    if runtime_seconds is not None:
        config['performance'] = {'runtime_seconds': round(float(runtime_seconds), 4)}
    if summary is not None:
        config['result_overview'] = {
            'total_raw_labels':  summary.get('total_raw_labels'),
            'accepted_fibers':   summary.get('accepted_fibers'),
            'reliable_fibers':   summary.get('reliable_fibers'),
            'rejected_fibers':   summary.get('rejected_fibers'),
        }
    with open(os.path.join(out, 'CAPE_parameters.json'), 'w', encoding='utf-8') as f:
        json.dump(config, f, indent=2)
    log("[CAPE] Saved: CAPE_parameters.json")


# ─────────────────────────────────────────────────────────────
# DATA LOADING
# ─────────────────────────────────────────────────────────────

def load_labelmap(path):
    log(f"[CAPE] Loading instance label map: {path}")
    img_raw = np.asarray(tifffile.imread(path))
    if img_raw.ndim == 2:
        img_raw = img_raw[np.newaxis, ...]
    if img_raw.ndim != 3:
        raise ValueError(f"Label map must be 2D or 3D; received shape {img_raw.shape}.")
    if not np.all(np.isfinite(img_raw)):
        raise ValueError("Label map contains NaN or infinite values.")
    if np.issubdtype(img_raw.dtype, np.floating):
        rounded = np.rint(img_raw)
        if not np.allclose(img_raw, rounded, rtol=0.0, atol=1e-6):
            raise ValueError("Instance-label map must contain integer-valued labels.")
        img_raw = rounded
    if np.min(img_raw) < 0:
        raise ValueError("Negative label values not supported; background must be 0.")
    if np.max(img_raw) > np.iinfo(np.int32).max:
        raise ValueError("A label exceeds the supported int32 range.")
    img    = np.asarray(img_raw, dtype=np.int32)
    labels = np.unique(img)
    labels = labels[labels > 0]
    log(f"[CAPE]   Shape: {img.shape}  Labels: {len(labels)}")
    if len(labels) == 0:
        raise ValueError("No non-zero labels found in the instance-label map.")
    return img, labels


# ─────────────────────────────────────────────────────────────
# SLAB-BASED CROSS-SECTION CORRECTION  B_i
# ─────────────────────────────────────────────────────────────

def compute_cross_section_spread(p_k, s_k):
    s_min = float(np.min(s_k))
    s_max = float(np.max(s_k))
    span  = s_max - s_min
    if not np.isfinite(span) or span < 1e-12:
        return np.nan, 0

    edges  = np.linspace(s_min, s_max, N_SLABS + 1)
    B_list = []

    for b in range(N_SLABS):
        lo, hi  = edges[b], edges[b + 1]
        in_slab = (s_k >= lo) & (s_k < hi)
        if b == N_SLABS - 1:
            in_slab |= np.isclose(s_k, s_max, rtol=0.0, atol=1e-12)
        n_b = int(in_slab.sum())
        if n_b < MIN_VOXELS_PER_SLAB:
            continue
        p_slab  = p_k[in_slab]
        p_bar_b = p_slab.mean(axis=0)
        diff    = p_slab - p_bar_b
        B_b     = float(np.mean(np.sum(diff ** 2, axis=1)))
        if np.isfinite(B_b):
            B_list.append(B_b)

    n_valid = len(B_list)
    if n_valid < MIN_VALID_SLABS:
        return np.nan, n_valid

    B_arr = np.asarray(B_list, dtype=float)
    if ROBUST_METHOD == 'median':
        B_i = float(np.median(B_arr))
    elif ROBUST_METHOD == 'trimmed':
        n    = len(B_arr)
        trim = max(1, n // 10)
        sb   = np.sort(B_arr)
        B_i  = float(sb[trim:n-trim].mean()) if n > 2*trim else float(np.median(B_arr))
    else:
        B_i = float(np.mean(B_arr))
    return B_i, n_valid


# ─────────────────────────────────────────────────────────────
# CORE CAPE COMPUTATION FOR ONE FIBER & ONE DIRECTION
# ─────────────────────────────────────────────────────────────

def compute_fiber_cape(y_k, e_ref):
    e_ref = np.asarray(e_ref, dtype=float)
    norm  = float(np.linalg.norm(e_ref))
    if norm < 1e-12:
        raise ValueError("Reference direction must be non-zero.")
    e_ref = e_ref / norm

    s_k   = y_k @ e_ref
    p_k   = y_k - np.outer(s_k, e_ref)
    L_proj = float(np.percentile(s_k, 95) - np.percentile(s_k, 5))
    T_i    = float(np.mean(np.sum(p_k ** 2, axis=1)))
    B_i, n_valid_slabs = compute_cross_section_spread(p_k, s_k)
    A_i    = float(np.var(s_k, ddof=0))

    cross_section_valid = (n_valid_slabs >= MIN_VALID_SLABS and np.isfinite(B_i))
    if cross_section_valid:
        D_i       = max(T_i - B_i, 0.0)
        CAPE_i    = D_i / (A_i + EPSILON)
        theta_deg = float(np.degrees(np.arctan(np.sqrt(max(CAPE_i, 0.0)))))
    else:
        D_i = np.nan; CAPE_i = np.nan; theta_deg = np.nan

    return {'L_proj': L_proj, 'T_i': T_i, 'B_i': B_i, 'D_i': D_i,
            'A_i': A_i, 'CAPE_i': CAPE_i, 'theta_deg': theta_deg,
            'n_valid_slabs': n_valid_slabs,
            'cross_section_valid': cross_section_valid}


def _valid_population_metrics(fiber_data, e_ref, key):
    values = []; valid_fibers = []
    for fd in fiber_data:
        metrics = compute_fiber_cape(fd['y_k'], e_ref)
        value   = metrics[key]
        if metrics['cross_section_valid'] and np.isfinite(value):
            values.append(float(value)); valid_fibers.append(fd)
    return np.asarray(values, dtype=float), valid_fibers


# ─────────────────────────────────────────────────────────────
# STAGE 2 — INSTANCE INTEGRITY AUDIT
# ─────────────────────────────────────────────────────────────

def _build_transverse_basis(e_ref):
    """Return two unit vectors (u, v) perpendicular to e_ref."""
    e   = np.asarray(e_ref, dtype=float) / np.linalg.norm(e_ref)
    arb = np.array([1., 0., 0.]) if abs(e[0]) < 0.9 else np.array([0., 1., 0.])
    u   = np.cross(e, arb); u /= np.linalg.norm(u)
    v   = np.cross(e, u)
    return u, v


def _count_transverse_clusters(t1_arr, t2_arr, gap_voxels, cell_um):
    """
    Count distinct transverse fiber clusters via rasterised 2-D connected components.
    Binary dilation of radius gap_voxels bridges hollow-fiber lumen gaps so that
    a single ring-shaped cross-section is still counted as one cluster.
    """
    cell = max(float(cell_um), 1e-9)
    t1v  = np.round(t1_arr / cell).astype(int); t1v -= t1v.min()
    t2v  = np.round(t2_arr / cell).astype(int); t2v -= t2v.min()

    h, w = int(t1v.max()) + 1, int(t2v.max()) + 1
    if h == 1 and w == 1:
        return 1

    grid = np.zeros((h, w), dtype=bool)
    grid[t1v, t2v] = True

    if gap_voxels > 0:
        r       = int(gap_voxels)
        dilated = binary_dilation(grid, structure=np.ones((2*r+1, 2*r+1), dtype=bool))
    else:
        dilated = grid

    _, n = _scipy_label(dilated)
    return int(n)


def _compute_endpoints(coords, e_ref):
    """Return (ep_near, ep_far, ep_direction) as physical coordinate arrays."""
    s_k     = coords @ e_ref
    ep_near = coords[s_k <= np.percentile(s_k,  5)].mean(axis=0)
    ep_far  = coords[s_k >= np.percentile(s_k, 95)].mean(axis=0)
    d       = ep_far - ep_near
    dn      = np.linalg.norm(d)
    return ep_near, ep_far, (d / dn if dn > 1e-12 else d)


def _audit_one_fiber(lbl, img, voxel, e_ref, u, v):
    """Compute all integrity audit metrics for one labeled fiber instance."""
    vz, vy, vx = voxel
    mask = img == lbl
    N    = int(mask.sum())

    # Return a degenerate row for trivially small labels
    if N < 2:
        return {
            'label': int(lbl), 'voxel_count': N,
            'volume_um3': 0., 'projected_length_um': 0.,
            'equivalent_radius_um': 0., 'n_valid_slabs': 0,
            'fraction_multicluster_slabs': 0., 'mean_clusters_per_slab': 1.,
            'slab_continuity_score': 0.,
            'ep_near_z': 0., 'ep_near_y': 0., 'ep_near_x': 0.,
            'ep_far_z':  0., 'ep_far_y':  0., 'ep_far_x':  0.,
            'ep_dir_z':  0., 'ep_dir_y':  0., 'ep_dir_x':  0.,
            'underseg_suspect': False, 'integrity_status': 'degenerate',
            'reliability_score': 0., 'excluded_from_reliable_statistics': True,
        }

    zz, yy, xx = np.where(mask)
    coords = np.column_stack([zz*vz, yy*vy, xx*vx]).astype(float)

    s_k  = coords @ e_ref
    t1_k = coords @ u
    t2_k = coords @ v
    p_k  = coords - np.outer(s_k, e_ref)

    volume   = float(N * vz * vy * vx)
    L_proj   = float(np.percentile(s_k, 95) - np.percentile(s_k, 5))
    r_transv = float(np.mean(np.sqrt(np.sum(p_k**2, axis=1))))
    cell_um  = float(np.mean([vz, vy, vx]))

    ep_near, ep_far, ep_dir = _compute_endpoints(coords, e_ref)

    # Slab-wise transverse cluster analysis
    s_min, s_max = float(s_k.min()), float(s_k.max())
    n_valid_slabs = 0; n_multi_slabs = 0; cluster_counts = []

    if s_max - s_min > 1e-12:
        edges = np.linspace(s_min, s_max, N_SLABS + 1)
        for b in range(N_SLABS):
            lo, hi  = edges[b], edges[b + 1]
            in_slab = (s_k >= lo) & (s_k < hi)
            if b == N_SLABS - 1:
                in_slab |= np.isclose(s_k, s_max, atol=1e-12)
            if int(in_slab.sum()) < MIN_VOXELS_PER_SLAB:
                continue
            n_valid_slabs += 1
            nc = _count_transverse_clusters(
                t1_k[in_slab], t2_k[in_slab], UNDEREG_GAP_VOXELS, cell_um)
            cluster_counts.append(nc)
            if nc >= 2:
                n_multi_slabs += 1

    frac_multi = n_multi_slabs / n_valid_slabs if n_valid_slabs > 0 else 0.
    mean_clust = float(np.mean(cluster_counts)) if cluster_counts else 1.
    slab_cont  = n_valid_slabs / N_SLABS

    underseg_suspect = (
        n_valid_slabs >= UNDEREG_MIN_SLABS and
        frac_multi    >= UNDEREG_FRAC_THRESHOLD
    )

    return {
        'label':                        int(lbl),
        'voxel_count':                  N,
        'volume_um3':                   round(volume, 4),
        'projected_length_um':          round(L_proj, 4),
        'equivalent_radius_um':         round(r_transv, 4),
        'n_valid_slabs':                n_valid_slabs,
        'fraction_multicluster_slabs':  round(frac_multi, 4),
        'mean_clusters_per_slab':       round(mean_clust, 4),
        'slab_continuity_score':        round(slab_cont, 4),
        'ep_near_z': round(float(ep_near[0]), 3),
        'ep_near_y': round(float(ep_near[1]), 3),
        'ep_near_x': round(float(ep_near[2]), 3),
        'ep_far_z':  round(float(ep_far[0]),  3),
        'ep_far_y':  round(float(ep_far[1]),  3),
        'ep_far_x':  round(float(ep_far[2]),  3),
        'ep_dir_z':  round(float(ep_dir[0]),  4),
        'ep_dir_y':  round(float(ep_dir[1]),  4),
        'ep_dir_x':  round(float(ep_dir[2]),  4),
        'underseg_suspect':             underseg_suspect,
        # overseg_suspect_fragment set population-wide after all audits
        'integrity_status':             '',
        'reliability_score':            0.,
        'excluded_from_reliable_statistics': False,
    }


def _reliability_score(row, med_vox):
    if row['integrity_status'] == 'degenerate':
        return 0.0
    sc   = float(row['slab_continuity_score'])
    mc   = 1.0 - float(row['fraction_multicluster_slabs'])
    sz   = float(min(1.0, row['voxel_count'] / max(med_vox, 1)))
    base = 0.4*sc + 0.4*mc + 0.2*sz
    if row['underseg_suspect']:
        base *= 0.3
    elif row.get('overseg_suspect_fragment', False):
        base *= 0.5
    return round(float(np.clip(base, 0., 1.)), 4)


def run_instance_audit(img, labels, voxel, e_ref):
    """
    Stage 2 — Instance Integrity Audit.
    Returns a DataFrame with one row per label containing all audit metrics.
    Does NOT modify the image or labels.
    """
    log(f"\n[CAPE] -- Stage 2: Instance Integrity Audit ({len(labels)} labels) --")
    u, v  = _build_transverse_basis(e_ref)
    rows  = []
    total = len(labels)

    for i, lbl in enumerate(labels):
        if (i + 1) % 200 == 0:
            log(f"[CAPE]   Audited {i+1}/{total} ...")
        rows.append(_audit_one_fiber(lbl, img, voxel, e_ref, u, v))

    adf = pd.DataFrame(rows)

    # Population-level oversegmentation detection
    med_vox = float(np.median(adf['voxel_count']))
    valid_len = adf['projected_length_um'].replace(0, np.nan).dropna()
    med_len = float(np.median(valid_len)) if len(valid_len) > 0 else 1.0

    adf['overseg_suspect_fragment'] = (
        (adf['voxel_count']          < med_vox * OVEREG_MAX_VOXELS_RATIO) |
        (adf['projected_length_um']  < med_len * OVEREG_MAX_LENGTH_RATIO)
    ) & (~adf['underseg_suspect'])

    # Assign final integrity status
    def _status(row):
        if row['integrity_status'] == 'degenerate':
            return 'degenerate'
        if row['underseg_suspect']:
            return 'undersegmented_suspect'
        if row['overseg_suspect_fragment']:
            return 'oversegmented_suspect'
        return 'reliable'

    adf['integrity_status'] = adf.apply(_status, axis=1)
    adf['reliability_score'] = adf.apply(lambda r: _reliability_score(r, med_vox), axis=1)
    adf['excluded_from_reliable_statistics'] = adf['integrity_status'].isin(
        ['undersegmented_suspect', 'oversegmented_suspect', 'degenerate'])

    n_rel = int((adf['integrity_status'] == 'reliable').sum())
    n_und = int(adf['underseg_suspect'].sum())
    n_ov  = int(adf['overseg_suspect_fragment'].sum())
    n_deg = int((adf['integrity_status'] == 'degenerate').sum())
    log(f"[CAPE]   Audit complete: {n_rel} reliable | "
        f"{n_und} underseg-suspect | {n_ov} overseg-suspect | {n_deg} degenerate")
    log(f"[CAPE]   Inspect flagged labels in integrity_status_map.tif and instance_audit.csv")

    return adf


def detect_overseg_candidates(audit_df):
    """
    Diagnostic: identify pairs of fragment labels that may belong to the
    same physical fiber.  Written to overseg_merge_candidates.csv so the
    user can inspect and manually merge them in the instance map if needed.
    No repair is performed.
    """
    frags = audit_df[audit_df['overseg_suspect_fragment'] == True].copy()
    if len(frags) < 2:
        return []

    ep_near = frags[['ep_near_z', 'ep_near_y', 'ep_near_x']].values
    ep_far  = frags[['ep_far_z',  'ep_far_y',  'ep_far_x']].values
    ep_dir  = frags[['ep_dir_z',  'ep_dir_y',  'ep_dir_x']].values
    radii   = frags['equivalent_radius_um'].values
    lbls    = frags['label'].tolist()

    candidates = []
    n = len(frags)
    for i in range(n):
        for j in range(i + 1, n):
            gap = float(min(
                np.linalg.norm(ep_far[i]  - ep_near[j]),
                np.linalg.norm(ep_near[i] - ep_far[j]),
                np.linalg.norm(ep_near[i] - ep_near[j]),
                np.linalg.norm(ep_far[i]  - ep_far[j]),
            ))
            if gap > OVEREG_ENDPOINT_GAP_UM:
                continue
            di, dj = ep_dir[i], ep_dir[j]
            ni, nj = np.linalg.norm(di), np.linalg.norm(dj)
            if ni > 1e-9 and nj > 1e-9:
                cos_a = float(np.clip(abs(np.dot(di, dj)), 0., 1.))
                angle = float(np.degrees(np.arccos(cos_a)))
            else:
                angle = 180.
            if angle > OVEREG_ANGLE_DEG:
                continue
            r_max  = max(radii[i], radii[j], 1e-9)
            r_diff = abs(radii[i] - radii[j]) / r_max
            if r_diff > OVEREG_RADIUS_RATIO:
                continue
            candidates.append({
                'label_i':              lbls[i],
                'label_j':              lbls[j],
                'endpoint_gap_um':      round(gap, 3),
                'angle_mismatch_deg':   round(angle, 3),
                'radius_ratio_diff':    round(r_diff, 4),
            })
    return candidates


# ─────────────────────────────────────────────────────────────
# SPHERE SAMPLING  (self-referenced mode)
# ─────────────────────────────────────────────────────────────

def sample_upper_hemisphere(n):
    directions = []
    golden = (1.0 + np.sqrt(5.0)) / 2.0
    for i in range(n):
        theta = 2.0 * np.pi * i / golden
        phi   = np.arccos(1.0 - 2.0 * (i + 0.5) / n)
        if phi > np.pi / 2.0:
            phi = np.pi - phi
        e = np.array([np.cos(phi),
                      np.sin(phi) * np.cos(theta),
                      np.sin(phi) * np.sin(theta)])
        if e[0] < 0:
            e = -e
        directions.append(e / np.linalg.norm(e))
    return directions


def sample_cone_candidates(e_center, n, half_angle_deg):
    half_rad = np.radians(half_angle_deg)
    cos_max  = np.cos(half_rad)
    arb = np.array([1., 0., 0.]) if abs(e_center[0]) < 0.9 else np.array([0., 1., 0.])
    u_c = np.cross(e_center, arb); u_c /= np.linalg.norm(u_c)
    v_c = np.cross(e_center, u_c)
    golden = (1.0 + np.sqrt(5.0)) / 2.0
    cands  = []
    for i in range(n):
        cos_phi = 1.0 - (1.0 - cos_max) * (i + 0.5) / n
        phi     = np.arccos(np.clip(cos_phi, -1., 1.))
        theta   = 2.0 * np.pi * i / golden
        e = (np.cos(phi)*e_center
             + np.sin(phi)*np.cos(theta)*u_c
             + np.sin(phi)*np.sin(theta)*v_c)
        if e[0] < 0: e = -e
        norm = np.linalg.norm(e)
        if norm > 1e-10:
            cands.append(e / norm)
    return cands


def estimate_reference_direction(fiber_data):
    n_fibers = len(fiber_data)
    if n_fibers < MIN_SELF_REF_FIBERS:
        raise ValueError(
            f"Self-reference requires at least {MIN_SELF_REF_FIBERS} fibers; got {n_fibers}.")
    log(f"[CAPE]   {n_fibers} fibers for reference estimation.")

    global_cands = sample_upper_hemisphere(N_SPHERE_CANDIDATES)
    log(f"[CAPE]   Global sphere scan — {len(global_cands)} candidates ...")

    best_e = None; best_phi = np.inf; cand_rows = []; raw_phis = []
    for ci, e in enumerate(global_cands):
        if (ci + 1) % max(1, len(global_cands) // 5) == 0:
            log(f"[CAPE]   Global scan: {ci+1}/{len(global_cands)} ...")
        capes, _ = _valid_population_metrics(fiber_data, e, 'CAPE_i')
        phi_e    = float(np.median(capes)) if len(capes) >= MIN_SELF_REF_FIBERS else np.inf
        raw_phis.append(phi_e)
        ang_z = float(np.degrees(np.arccos(np.clip(abs(float(e[0])), 0., 1.))))
        cand_rows.append({'candidate_id': ci,
                          'dir_Z': round(float(e[0]), 8), 'dir_Y': round(float(e[1]), 8),
                          'dir_X': round(float(e[2]), 8), 'Phi_CAPE': phi_e,
                          'valid_fibers': int(len(capes)),
                          'angle_from_initial_direction_deg': None,
                          'angle_from_Z_deg': round(ang_z, 4)})
        if phi_e < best_phi:
            best_phi = phi_e; best_e = e.copy()

    if best_e is None or not np.isfinite(best_phi):
        raise ValueError("Self-reference failed: no valid candidate direction found.")

    e_initial = best_e.copy()
    for row in cand_rows:
        ec  = np.array([row['dir_Z'], row['dir_Y'], row['dir_X']], dtype=float)
        dot = float(np.clip(abs(np.dot(ec, e_initial)), 0., 1.))
        row['angle_from_initial_direction_deg'] = round(float(np.degrees(np.arccos(dot))), 4)

    init_capes, _ = _valid_population_metrics(fiber_data, e_initial, 'CAPE_i')
    phi_init_pop  = float(np.median(init_capes))
    log(f"[CAPE]   Initial ref: Z={e_initial[0]:.4f} Y={e_initial[1]:.4f} X={e_initial[2]:.4f}")

    e_current = e_initial.copy()
    n_iter = 0; angle_change = 0.; cumulative_change = 0.
    refinement_status = 'global_only'; n_fibers_final = len(init_capes)

    for iteration in range(MAX_REFINE_ITER):
        theta_values, theta_fibers = _valid_population_metrics(fiber_data, e_current, 'theta_deg')
        if len(theta_values) < MIN_SELF_REF_FIBERS:
            refinement_status = 'insufficient_valid_fibers'; break
        med = float(np.median(theta_values))
        mad = float(np.median(np.abs(theta_values - med)))
        accepted = [fd for fd, th in zip(theta_fibers, theta_values)
                    if th <= med + REFINE_OUTLIER_K * mad]
        if len(accepted) < MIN_SELF_REF_FIBERS:
            refinement_status = 'insufficient_inliers'; break
        cone_cands = sample_cone_candidates(e_current, N_SPHERE_CANDIDATES, CONE_HALF_ANGLE_DEG)
        if not cone_cands:
            refinement_status = 'no_cone_candidates'; break
        new_e = None; new_phi = np.inf
        for e in cone_cands:
            capes, _ = _valid_population_metrics(accepted, e, 'CAPE_i')
            if len(capes) < MIN_SELF_REF_FIBERS: continue
            phi_e = float(np.median(capes))
            if phi_e < new_phi: new_phi = phi_e; new_e = e.copy()
        if new_e is None:
            refinement_status = 'no_valid_refinement_candidate'; break
        step_dot         = float(np.clip(abs(np.dot(new_e, e_current)), 0., 1.))
        angle_change     = float(np.degrees(np.arccos(step_dot)))
        cumulative_dot   = float(np.clip(abs(np.dot(new_e, e_initial)), 0., 1.))
        cumulative_change = float(np.degrees(np.arccos(cumulative_dot)))
        n_iter = iteration + 1
        log(f"[CAPE]   Refinement iter {n_iter}: step={angle_change:.3f}° cumulative={cumulative_change:.3f}°")
        if cumulative_change > JUMP_GUARD_DEG:
            refinement_status = 'refinement_rejected_cumulative_drift'; break
        e_current = new_e; n_fibers_final = len(accepted); refinement_status = 'local_refined'
        if angle_change < CONVERGENCE_TOL_DEG:
            refinement_status = 'stable'
            log(f"[CAPE]   Converged after {n_iter} iteration(s)."); break

    e_ref = e_current
    final_capes, _ = _valid_population_metrics(fiber_data, e_ref, 'CAPE_i')
    phi_final_pop  = float(np.median(final_capes))
    dot_i2f        = float(np.clip(abs(np.dot(e_initial, e_ref)), 0., 1.))
    angle_i2f      = float(np.degrees(np.arccos(dot_i2f)))
    angle_from_z   = float(np.degrees(np.arccos(np.clip(abs(float(e_ref[0])), 0., 1.))))
    finite_phis    = sorted(v for v in raw_phis if np.isfinite(v))
    sep_ratio      = (finite_phis[1] / (finite_phis[0] + 1e-12)
                      if len(finite_phis) >= 2 else None)

    log(f"[CAPE]   Final ref: Z={e_ref[0]:.4f} Y={e_ref[1]:.4f} X={e_ref[2]:.4f}  "
        f"status={refinement_status}")

    return {
        'e_ref': e_ref, 'e_initial': e_initial,
        'n_iter': n_iter, 'angle_change_deg': angle_change,
        'cumulative_angle_change_deg': cumulative_change,
        'refinement_status': refinement_status,
        'initial_ref_Z': round(float(e_initial[0]), 6),
        'initial_ref_Y': round(float(e_initial[1]), 6),
        'initial_ref_X': round(float(e_initial[2]), 6),
        'final_ref_Z': round(float(e_ref[0]), 6),
        'final_ref_Y': round(float(e_ref[1]), 6),
        'final_ref_X': round(float(e_ref[2]), 6),
        'angle_initial_to_final_deg': round(angle_i2f, 4),
        'angle_final_to_Z_deg': round(angle_from_z, 4),
        'number_of_refinement_iterations': n_iter,
        'number_of_fibers_used_for_initial_search': int(len(init_capes)),
        'number_of_fibers_used_for_final_reference': int(n_fibers_final),
        'median_population_CAPE_initial': round(phi_init_pop, 8),
        'median_population_CAPE_final':   round(phi_final_pop, 8),
        'global_objective_separation_ratio': (round(float(sep_ratio), 6) if sep_ratio else None),
        'dominant_direction_confidence':     (round(float(sep_ratio), 6) if sep_ratio else None),
        'candidate_rows': cand_rows,
    }


# ─────────────────────────────────────────────────────────────
# COMPUTE CAPE FOR ALL FIBERS
# ─────────────────────────────────────────────────────────────

def compute_all_cape(img, labels, voxel, e_ref):
    vz, vy, vx = voxel
    dV = vz * vy * vx
    records = []; fiber_data = []
    rej_small = 0; rej_len = 0; rej_slabs = 0
    total = len(labels)

    for idx, lbl in enumerate(labels):
        if (idx + 1) % 500 == 0:
            log(f"[CAPE]   Processed {idx+1}/{total} ...")
        mask = img == lbl
        N    = int(mask.sum())
        if N < MIN_VOXELS:
            rej_small += 1
            records.append({'fiber_id': int(lbl), 'status': 'rejected',
                            'rejection_reason': f'voxel_count={N}<{MIN_VOXELS}',
                            'voxel_count': N}); continue

        zz, yy, xx = np.where(mask)
        coords   = np.column_stack([zz*vz, yy*vy, xx*vx]).astype(float)
        centroid = coords.mean(axis=0)
        y_k      = coords - centroid
        m        = compute_fiber_cape(y_k, e_ref)

        if m['L_proj'] < MIN_PROJ_LENGTH:
            rej_len += 1
            records.append({'fiber_id': int(lbl), 'status': 'rejected',
                            'rejection_reason': f'proj_length={m["L_proj"]:.4f}<{MIN_PROJ_LENGTH}',
                            'voxel_count': N, 'valid_slabs': int(m['n_valid_slabs'])}); continue

        if not m['cross_section_valid']:
            rej_slabs += 1
            records.append({'fiber_id': int(lbl), 'status': 'rejected',
                            'rejection_reason': f'valid_slabs={m["n_valid_slabs"]}<{MIN_VALID_SLABS}',
                            'voxel_count': N, 'projected_length_um': round(m['L_proj'], 4),
                            'valid_slabs': int(m['n_valid_slabs'])}); continue

        V_i = float(N * dV)
        records.append({
            'fiber_id':                int(lbl),
            'status':                  'accepted',
            'rejection_reason':        '',
            'voxel_count':             N,
            'volume_um3':              round(V_i, 4),
            'centroid_z':              round(float(centroid[0]), 4),
            'centroid_y':              round(float(centroid[1]), 4),
            'centroid_x':              round(float(centroid[2]), 4),
            'reference_dir_z':         round(float(e_ref[0]), 6),
            'reference_dir_y':         round(float(e_ref[1]), 6),
            'reference_dir_x':         round(float(e_ref[2]), 6),
            'projected_length_um':     round(m['L_proj'], 4),
            'total_transverse_spread': round(m['T_i'], 6),
            'cross_section_spread':    round(m['B_i'], 6),
            'corrected_deviation':     round(m['D_i'], 6),
            'axial_spread':            round(m['A_i'], 6),
            'CAPE_index':              round(m['CAPE_i'], 8),
            'theta_CAPE_deg':          round(m['theta_deg'], 4),
            'valid_slabs':             int(m['n_valid_slabs']),
        })
        fiber_data.append({'label': int(lbl), 'y_k': y_k, 'volume': V_i,
                           'L_proj': m['L_proj'], 'valid_slabs': int(m['n_valid_slabs'])})

    log(f"[CAPE]   Accepted: {len(fiber_data)} / {total}")
    log(f"[CAPE]   Rejected: voxels<{MIN_VOXELS}={rej_small}  "
        f"L_proj<{MIN_PROJ_LENGTH}µm={rej_len}  slabs={rej_slabs}")
    return records, fiber_data, rej_small, rej_len, rej_slabs


# ─────────────────────────────────────────────────────────────
# CLASSIFICATION
# ─────────────────────────────────────────────────────────────

def classify(df_acc):
    thetas = df_acc['theta_CAPE_deg'].to_numpy(dtype=float)
    for thr in sorted(THRESHOLDS_DEG):
        df_acc[f'rogue_{thr}deg'] = (thetas > thr).astype(int)
    if not USE_ADAPTIVE:
        log("[CAPE]   Adaptive thresholding disabled.")
        return df_acc, None
    med = float(np.median(thetas)); mad = float(np.median(np.abs(thetas - med)))
    thr_adaptive = med + ADAPTIVE_K * mad
    df_acc['rogue_adaptive']     = (thetas > thr_adaptive).astype(int)
    df_acc['adaptive_threshold'] = round(thr_adaptive, 4)
    log(f"[CAPE]   Adaptive threshold: {thr_adaptive:.2f}°  "
        f"(median={med:.2f}  MAD={mad:.2f}  k={ADAPTIVE_K})")
    return df_acc, thr_adaptive


# ─────────────────────────────────────────────────────────────
# MERGE CAPE RESULTS WITH AUDIT DATA
# ─────────────────────────────────────────────────────────────

def merge_cape_with_audit(df_acc, df_all, audit_df):
    """Attach audit columns to per-fiber CAPE DataFrames."""
    audit_cols = [
        'label', 'equivalent_radius_um',
        'fraction_multicluster_slabs', 'mean_clusters_per_slab',
        'slab_continuity_score',
        'ep_near_z', 'ep_near_y', 'ep_near_x',
        'ep_far_z',  'ep_far_y',  'ep_far_x',
        'ep_dir_z',  'ep_dir_y',  'ep_dir_x',
        'integrity_status', 'reliability_score',
        'excluded_from_reliable_statistics',
    ]
    avail      = [c for c in audit_cols if c in audit_df.columns]
    audit_slim = audit_df[avail].rename(columns={'label': 'fiber_id'})

    df_acc_m = df_acc.merge(audit_slim, on='fiber_id', how='left')
    df_all_m = df_all.merge(audit_slim, on='fiber_id', how='left')
    return df_acc_m, df_all_m


# ─────────────────────────────────────────────────────────────
# OUTPUT LABEL MAPS
# ─────────────────────────────────────────────────────────────

def save_label_maps(img, df_all, df_acc, primary_thr, audit_df, out):
    accepted_set = set(df_acc['fiber_id'].values)
    rejected_set = set(df_all.loc[df_all['status'] == 'rejected', 'fiber_id'].values)
    theta_map    = {int(r['fiber_id']): float(r['theta_CAPE_deg'])
                    for _, r in df_acc.iterrows()}
    rogue_col    = f'rogue_{primary_thr}deg'
    rogue_set    = set(df_acc.loc[
        df_acc.get(rogue_col, pd.Series(0, index=df_acc.index)) == 1,
        'fiber_id'].values)

    acc_map = np.zeros(img.shape, dtype=np.int32)
    rej_map = np.zeros(img.shape, dtype=np.uint8)
    rog_map = np.zeros(img.shape, dtype=np.uint8)
    sev_map = np.zeros(img.shape, dtype=np.float32)

    for lbl in accepted_set:
        mask = img == lbl
        acc_map[mask] = lbl
        sev_map[mask] = theta_map.get(lbl, 0.)
        rog_map[mask] = 2 if lbl in rogue_set else 1
    for lbl in rejected_set:
        rej_map[img == lbl] = 1

    _imsave(os.path.join(out, 'accepted_fibers.tif'),   acc_map)
    _imsave(os.path.join(out, 'rejected_fibers.tif'),   rej_map)
    _imsave(os.path.join(out, 'rogue_fibers.tif'),      rog_map)
    _imsave(os.path.join(out, 'CAPE_severity_map.tif'), sev_map)

    if 'rogue_adaptive' in df_acc.columns:
        adap_set = set(df_acc.loc[df_acc['rogue_adaptive'] == 1, 'fiber_id'].values)
        adap_map = np.zeros(img.shape, dtype=np.uint8)
        for lbl in accepted_set:
            adap_map[img == lbl] = 2 if lbl in adap_set else 1
        _imsave(os.path.join(out, 'rogue_adaptive.tif'), adap_map)

    # Integrity status overlay — open in Fiji to visually inspect flagged labels
    if audit_df is not None and 'integrity_status' in audit_df.columns:
        status_code = {
            'reliable':                1,
            'undersegmented_suspect':  2,
            'oversegmented_suspect':   3,
            'degenerate':              4,
        }
        rel_map = np.zeros(img.shape, dtype=np.uint8)
        for _, row in audit_df.iterrows():
            lbl  = int(row['label'])
            code = status_code.get(str(row.get('integrity_status', '')), 0)
            rel_map[img == lbl] = code
        _imsave(os.path.join(out, 'integrity_status_map.tif'), rel_map)
        log("[CAPE] Saved: integrity_status_map.tif  "
            "(1=reliable  2=underseg-suspect  3=overseg-suspect  4=degenerate)")

    log("[CAPE] Saved: accepted / rejected / rogue / severity TIFF maps")


# ─────────────────────────────────────────────────────────────
# SUMMARY
# ─────────────────────────────────────────────────────────────

def _rogue_stats(df, thrs, eps, prefix=''):
    thetas = df['theta_CAPE_deg'].to_numpy(dtype=float)
    vol    = df['volume_um3'].to_numpy(dtype=float)   if 'volume_um3'          in df.columns else np.ones(len(df))
    lproj  = df['projected_length_um'].to_numpy(dtype=float) if 'projected_length_um' in df.columns else np.ones(len(df))
    out    = {}
    for thr in sorted(thrs):
        col  = f'rogue_{thr}deg'
        is_r = df[col].to_numpy(dtype=bool) if col in df.columns else (thetas > thr)
        out[f'{prefix}n_rogue_{thr}deg']    = int(is_r.sum())
        out[f'{prefix}F_number_{thr}deg']   = round(float(is_r.mean()), 4)
        out[f'{prefix}F_volume_{thr}deg']   = round(float(vol[is_r].sum()/(vol.sum()+eps)), 4)
        out[f'{prefix}F_proj_len_{thr}deg'] = round(float(lproj[is_r].sum()/(lproj.sum()+eps)), 4)
    if USE_ADAPTIVE and 'rogue_adaptive' in df.columns:
        is_a = df['rogue_adaptive'].to_numpy(dtype=bool)
        out[f'{prefix}n_rogue_adaptive']    = int(is_a.sum())
        out[f'{prefix}F_number_adaptive']   = round(float(is_a.mean()), 4)
        out[f'{prefix}F_volume_adaptive']   = round(float(vol[is_a].sum()/(vol.sum()+eps)), 4)
        out[f'{prefix}F_proj_len_adaptive'] = round(float(lproj[is_a].sum()/(lproj.sum()+eps)), 4)
    return out


def save_summary(df_acc_all, df_acc_rel, df_all, n_raw, thr_adaptive,
                 e_ref, n_iter, conv_angle, audit_df, out, ref_result=None):

    def base_stats(df, prefix):
        t = df['theta_CAPE_deg'].to_numpy(dtype=float)
        return {
            f'{prefix}fibers':      len(df),
            f'{prefix}mean_theta':  round(float(np.mean(t)), 4),
            f'{prefix}median_theta': round(float(np.median(t)), 4),
            f'{prefix}p95_theta':   round(float(np.percentile(t, 95)), 4),
            f'{prefix}max_theta':   round(float(np.max(t)), 4),
        }

    summary = {
        'software_version': SOFTWARE_VERSION,
        'algorithm_mode':   ALGORITHM_MODE,
        'audit_mode':       AUDIT_MODE,
        'total_raw_labels': n_raw,
        'accepted_fibers':  len(df_acc_all),
        'rejected_fibers':  n_raw - len(df_acc_all),
        'reference_dir_z':  round(float(e_ref[0]), 6),
        'reference_dir_y':  round(float(e_ref[1]), 6),
        'reference_dir_x':  round(float(e_ref[2]), 6),
        'self_ref_iterations': n_iter,
        'self_ref_conv_angle_deg': round(conv_angle, 4) if conv_angle < 900 else None,
    }

    # All-fiber statistics
    summary.update(base_stats(df_acc_all, 'all_'))
    summary.update(_rogue_stats(df_acc_all, THRESHOLDS_DEG, EPSILON, prefix='all_'))

    # Reliable-fiber statistics
    if df_acc_rel is not None and len(df_acc_rel) > 0:
        summary.update(base_stats(df_acc_rel, 'reliable_'))
        summary.update(_rogue_stats(df_acc_rel, THRESHOLDS_DEG, EPSILON, prefix='reliable_'))
    else:
        summary['reliable_fibers'] = 0

    # Audit counts
    if audit_df is not None:
        summary['audit_n_reliable']         = int((audit_df['integrity_status'] == 'reliable').sum())
        summary['audit_n_underseg_suspect'] = int(audit_df['underseg_suspect'].sum())
        summary['audit_n_overseg_suspect']  = int(audit_df['overseg_suspect_fragment'].sum())
        summary['audit_n_excluded']         = int(audit_df['excluded_from_reliable_statistics'].sum())

    if USE_ADAPTIVE and thr_adaptive is not None:
        summary['adaptive_threshold_deg'] = round(float(thr_adaptive), 4)

    if ALGORITHM_MODE == 'self' and ref_result is not None:
        for key in ('initial_ref_Z', 'initial_ref_Y', 'initial_ref_X',
                    'final_ref_Z', 'final_ref_Y', 'final_ref_X',
                    'angle_initial_to_final_deg', 'angle_final_to_Z_deg',
                    'refinement_status', 'number_of_refinement_iterations',
                    'number_of_fibers_used_for_initial_search',
                    'number_of_fibers_used_for_final_reference',
                    'median_population_CAPE_initial', 'median_population_CAPE_final',
                    'global_objective_separation_ratio', 'dominant_direction_confidence'):
            summary[key] = ref_result.get(key)

    pd.DataFrame([summary]).to_csv(os.path.join(out, 'summary_CAPE.csv'), index=False)
    with open(os.path.join(out, 'summary_CAPE.json'), 'w', encoding='utf-8') as f:
        json.dump(summary, f, indent=2)
    log("[CAPE] Saved: summary_CAPE.csv  summary_CAPE.json")
    return summary


# ─────────────────────────────────────────────────────────────
# PLOTS — CAPE
# ─────────────────────────────────────────────────────────────

_BG  = '#FFFDF8'
_ORG = '#F56600'
_PRP = '#522D80'
_thrs_colors = lambda: plt.cm.plasma(np.linspace(0.15, 0.85, len(THRESHOLDS_DEG)))


def save_plots(df_acc_all, df_acc_rel, thr_adaptive, plots_dir):
    thetas_all = df_acc_all['theta_CAPE_deg'].values
    thrs = sorted(THRESHOLDS_DEG)
    cols = list(_thrs_colors())
    has_rel = (df_acc_rel is not None and len(df_acc_rel) > 0
               and len(df_acc_rel) < len(df_acc_all))

    # ── 1. Histogram — all fibers, single panel ───────────────
    fig, ax = plt.subplots(figsize=(11, 6), dpi=PLOT_DPI)
    fig.patch.set_facecolor(_BG); ax.set_facecolor(_BG)
    ax.hist(thetas_all, bins=HIST_BINS, color=_ORG, edgecolor='white',
            linewidth=0.5, alpha=0.88)
    for thr, tc in zip(thrs, cols):
        pct = np.mean(thetas_all <= thr) * 100
        ax.axvline(thr, color=tc, linestyle='--', linewidth=2,
                   label=f'{thr}°  →  {pct:.1f}% aligned')
    if USE_ADAPTIVE and thr_adaptive is not None:
        ax.axvline(thr_adaptive, color='black', linestyle=':', linewidth=2,
                   label=f'Adaptive {thr_adaptive:.1f}°')
    ax.set_xlabel('theta_CAPE (degrees)', fontsize=13)
    ax.set_ylabel('Number of Fibers', fontsize=13)
    ax.set_title(f'CAPE-RFQ: theta_CAPE Distribution\n(All Fibers, n={len(thetas_all)})',
                 fontsize=13, fontweight='bold', color='#3E1C00')
    ax.legend(fontsize=9, framealpha=0.8)
    ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    fig.savefig(os.path.join(plots_dir, 'cape_histogram.png'), dpi=PLOT_DPI)
    plt.close(fig); log("[CAPE] Saved: plots/cape_histogram.png")

    # ── 2. CDF — all fibers only ──────────────────────────────
    fig, ax = plt.subplots(figsize=(11, 6), dpi=PLOT_DPI)
    fig.patch.set_facecolor(_BG); ax.set_facecolor(_BG)
    sa  = np.sort(thetas_all)
    cdf = np.arange(1, len(sa)+1) / len(sa) * 100
    ax.plot(sa, cdf, color=_ORG, linewidth=2.5, label=f'All fibers (n={len(thetas_all)})')
    ax.fill_between(sa, cdf, alpha=0.12, color=_ORG)
    for thr, tc in zip(thrs, cols):
        pct = float(np.interp(thr, sa, cdf))
        ax.axvline(thr, color=tc, linestyle='--', linewidth=1.8)
        ax.plot(thr, pct, 'o', color=tc, markersize=7)
        ax.annotate(f'{pct:.1f}%', xy=(thr, pct), xytext=(thr+0.4, pct+2),
                    fontsize=9, color=tc, fontweight='bold')
    if USE_ADAPTIVE and thr_adaptive is not None:
        ax.axvline(thr_adaptive, color='black', linestyle=':', linewidth=2)
    ax.set_xlabel('theta_CAPE (degrees)', fontsize=13)
    ax.set_ylabel('Cumulative % of Fibers', fontsize=13)
    ax.set_title('CAPE-RFQ: CDF of theta_CAPE\n(All Fibers)',
                 fontsize=15, fontweight='bold', color='#3E1C00')
    ax.set_ylim(0, 105); ax.grid(True, alpha=0.25, linestyle=':')
    ax.legend(fontsize=10, framealpha=0.8)
    ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    fig.savefig(os.path.join(plots_dir, 'cape_cdf.png'), dpi=PLOT_DPI)
    plt.close(fig); log("[CAPE] Saved: plots/cape_cdf.png")

    # ── 3. Rogue fraction bar — all fibers only ───────────────
    fracs_all = [np.mean(thetas_all > t) * 100 for t in thrs]
    fig, ax   = plt.subplots(figsize=(10, 5), dpi=PLOT_DPI)
    fig.patch.set_facecolor(_BG); ax.set_facecolor(_BG)
    x = np.arange(len(thrs))
    bars = ax.bar(x, fracs_all,
                  color=[plt.cm.RdYlGn_r(f/100) for f in fracs_all],
                  edgecolor='#5C3317', linewidth=0.8)
    for bar, frac in zip(bars, fracs_all):
        ax.text(bar.get_x()+bar.get_width()/2, bar.get_height()+0.8,
                f'{frac:.1f}%', ha='center', fontsize=10, fontweight='bold', color='#3E1C00')
    ax.set_xticks(x); ax.set_xticklabels([f'>{t}°' for t in thrs], fontsize=12)
    ax.set_title('CAPE-RFQ: Rogue Fiber Fraction\n(All Fibers)',
                 fontsize=14, fontweight='bold', color='#3E1C00')
    ax.set_ylabel('% Fibers Rogue', fontsize=12)
    ax.set_ylim(0, max(fracs_all + [10]) * 1.3)
    ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    fig.savefig(os.path.join(plots_dir, 'cape_threshold_summary.png'), dpi=PLOT_DPI)
    plt.close(fig); log("[CAPE] Saved: plots/cape_threshold_summary.png")

    # ── Reliable-fiber dedicated plots → separate subfolder ───
    if has_rel:
        rel_dir = os.path.join(plots_dir, 'reliable_fibers')
        os.makedirs(rel_dir, exist_ok=True)
        _save_reliable_plots(df_acc_rel, thrs, cols, thr_adaptive, rel_dir)

    # ── 4. T_i / B_i / D_i comparison ────────────────────────
    fig, ax = plt.subplots(figsize=(11, 6), dpi=PLOT_DPI)
    fig.patch.set_facecolor(_BG); ax.set_facecolor(_BG)
    si = np.argsort(thetas_all); x = np.arange(len(thetas_all))
    ax.plot(x, df_acc_all['total_transverse_spread'].values[si],
            color='#2196F3', linewidth=1.2, label='T_i (total transverse spread)', alpha=0.8)
    ax.plot(x, df_acc_all['cross_section_spread'].values[si],
            color='#4CAF50', linewidth=1.2, label='B_i (cross-section spread)', alpha=0.8)
    ax.plot(x, df_acc_all['corrected_deviation'].values[si],
            color='#F44336', linewidth=1.5, label='D_i = T_i - B_i (corrected deviation)')
    ax.set_xlabel('Fibers (sorted by theta_CAPE)', fontsize=12)
    ax.set_ylabel('Spread (µm²)', fontsize=12)
    ax.set_title('T_i vs B_i vs D_i  (cross-section correction effect)',
                 fontsize=14, fontweight='bold', color='#3E1C00')
    ax.legend(fontsize=10, framealpha=0.85); ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    fig.savefig(os.path.join(plots_dir, 'cape_TBD_comparison.png'), dpi=PLOT_DPI)
    plt.close(fig); log("[CAPE] Saved: plots/cape_TBD_comparison.png")

    # ── 5. Scatter: projected length vs theta ─────────────────
    fig, ax = plt.subplots(figsize=(9, 6), dpi=PLOT_DPI)
    fig.patch.set_facecolor(_BG); ax.set_facecolor(_BG)
    sc = ax.scatter(df_acc_all['projected_length_um'].values, thetas_all,
                    c=thetas_all, cmap='RdYlGn_r', alpha=0.65, s=14, edgecolors='none')
    plt.colorbar(sc, ax=ax, label='theta_CAPE (deg)')
    ax.set_xlabel('Projected Length (µm)', fontsize=12)
    ax.set_ylabel('theta_CAPE (degrees)', fontsize=12)
    ax.set_title('Projected Length vs theta_CAPE', fontsize=14, fontweight='bold', color='#3E1C00')
    ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    fig.savefig(os.path.join(plots_dir, 'scatter_length_vs_theta.png'), dpi=PLOT_DPI)
    plt.close(fig); log("[CAPE] Saved: plots/scatter_length_vs_theta.png")

    # ── 6. Scatter: volume vs theta ───────────────────────────
    fig, ax = plt.subplots(figsize=(9, 6), dpi=PLOT_DPI)
    fig.patch.set_facecolor(_BG); ax.set_facecolor(_BG)
    sc = ax.scatter(df_acc_all['volume_um3'].values, thetas_all,
                    c=thetas_all, cmap='RdYlGn_r', alpha=0.65, s=14, edgecolors='none')
    plt.colorbar(sc, ax=ax, label='theta_CAPE (deg)')
    ax.set_xlabel('Volume (µm³)', fontsize=12); ax.set_ylabel('theta_CAPE (degrees)', fontsize=12)
    ax.set_title('Volume vs theta_CAPE', fontsize=14, fontweight='bold', color='#3E1C00')
    ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    fig.savefig(os.path.join(plots_dir, 'scatter_volume_vs_theta.png'), dpi=PLOT_DPI)
    plt.close(fig); log("[CAPE] Saved: plots/scatter_volume_vs_theta.png")

    # ── 7. 3D severity ────────────────────────────────────────
    try:
        from mpl_toolkits.mplot3d import Axes3D  # noqa
        max_t = max(float(np.percentile(thetas_all, 98)), 20.)
        BG3 = '#0A0A1E'; FG3 = '#E8E8FF'
        fig = plt.figure(figsize=(12, 9), dpi=PLOT_DPI); fig.patch.set_facecolor(BG3)
        ax3 = fig.add_subplot(111, projection='3d'); ax3.set_facecolor('#0D0D28')
        sc3 = ax3.scatter(df_acc_all['centroid_x'].values,
                          df_acc_all['centroid_y'].values,
                          df_acc_all['centroid_z'].values,
                          c=thetas_all, cmap='RdYlGn_r', vmin=0, vmax=max_t,
                          s=np.clip(df_acc_all['projected_length_um'].values*2, 10, 200),
                          alpha=0.88, edgecolors='none')
        cb = fig.colorbar(sc3, ax=ax3, shrink=0.6, pad=0.1)
        cb.set_label('theta_CAPE (deg)', color=FG3, fontsize=10)
        cb.ax.yaxis.set_tick_params(color=FG3)
        plt.setp(cb.ax.yaxis.get_ticklabels(), color=FG3)
        for lbl_ax, setter in [(ax3.set_xlabel,'X'), (ax3.set_ylabel,'Y'), (ax3.set_zlabel,'Z')]:
            lbl_ax(f'{setter} (µm)', color=FG3, fontsize=8)
        ax3.tick_params(colors=FG3, labelsize=6)
        ax3.set_title('3D CAPE Severity Map', color=FG3, fontsize=11, fontweight='bold')
        ax3.view_init(elev=25, azim=-55)
        plt.tight_layout()
        fig.savefig(os.path.join(plots_dir, 'cape_3d_severity.png'),
                    dpi=PLOT_DPI, facecolor=BG3, bbox_inches='tight')
        plt.close(fig); log("[CAPE] Saved: plots/cape_3d_severity.png")
    except Exception as exc:
        log(f"[CAPE]   3D plot skipped: {exc}")


def _save_reliable_plots(df_rel, thrs, cols, thr_adaptive, rel_dir):
    """
    Dedicated histogram, CDF, and rogue-fraction plots for reliable fibers only.
    Saved into plots/reliable_fibers/ so they are completely separate from
    the all-fiber plots in plots/.
    """
    plots_dir = rel_dir
    thetas = df_rel['theta_CAPE_deg'].values
    n      = len(thetas)

    # ── R1. Histogram — reliable fibers ───────────────────────
    fig, ax = plt.subplots(figsize=(11, 6), dpi=PLOT_DPI)
    fig.patch.set_facecolor(_BG); ax.set_facecolor(_BG)
    ax.hist(thetas, bins=HIST_BINS, color=_PRP, edgecolor='white',
            linewidth=0.5, alpha=0.88)
    for thr, tc in zip(thrs, cols):
        pct = np.mean(thetas <= thr) * 100
        ax.axvline(thr, color=tc, linestyle='--', linewidth=2,
                   label=f'{thr}°  →  {pct:.1f}% aligned')
    if USE_ADAPTIVE and thr_adaptive is not None:
        ax.axvline(thr_adaptive, color='black', linestyle=':', linewidth=2,
                   label=f'Adaptive {thr_adaptive:.1f}°')
    ax.set_xlabel('theta_CAPE (degrees)', fontsize=13)
    ax.set_ylabel('Number of Fibers', fontsize=13)
    ax.set_title(f'CAPE-RFQ: theta_CAPE Distribution\n(Reliable Fibers Only, n={n})',
                 fontsize=13, fontweight='bold', color='#3E1C00')
    ax.legend(fontsize=9, framealpha=0.8)
    ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    fig.savefig(os.path.join(plots_dir, 'cape_histogram_reliable_fibers.png'), dpi=PLOT_DPI)
    plt.close(fig); log("[CAPE] Saved: plots/cape_histogram_reliable_fibers.png")

    # ── R2. CDF — reliable fibers ─────────────────────────────
    fig, ax = plt.subplots(figsize=(11, 6), dpi=PLOT_DPI)
    fig.patch.set_facecolor(_BG); ax.set_facecolor(_BG)
    sa  = np.sort(thetas)
    cdf = np.arange(1, n+1) / n * 100
    ax.plot(sa, cdf, color=_PRP, linewidth=2.5, label=f'Reliable fibers (n={n})')
    ax.fill_between(sa, cdf, alpha=0.12, color=_PRP)
    for thr, tc in zip(thrs, cols):
        pct = float(np.interp(thr, sa, cdf))
        ax.axvline(thr, color=tc, linestyle='--', linewidth=1.8)
        ax.plot(thr, pct, 'o', color=tc, markersize=7)
        ax.annotate(f'{pct:.1f}%', xy=(thr, pct), xytext=(thr+0.4, pct+2),
                    fontsize=9, color=tc, fontweight='bold')
    if USE_ADAPTIVE and thr_adaptive is not None:
        ax.axvline(thr_adaptive, color='black', linestyle=':', linewidth=2)
    ax.set_xlabel('theta_CAPE (degrees)', fontsize=13)
    ax.set_ylabel('Cumulative % of Fibers', fontsize=13)
    ax.set_title('CAPE-RFQ: CDF of theta_CAPE\n(Reliable Fibers Only)',
                 fontsize=15, fontweight='bold', color='#3E1C00')
    ax.set_ylim(0, 105); ax.grid(True, alpha=0.25, linestyle=':')
    ax.legend(fontsize=10, framealpha=0.8)
    ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    fig.savefig(os.path.join(plots_dir, 'cape_cdf_reliable_fibers.png'), dpi=PLOT_DPI)
    plt.close(fig); log("[CAPE] Saved: plots/cape_cdf_reliable_fibers.png")

    # ── R3. Rogue fraction bar — reliable fibers ──────────────
    fracs = [np.mean(thetas > t) * 100 for t in thrs]
    fig, ax = plt.subplots(figsize=(10, 5), dpi=PLOT_DPI)
    fig.patch.set_facecolor(_BG); ax.set_facecolor(_BG)
    x = np.arange(len(thrs))
    bars = ax.bar(x, fracs,
                  color=[plt.cm.RdYlGn_r(f/100) for f in fracs],
                  edgecolor='#3E1C00', linewidth=0.8)
    for bar, frac in zip(bars, fracs):
        ax.text(bar.get_x()+bar.get_width()/2, bar.get_height()+0.8,
                f'{frac:.1f}%', ha='center', fontsize=10, fontweight='bold', color='#3E1C00')
    ax.set_xticks(x); ax.set_xticklabels([f'>{t}°' for t in thrs], fontsize=12)
    ax.set_title('CAPE-RFQ: Rogue Fiber Fraction\n(Reliable Fibers Only)',
                 fontsize=14, fontweight='bold', color='#3E1C00')
    ax.set_ylabel('% Fibers Rogue', fontsize=12)
    ax.set_ylim(0, max(fracs + [10]) * 1.3)
    ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    fig.savefig(os.path.join(plots_dir, 'cape_rogue_fractions_reliable_fibers.png'), dpi=PLOT_DPI)
    plt.close(fig); log("[CAPE] Saved: plots/cape_rogue_fractions_reliable_fibers.png")


# ─────────────────────────────────────────────────────────────
# PLOTS — INTEGRITY AUDIT
# ─────────────────────────────────────────────────────────────

_STATUS_ORDER  = ['reliable', 'undersegmented_suspect', 'oversegmented_suspect', 'degenerate']
_STATUS_COLORS = {'reliable': '#2E7D32', 'undersegmented_suspect': '#E65100',
                  'oversegmented_suspect': '#1565C0', 'degenerate': '#757575'}


def save_audit_plots(audit_df, df_acc_all, df_acc_rel, plots_dir):
    if audit_df is None or len(audit_df) == 0:
        return
    log("[CAPE] Saving audit plots ...")

    # ── A1. Label count by integrity status ───────────────────
    fig, ax = plt.subplots(figsize=(9, 5), dpi=PLOT_DPI)
    fig.patch.set_facecolor(_BG); ax.set_facecolor(_BG)
    counts  = {s: int((audit_df['integrity_status'] == s).sum()) for s in _STATUS_ORDER}
    present = [(s, counts[s]) for s in _STATUS_ORDER if counts[s] > 0]
    if present:
        lbls_s, vals = zip(*present)
        bars = ax.bar(range(len(vals)), vals,
                      color=[_STATUS_COLORS.get(l, '#999') for l in lbls_s],
                      edgecolor='white', linewidth=0.8)
        for bar, v in zip(bars, vals):
            ax.text(bar.get_x()+bar.get_width()/2, bar.get_height()+0.3,
                    str(v), ha='center', fontsize=11, fontweight='bold')
        ax.set_xticks(range(len(vals)))
        ax.set_xticklabels([l.replace('_', '\n') for l in lbls_s], fontsize=9)
    ax.set_title('Instance Integrity Audit — Label Counts by Status',
                 fontsize=13, fontweight='bold', color='#3E1C00')
    ax.set_ylabel('Number of Labels', fontsize=11)
    ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    fig.savefig(os.path.join(plots_dir, 'audit_label_counts.png'), dpi=PLOT_DPI)
    plt.close(fig); log("[CAPE] Saved: plots/audit_label_counts.png")

    # ── A2. Reliability score distribution ───────────────────
    fig, ax = plt.subplots(figsize=(9, 5), dpi=PLOT_DPI)
    fig.patch.set_facecolor(_BG); ax.set_facecolor(_BG)
    for status in _STATUS_ORDER:
        sub = audit_df[audit_df['integrity_status'] == status]['reliability_score']
        if len(sub) > 0:
            ax.hist(sub, bins=20, alpha=0.7, color=_STATUS_COLORS.get(status, '#999'),
                    label=f'{status} (n={len(sub)})', edgecolor='white', linewidth=0.5)
    ax.set_xlabel('Reliability Score', fontsize=12)
    ax.set_ylabel('Label Count', fontsize=12)
    ax.set_title('Reliability Score Distribution by Integrity Status',
                 fontsize=12, fontweight='bold', color='#3E1C00')
    ax.legend(fontsize=9, framealpha=0.8); ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    fig.savefig(os.path.join(plots_dir, 'audit_reliability_histogram.png'), dpi=PLOT_DPI)
    plt.close(fig); log("[CAPE] Saved: plots/audit_reliability_histogram.png")

    # ── A3. CAPE angle vs reliability score ───────────────────
    if df_acc_all is not None and len(df_acc_all) > 0 and 'reliability_score' in df_acc_all.columns:
        fig, ax = plt.subplots(figsize=(9, 6), dpi=PLOT_DPI)
        fig.patch.set_facecolor(_BG); ax.set_facecolor(_BG)
        for status in _STATUS_ORDER:
            sub = df_acc_all[df_acc_all.get('integrity_status', pd.Series()) == status]
            if len(sub) > 0:
                ax.scatter(sub['theta_CAPE_deg'], sub['reliability_score'],
                           color=_STATUS_COLORS.get(status, '#999'), alpha=0.75, s=18,
                           label=f'{status} (n={len(sub)})', edgecolors='none')
        ax.set_xlabel('theta_CAPE (degrees)', fontsize=12)
        ax.set_ylabel('Reliability Score', fontsize=12)
        ax.set_title('CAPE Angle vs Reliability Score',
                     fontsize=13, fontweight='bold', color='#3E1C00')
        ax.legend(fontsize=9, framealpha=0.8); ax.spines[['top', 'right']].set_visible(False)
        plt.tight_layout()
        fig.savefig(os.path.join(plots_dir, 'audit_cape_vs_reliability.png'), dpi=PLOT_DPI)
        plt.close(fig); log("[CAPE] Saved: plots/audit_cape_vs_reliability.png")

    # ── A4. Comparison distributions → reliable_fibers/ subfolder ─
    if (df_acc_all is not None and len(df_acc_all) > 0 and
            df_acc_rel is not None and len(df_acc_rel) > 0 and
            len(df_acc_rel) < len(df_acc_all)):
        rel_dir = os.path.join(plots_dir, 'reliable_fibers')
        os.makedirs(rel_dir, exist_ok=True)
        bins = np.linspace(0, max(df_acc_all['theta_CAPE_deg'].max(), 5), HIST_BINS)

        # All-fiber comparison
        fig, ax = plt.subplots(figsize=(11, 6), dpi=PLOT_DPI)
        fig.patch.set_facecolor(_BG); ax.set_facecolor(_BG)
        ax.hist(df_acc_all['theta_CAPE_deg'], bins=bins, color=_ORG, alpha=0.88,
                edgecolor='white', linewidth=0.4)
        mean_all = df_acc_all['theta_CAPE_deg'].mean()
        ax.axvline(mean_all, color='#3E1C00', lw=2, ls='--', label=f'Mean = {mean_all:.1f}°')
        ax.set_xlabel('theta_CAPE (degrees)', fontsize=12)
        ax.set_ylabel('Fiber Count', fontsize=12)
        ax.set_title(f'CAPE Distribution — All Fibers (n={len(df_acc_all)})',
                     fontsize=13, fontweight='bold', color='#3E1C00')
        ax.legend(fontsize=10, framealpha=0.85); ax.spines[['top', 'right']].set_visible(False)
        plt.tight_layout()
        fig.savefig(os.path.join(rel_dir, 'audit_comparison_all_fibers.png'), dpi=PLOT_DPI)
        plt.close(fig); log("[CAPE] Saved: plots/reliable_fibers/audit_comparison_all_fibers.png")

        # Reliable-fiber comparison
        fig, ax = plt.subplots(figsize=(11, 6), dpi=PLOT_DPI)
        fig.patch.set_facecolor(_BG); ax.set_facecolor(_BG)
        ax.hist(df_acc_rel['theta_CAPE_deg'], bins=bins, color=_PRP, alpha=0.88,
                edgecolor='white', linewidth=0.4)
        mean_rel = df_acc_rel['theta_CAPE_deg'].mean()
        ax.axvline(mean_rel, color='white', lw=2, ls='--', label=f'Mean = {mean_rel:.1f}°')
        ax.set_xlabel('theta_CAPE (degrees)', fontsize=12)
        ax.set_ylabel('Fiber Count', fontsize=12)
        ax.set_title(f'CAPE Distribution — Reliable Fibers Only (n={len(df_acc_rel)})',
                     fontsize=13, fontweight='bold', color='#3E1C00')
        ax.legend(fontsize=10, framealpha=0.85); ax.spines[['top', 'right']].set_visible(False)
        plt.tight_layout()
        fig.savefig(os.path.join(rel_dir, 'audit_comparison_reliable_fibers.png'), dpi=PLOT_DPI)
        plt.close(fig); log("[CAPE] Saved: plots/reliable_fibers/audit_comparison_reliable_fibers.png")

    # ── A5. Multi-cluster slab fraction histogram ─────────────
    fig, ax = plt.subplots(figsize=(9, 5), dpi=PLOT_DPI)
    fig.patch.set_facecolor(_BG); ax.set_facecolor(_BG)
    ax.hist(audit_df['fraction_multicluster_slabs'], bins=25,
            color=_ORG, edgecolor='white', linewidth=0.5, alpha=0.85)
    ax.axvline(UNDEREG_FRAC_THRESHOLD, color='red', linewidth=2, linestyle='--',
               label=f'Underseg threshold = {UNDEREG_FRAC_THRESHOLD:.2f}')
    ax.set_xlabel('Fraction of Slabs with ≥ 2 Transverse Clusters', fontsize=11)
    ax.set_ylabel('Label Count', fontsize=11)
    ax.set_title('Undersegmentation Indicator: Multi-Cluster Slab Fraction',
                 fontsize=12, fontweight='bold', color='#3E1C00')
    ax.legend(fontsize=10); ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    fig.savefig(os.path.join(plots_dir, 'audit_multicluster_fraction.png'), dpi=PLOT_DPI)
    plt.close(fig); log("[CAPE] Saved: plots/audit_multicluster_fraction.png")


# ─────────────────────────────────────────────────────────────
# QC REPORT
# ─────────────────────────────────────────────────────────────

def write_qc_report(summary, img_shape, voxel, e_ref, elapsed, out):
    n_all = summary.get('all_fibers', summary.get('accepted_fibers', '?'))
    n_rel = summary.get('reliable_fibers', '?')
    lines = [
        "=" * 70,
        f"  CAPE-RFQ v{SOFTWARE_VERSION}  —  "
        f"{'Known-Reference' if ALGORITHM_MODE=='known' else 'Self-Referenced'} Mode",
        f"  Clemson University  |  Raj Kumar",
        "=" * 70,
        f"Date/Time        : {time.strftime('%Y-%m-%d %H:%M:%S')}",
        f"Runtime          : {elapsed:.1f} s", "",
        "--- Inputs ---",
        f"Label map        : {INPUT_LABELMAP}",
        f"Output dir       : {OUTPUT_DIR}",
        f"Volume shape     : {img_shape}",
        f"Voxel spacing    : {voxel[2]:.4f} x {voxel[1]:.4f} x {voxel[0]:.4f}  µm (X,Y,Z)",
        f"Algorithm mode   : {ALGORITHM_MODE.upper()}",
        f"Audit mode       : {AUDIT_MODE.upper()}",
        f"Reference dir    : Z={e_ref[0]:.4f}  Y={e_ref[1]:.4f}  X={e_ref[2]:.4f}",
        "",
        "--- Instance Integrity Audit ---",
        f"Total raw labels       : {summary['total_raw_labels']}",
        f"Reliable               : {summary.get('audit_n_reliable', '?')}",
        f"Underseg-suspect       : {summary.get('audit_n_underseg_suspect', '?')}",
        f"Overseg-suspect        : {summary.get('audit_n_overseg_suspect', '?')}",
        f"Excluded from reliable : {summary.get('audit_n_excluded', '?')}",
        f"  -> Inspect integrity_status_map.tif and instance_audit.csv",
        f"  -> Fix the instance map and re-run for final publication results.",
        "",
        "--- CAPE-RFQ: All Fibers ---",
        f"Accepted  : {summary['accepted_fibers']}",
        f"Rejected  : {summary['rejected_fibers']}",
        f"Mean theta_CAPE   : {summary.get('all_mean_theta', '?')} deg",
        f"Median theta_CAPE : {summary.get('all_median_theta', '?')} deg",
        f"P95 theta_CAPE    : {summary.get('all_p95_theta', '?')} deg",
        "",
        "--- CAPE-RFQ: Reliable Fibers ---",
        f"Reliable  : {n_rel}",
        f"Mean theta_CAPE   : {summary.get('reliable_mean_theta', '?')} deg",
        f"Median theta_CAPE : {summary.get('reliable_median_theta', '?')} deg",
        f"P95 theta_CAPE    : {summary.get('reliable_p95_theta', '?')} deg",
        "",
        "--- Rogue Fractions (All Fibers) ---",
    ]
    for thr in sorted(THRESHOLDS_DEG):
        k = f'all_F_number_{thr}deg'
        if k in summary:
            lines.append(f"  > {thr:2d}°: F_N={summary[k]:.4f}  "
                         f"N={summary.get(f'all_n_rogue_{thr}deg','?')}")
    lines += ["", "--- Rogue Fractions (Reliable Fibers) ---"]
    for thr in sorted(THRESHOLDS_DEG):
        k = f'reliable_F_number_{thr}deg'
        if k in summary:
            lines.append(f"  > {thr:2d}°: F_N={summary[k]:.4f}  "
                         f"N={summary.get(f'reliable_n_rogue_{thr}deg','?')}")
    lines += ["", "=" * 70, f"  Results -> {OUTPUT_DIR}", "=" * 70]
    with open(os.path.join(out, 'QC_report_CAPE.txt'), 'w', encoding='utf-8') as f:
        f.write('\n'.join(lines))
    log("[CAPE] Saved: QC_report_CAPE.txt")


# ─────────────────────────────────────────────────────────────
# MAIN
# ─────────────────────────────────────────────────────────────

def main():
    start     = time.time()
    mode_name = 'Known-Reference' if ALGORITHM_MODE == 'known' else 'Self-Referenced'
    log("=" * 64)
    log(f"   CAPE-RFQ v{SOFTWARE_VERSION}  —  {mode_name} Mode")
    log(f"   Clemson University  |  Raj Kumar")
    log("=" * 64)
    log(f"Audit mode: {AUDIT_MODE.upper()}  |  N_SLABS={N_SLABS}  ROBUST={ROBUST_METHOD}")

    validate_parameters()
    if not INPUT_LABELMAP or not os.path.isfile(INPUT_LABELMAP):
        raise FileNotFoundError("Instance label map is mandatory and must exist.")

    os.makedirs(OUTPUT_DIR, exist_ok=True)
    plots_dir = os.path.join(OUTPUT_DIR, 'plots')
    os.makedirs(plots_dir, exist_ok=True)
    save_run_configuration(OUTPUT_DIR)

    voxel = (VOXEL_SIZE_Z, VOXEL_SIZE_Y, VOXEL_SIZE_X)

    # ── Load label map ────────────────────────────────────────
    img, labels = load_labelmap(INPUT_LABELMAP)
    n_raw = len(labels)

    # ── Determine reference direction ─────────────────────────
    n_iter = 0; conv_angle = 999.; ref_result = None

    if ALGORITHM_MODE == 'known':
        e_raw = np.array([REF_DIR_Z, REF_DIR_Y, REF_DIR_X], dtype=float)
        norm  = np.linalg.norm(e_raw)
        if norm < 1e-10:
            log("[CAPE] ERROR: Reference direction vector is zero."); sys.exit(1)
        e_ref = e_raw / norm
        log(f"\n[CAPE] Known reference (Z,Y,X): {e_ref.round(4)}")

    else:
        log("\n[CAPE] -- Stage 1A: Extract fiber clouds ----------------")
        vz, vy, vx = voxel
        fiber_data_raw = []; pre_rej = 0
        for lbl in labels:
            mask = img == lbl; N = int(mask.sum())
            if N < MIN_VOXELS:
                pre_rej += 1; continue
            zz, yy, xx = np.where(mask)
            coords = np.column_stack([zz*vz, yy*vy, xx*vx]).astype(float)
            y_k    = coords - coords.mean(axis=0)
            fiber_data_raw.append({'label': int(lbl), 'y_k': y_k,
                                   'volume': float(N*vz*vy*vx)})
        log(f"[CAPE]   Pre-filtered: {len(fiber_data_raw)} fibers  (rejected: {pre_rej})")

        log("\n[CAPE] -- Stage 1B: Self-reference estimation -----------")
        ref_result  = estimate_reference_direction(fiber_data_raw)
        e_ref       = ref_result['e_ref']
        n_iter      = ref_result['number_of_refinement_iterations']
        conv_angle  = ref_result['angle_change_deg']
        pd.DataFrame(ref_result['candidate_rows']).to_csv(
            os.path.join(OUTPUT_DIR, 'self_ref_candidate_objective.csv'), index=False)
        log("[CAPE] Saved: self_ref_candidate_objective.csv")

    # ── Stage 2: Instance Integrity Audit ─────────────────────
    audit_df = run_instance_audit(img, labels, voxel, e_ref)
    audit_df.to_csv(os.path.join(OUTPUT_DIR, 'instance_audit.csv'), index=False)
    log("[CAPE] Saved: instance_audit.csv")

    # Overseg candidate diagnostic (informational only — no repair)
    overseg_candidates = detect_overseg_candidates(audit_df)
    if overseg_candidates:
        pd.DataFrame(overseg_candidates).to_csv(
            os.path.join(OUTPUT_DIR, 'overseg_merge_candidates.csv'), index=False)
        log(f"[CAPE] Saved: overseg_merge_candidates.csv  "
            f"({len(overseg_candidates)} candidate pairs for manual review)")

    # ── Stage 3: Reliability Filtering ───────────────────────
    # No label modification. In "filter" mode, suspected labels are excluded
    # from the reliable-fiber statistics. In "audit" mode, all labels are used.
    log(f"\n[CAPE] -- Stage 3: Reliability Filtering  (mode={AUDIT_MODE}) --")

    # ── Stage 4: CAPE-RFQ Computation ─────────────────────────
    log("\n[CAPE] -- Stage 4: CAPE-RFQ Computation ----------------")
    records, fiber_data, rej_sm, rej_ln, rej_sl = compute_all_cape(img, labels, voxel, e_ref)

    if not fiber_data:
        log("[CAPE] ERROR: No fibers accepted. Adjust filtering."); sys.exit(1)

    df_all     = pd.DataFrame(records)
    df_acc_all = df_all[df_all['status'] == 'accepted'].copy().reset_index(drop=True)

    # ── Stage 5: Rogue-Fiber Classification ───────────────────
    log("\n[CAPE] -- Stage 5: Rogue-Fiber Classification -----------")
    df_acc_all, thr_adaptive = classify(df_acc_all)

    # Attach audit columns to CAPE results
    df_acc_all, df_all = merge_cape_with_audit(df_acc_all, df_all, audit_df)

    # Build reliable-fiber subset
    if AUDIT_MODE == 'filter' and 'excluded_from_reliable_statistics' in df_acc_all.columns:
        df_acc_rel = df_acc_all[
            ~df_acc_all['excluded_from_reliable_statistics'].fillna(False)
        ].copy().reset_index(drop=True)
        log(f"[CAPE]   Reliable fibers: {len(df_acc_rel)} / {len(df_acc_all)}")
    else:
        df_acc_rel = df_acc_all.copy()   # audit mode: all treated as reliable

    # ── Save per-fiber CSVs ───────────────────────────────────
    df_out = pd.concat([df_acc_all, df_all[df_all['status'] == 'rejected']],
                       ignore_index=True)
    df_out.sort_values('fiber_id').to_csv(
        os.path.join(OUTPUT_DIR, 'per_fiber_CAPE.csv'), index=False)
    log("[CAPE] Saved: per_fiber_CAPE.csv")

    if len(df_acc_rel) < len(df_acc_all):
        df_acc_rel.to_csv(
            os.path.join(OUTPUT_DIR, 'per_fiber_CAPE_reliable.csv'), index=False)
        log("[CAPE] Saved: per_fiber_CAPE_reliable.csv")

    # ── Summary, label maps, and plots ────────────────────────
    log("\n[CAPE] -- Summary & Outputs -----------------------------")
    _ref_res = ref_result if ALGORITHM_MODE == 'self' else None
    summary  = save_summary(df_acc_all, df_acc_rel, df_all, n_raw,
                            thr_adaptive, e_ref, n_iter, conv_angle,
                            audit_df, OUTPUT_DIR, ref_result=_ref_res)

    primary_thr = THRESHOLDS_DEG[1] if len(THRESHOLDS_DEG) > 1 else THRESHOLDS_DEG[0]
    save_label_maps(img, df_all, df_acc_all, primary_thr, audit_df, OUTPUT_DIR)
    save_plots(df_acc_all, df_acc_rel, thr_adaptive, plots_dir)
    save_audit_plots(audit_df, df_acc_all, df_acc_rel, plots_dir)

    elapsed = time.time() - start
    write_qc_report(summary, img.shape, voxel, e_ref, elapsed, OUTPUT_DIR)
    save_run_configuration(OUTPUT_DIR, runtime_seconds=elapsed, summary=summary)

    log("\n" + "=" * 64)
    log(f"   CAPE-RFQ v{SOFTWARE_VERSION} ({mode_name}) complete!")
    log(f"   All fibers      : {len(df_acc_all)}")
    log(f"   Reliable fibers : {len(df_acc_rel)}")
    log(f"   Rogue (>{primary_thr}°, all)     : "
        f"{summary.get(f'all_n_rogue_{primary_thr}deg', '?')}")
    log(f"   Rogue (>{primary_thr}°, reliable): "
        f"{summary.get(f'reliable_n_rogue_{primary_thr}deg', '?')}")
    log(f"   Mean theta (all)     : {summary.get('all_mean_theta', '?'):.2f}°")
    log(f"   Mean theta (reliable): {summary.get('reliable_mean_theta', '?'):.2f}°")
    log(f"   Results -> {OUTPUT_DIR}")
    log("=" * 64)


if __name__ == '__main__':
    try:
        main()
    except Exception as exc:
        import traceback
        print(f"\n[CAPE] UNHANDLED EXCEPTION: {type(exc).__name__}: {exc}", flush=True)
        traceback.print_exc()
        sys.exit(1)
