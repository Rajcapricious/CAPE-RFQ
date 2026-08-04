#!/usr/bin/env python3
"""
Rogue Fiber Quantification Pipeline
Clemson University | Raj Kumar  v4.0

Input  : Instance label map (uint16 ZYX TIFF)
Stage 1: Basic fiber filtering (voxels, Z-span, anisotropy)
Stage 2: PCA + Centroid-Centerline orientation extraction
Stage 3: Global reference direction, misalignment, rogue classification, outputs
"""

import numpy as np
import pandas as pd
import tifffile
import os, sys, time, warnings
warnings.filterwarnings('ignore')

import matplotlib
matplotlib.use('Agg')
import matplotlib.pyplot as plt

if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8', errors='replace')
if hasattr(sys.stderr, 'reconfigure'):
    sys.stderr.reconfigure(encoding='utf-8', errors='replace')

try:
    from scipy.interpolate import splprep, splev
    HAS_SCIPY = True
except ImportError:
    HAS_SCIPY = False

try:
    from skimage.morphology import skeletonize
    HAS_SKIMAGE = True
except ImportError:
    HAS_SKIMAGE = False

# ============================================================
# PARAMETERS  -- patched by Fiji plugin at runtime
# ============================================================

# -- Mandatory input ------------------------------------------
INPUT_LABELMAP           = r""
OUTPUT_DIR               = r""

# -- Voxel spacing --------------------------------------------
VOXEL_SIZE_X             = 1.895
VOXEL_SIZE_Y             = 1.895
VOXEL_SIZE_Z             = 1.895

# -- Algorithm ------------------------------------------------
ALGORITHM                = "CENTERLINE"  # Centroid-Centerline Orientation Extraction

# -- Stage 1: Basic fiber filtering ---------------------------
MIN_VOXELS_PER_FIBER     = 200
MIN_Z_SPAN               = 10
MIN_ANISOTROPY_L1_L2     = 2.0        # None to disable

# -- Algorithm B parameters -----------------------------------
MIN_PX_PER_SLICE         = 5
MAX_CENTROID_JUMP        = 0.0         # 0 = disabled
SPLINE_DEGREE            = 3
STRAIGHTNESS_CUTOFF      = 0.95
OUTLIER_SIGMA            = 3.0

# -- Stage 3 classification -----------------------------------
WEIGHT_MODE              = "length"    # "length" | "voxels" | "none"
THRESHOLDS_DEG           = [5, 10, 15, 20]
PRIMARY_THRESHOLD        = 15
REFERENCE_MODE           = "known"
KNOWN_VREF_Z             = 1.0
KNOWN_VREF_Y             = 0.0
KNOWN_VREF_X             = 0.0
ALGO_DISAGREEMENT_THRESHOLD = 10.0

# -- Output / plotting ----------------------------------------
HIST_BINS                = 60
PLOT_DPI                 = 250

# -- Execution mode -------------------------------------------
RUN_MODE                 = "full"   # "full" | "stage1_only" | "stage23_only"
# ============================================================


def log(msg):
    try:
        print(msg, flush=True)
    except UnicodeEncodeError:
        print(msg.encode('ascii', errors='replace').decode('ascii'), flush=True)


# ─────────────────────────────────────────────────────────────
# OUTPUT DIRECTORY SETUP
# ─────────────────────────────────────────────────────────────

def setup_output_dirs(base):
    subdirs = {
        'base'       : base,
        'orientation': os.path.join(base, 'orientation'),
        'rogue_maps' : os.path.join(base, 'rogue_maps'),
        'plots'      : os.path.join(base, 'plots'),
    }
    for d in subdirs.values():
        os.makedirs(d, exist_ok=True)
    return subdirs


# ─────────────────────────────────────────────────────────────
# STAGE 1 -- LOAD LABEL MAP
# ─────────────────────────────────────────────────────────────

def load_labelmap(path):
    log(f"[RFC] Loading instance label map: {path}")
    img = tifffile.imread(path)
    if img.ndim == 2:
        img = img[np.newaxis, ...]
    img = np.asarray(img, dtype='<i4')
    labels = np.unique(img); labels = labels[labels > 0]
    log(f"[RFC]   Shape: {img.shape}  Labels: {len(labels)}")
    if len(labels) == 0:
        log("[RFC] ERROR: No non-zero labels found. "
            "Check that you selected the correct instance label map.")
        sys.exit(1)
    return img, labels


# ─────────────────────────────────────────────────────────────
# STAGE 1 -- BASIC FIBER FILTERING
# ─────────────────────────────────────────────────────────────

def filter_labels(img, raw_labels, voxel):
    """
    Three-criterion basic filter:
      1. Minimum voxel count (size)
      2. Minimum Z-span (fiber must cross multiple slices)
      3. Anisotropy ratio λ₁/λ₂ (elongated = fiber, blob = reject)
    """
    vz, vy, vx = voxel
    total = len(raw_labels)
    log(f"[RFC] Filtering {total} labels ...")
    accepted = []
    rej = {'voxels': 0, 'z_span': 0, 'anisotropy': 0}

    for idx, lbl in enumerate(raw_labels):
        if (idx + 1) % 500 == 0:
            log(f"[RFC]   Checked {idx+1}/{total} ...")

        mask  = img == lbl
        n_vox = int(mask.sum())

        # 1 -- Voxel count
        if n_vox < MIN_VOXELS_PER_FIBER:
            rej['voxels'] += 1; continue

        # 2 -- Z-span
        z_idx  = np.where(mask.any(axis=(1, 2)))[0]
        z_span = int(z_idx.max() - z_idx.min() + 1) if len(z_idx) > 1 else 1
        if z_span < MIN_Z_SPAN:
            rej['z_span'] += 1; continue

        # 3 -- Anisotropy (PCA in physical coordinates)
        if MIN_ANISOTROPY_L1_L2 is not None:
            try:
                coords = np.argwhere(mask).astype(float)
                coords[:, 0] *= vz; coords[:, 1] *= vy; coords[:, 2] *= vx
                ev    = np.sort(np.linalg.eigvalsh(np.cov(coords.T)))[::-1]
                aniso = float(ev[0] / (ev[1] + 1e-12))
                if aniso < MIN_ANISOTROPY_L1_L2:
                    rej['anisotropy'] += 1; continue
            except Exception:
                rej['anisotropy'] += 1; continue

        accepted.append(int(lbl))

    log(f"[RFC]   Accepted : {len(accepted)} / {total}")
    log(f"[RFC]   Rejected : voxels={rej['voxels']}  "
        f"z_span={rej['z_span']}  anisotropy={rej['anisotropy']}")
    return accepted


# ─────────────────────────────────────────────────────────────
# SHARED HELPERS
# ─────────────────────────────────────────────────────────────

def pca3(coords_um):
    try:
        cov  = np.cov(coords_um.T)
        vals, vecs = np.linalg.eigh(cov)
        if not (np.all(np.isfinite(vals)) and np.all(np.isfinite(vecs))):
            return None, None
        order = np.argsort(vals)[::-1]
        return vals[order], vecs[:, order]
    except Exception:
        return None, None


def angle_deg(v1, v2):
    n1, n2 = np.linalg.norm(v1), np.linalg.norm(v2)
    if n1 < 1e-12 or n2 < 1e-12:
        return 0.0
    return float(np.degrees(
        np.arccos(np.clip(abs(np.dot(v1/n1, v2/n2)), 0.0, 1.0))))


def known_reference_vector():
    kv = np.array([KNOWN_VREF_Z, KNOWN_VREF_Y, KNOWN_VREF_X], dtype=float)
    n = float(np.linalg.norm(kv))
    if n < 1e-12:
        raise ValueError("Known reference vector has zero magnitude.")
    return kv / n


def orientation_angles_from_vector(pv):
    vz, vy, vx = float(pv[0]), float(pv[1]), float(pv[2])
    if vz < 0:
        vz, vy, vx = -vz, -vy, -vx
    az  = float(np.degrees(np.arctan2(vy, vx)))
    pol = float(np.degrees(np.arccos(np.clip(abs(vz), 0.0, 1.0))))
    elv = float(np.degrees(np.arcsin(np.clip(abs(vz), 0.0, 1.0))))
    return dict(azimuthal_angle_deg=round(az, 4),
                polar_angle_deg=round(pol, 4),
                in_plane_angle_deg=round(az, 4),
                out_of_plane_angle_deg=round(elv, 4))


def local_coherence_from_pts(phys_pts):
    if len(phys_pts) < 3:
        return np.nan
    tangents = np.diff(phys_pts, axis=0)
    norms    = np.linalg.norm(tangents, axis=1, keepdims=True)
    norms    = np.where(norms > 1e-12, norms, 1.0)
    unit_t   = tangents / norms
    cosines  = np.abs(np.einsum('ij,ij->i', unit_t[:-1], unit_t[1:]))
    return float(np.mean(cosines))


# ─────────────────────────────────────────────────────────────
# STAGE 2A -- ALGORITHM A: PCA Orientation
# ─────────────────────────────────────────────────────────────

def run_pca(img, accepted, voxel):
    vz, vy, vx = voxel
    varr = np.array([vz, vy, vx])
    records, failed = [], 0
    total = len(accepted)
    log(f"[RFC] Algorithm A -- PCA: {total} fibers ...")

    for i, lbl in enumerate(accepted):
        if (i + 1) % 200 == 0 or i == total - 1:
            log(f"[RFC]   A: {i+1}/{total}  (failed: {failed})")
        try:
            coords    = np.argwhere(img == lbl).astype(float)
            coords_um = coords * varr
            eigvals, eigvecs = pca3(coords_um)
            if eigvecs is None:
                failed += 1; continue

            axis = eigvecs[:, 0]
            ctr  = coords_um.mean(axis=0)
            proj = (coords_um - ctr) @ axis
            n_vox = len(coords)
            length_pca = float(np.sqrt(max(12.0 * eigvals[0], 0.0)))
            orient = orientation_angles_from_vector(axis)

            records.append(dict(
                label             = int(lbl),
                n_voxels          = n_vox,
                length_pca_um     = round(length_pca, 3),
                length_proj_um    = round(float(proj.max() - proj.min()), 3),
                volume_um3        = round(float(n_vox * vz * vy * vx), 3),
                lambda1           = round(float(eigvals[0]), 4),
                lambda2           = round(float(eigvals[1]), 4),
                lambda3           = round(float(eigvals[2]), 4),
                anisotropy_l1_l2  = round(float(eigvals[0] / (eigvals[1] + 1e-12)), 4),
                anisotropy_l2_l3  = round(float(eigvals[1] / (eigvals[2] + 1e-12)), 4),
                centroid_z        = round(float(ctr[0]), 3),
                centroid_y        = round(float(ctr[1]), 3),
                centroid_x        = round(float(ctr[2]), 3),
                axis_z            = round(float(axis[0]), 6),
                axis_y            = round(float(axis[1]), 6),
                axis_x            = round(float(axis[2]), 6),
                **orient,
                local_orientation_coherence = np.nan,
                _axis             = axis,
            ))
        except Exception as e:
            log(f"[RFC]   WARNING -- label {lbl}: PCA error ({e}), skipping")
            failed += 1

    log(f"[RFC]   Algorithm A complete: {len(records)} fibers  (skipped: {failed})")
    return records


# ─────────────────────────────────────────────────────────────
# STAGE 2B -- ALGORITHM B: Centroid Centerline
# ─────────────────────────────────────────────────────────────

def _fit_centerline(pts):
    fit_status = 'polynomial'
    tangent    = None

    if HAS_SCIPY:
        try:
            k = min(SPLINE_DEGREE, len(pts) - 1)
            tck, _    = splprep(pts.T, s=len(pts) * 0.8, k=k)
            u_fine    = np.linspace(0, 1, max(500, len(pts) * 8))
            pts_fine  = np.array(splev(u_fine, tck)).T
            d         = splev(0.5, tck, der=1)
            tangent   = np.array(d, dtype=float)
            fit_status = 'spline'
        except Exception:
            tangent = None

    if tangent is None:
        z    = pts[:, 0]
        deg  = min(3, len(pts) - 1)
        py   = np.polyfit(z, pts[:, 1], deg)
        px   = np.polyfit(z, pts[:, 2], deg)
        z_f  = np.linspace(z.min(), z.max(), max(500, len(pts) * 8))
        pts_fine = np.stack([z_f, np.polyval(py, z_f), np.polyval(px, z_f)], axis=1)
        zm   = float(z.mean())
        tangent = np.array([1.0,
                            np.polyval(np.polyder(py), zm),
                            np.polyval(np.polyder(px), zm)], dtype=float)

    norm = np.linalg.norm(tangent)
    if norm < 1e-10:
        raise ValueError("zero tangent")
    tangent = tangent / norm

    diffs   = np.diff(pts_fine, axis=0)
    arc_len = float(np.linalg.norm(diffs, axis=1).sum())
    e2e     = float(np.linalg.norm(pts_fine[-1] - pts_fine[0]))
    si      = float(min(1.0, e2e / arc_len)) if arc_len > 1e-10 else 1.0
    wi      = float((arc_len - e2e) / e2e)   if e2e   > 1e-10 else 0.0

    line = pts[-1] - pts[0]
    ln   = np.linalg.norm(line)
    if ln > 1e-10:
        lu        = line / ln
        vecs      = pts - pts[0]
        proj      = np.outer(vecs @ lu, lu)
        max_drift = float(np.linalg.norm(vecs - proj, axis=1).max())
    else:
        max_drift = 0.0

    return tangent, arc_len, e2e, si, wi, max_drift, fit_status


def run_centerline(img, accepted, voxel):
    vz, vy, vx  = voxel
    records     = []
    cl_pts_rows = []
    skipped     = 0
    total       = len(accepted)
    log(f"[RFC] Algorithm B -- Centroid Centerline: {total} fibers ...")
    if not HAS_SCIPY:
        log("[RFC]   scipy not found -- using numpy polyfit fallback")

    for i, lbl in enumerate(accepted):
        if (i + 1) % 200 == 0 or i == total - 1:
            log(f"[RFC]   B: {i+1}/{total}")

        mask    = img == lbl
        n_vox   = int(mask.sum())
        vol_um3 = float(n_vox * vz * vy * vx)

        z_present = np.where(mask.any(axis=(1, 2)))[0]
        if len(z_present) < 4:
            skipped += 1; continue

        pts = []
        for z in range(int(z_present.min()), int(z_present.max()) + 1):
            sl   = mask[z]
            n_px = int(sl.sum())
            if n_px < MIN_PX_PER_SLICE:
                continue
            ys, xs = np.where(sl)
            pts.append([z * vz, float(ys.mean()) * vy, float(xs.mean()) * vx])

        if len(pts) < 4:
            skipped += 1; continue

        pts = np.array(pts, dtype=float)

        # Sigma outlier rejection
        med   = np.median(pts, axis=0)
        dists = np.linalg.norm(pts - med, axis=1)
        sigma = dists.std()
        if sigma > 1e-10:
            pts = pts[dists < dists.mean() + OUTLIER_SIGMA * sigma]

        # Optional centroid-jump filter
        if MAX_CENTROID_JUMP > 0:
            jumps = np.linalg.norm(np.diff(pts, axis=0), axis=1)
            keep  = np.concatenate([[True], jumps <= MAX_CENTROID_JUMP])
            pts   = pts[keep]

        if len(pts) < 4:
            skipped += 1; continue

        try:
            tangent, arc_len, e2e, si, wi, max_drift, fit_status = _fit_centerline(pts)
        except Exception:
            skipped += 1; continue

        ctr       = pts.mean(axis=0)
        orient    = orientation_angles_from_vector(tangent)
        coherence = local_coherence_from_pts(pts)

        records.append(dict(
            label                       = int(lbl),
            n_voxels                    = n_vox,
            n_valid_slices              = len(pts),
            arc_length_um               = round(arc_len, 3),
            end_to_end_length_um        = round(e2e, 3),
            volume_um3                  = round(vol_um3, 3),
            straightness_index          = round(si, 4),
            waviness_index              = round(wi, 6),
            max_drift_um                = round(max_drift, 3),
            centerline_fit_status       = fit_status,
            centroid_z                  = round(float(ctr[0]), 3),
            centroid_y                  = round(float(ctr[1]), 3),
            centroid_x                  = round(float(ctr[2]), 3),
            axis_z                      = round(float(tangent[0]), 6),
            axis_y                      = round(float(tangent[1]), 6),
            axis_x                      = round(float(tangent[2]), 6),
            **orient,
            local_orientation_coherence = (round(coherence, 4)
                                           if not np.isnan(coherence) else np.nan),
            _axis                       = tangent,
        ))

        for pt in pts:
            cl_pts_rows.append({'label_id': int(lbl),
                                'z_um': round(float(pt[0]), 3),
                                'y_um': round(float(pt[1]), 3),
                                'x_um': round(float(pt[2]), 3)})

    log(f"[RFC]   Algorithm B complete: {len(records)} fibers  (skipped: {skipped})")
    return records, cl_pts_rows


# ─────────────────────────────────────────────────────────────
# STAGE 3 -- GLOBAL REFERENCE + CLASSIFICATION
# ─────────────────────────────────────────────────────────────

def compute_global_direction(records, weight_mode):
    log("[RFC] Computing global reference direction ...")
    T, W = np.zeros((3, 3)), 0.0
    for r in records:
        axis = r['_axis']
        if weight_mode == 'length':
            w = r.get('arc_length_um',
                      r.get('length_pca_um', r.get('length_proj_um', 1.0)))
        elif weight_mode == 'voxels':
            w = r['n_voxels']
        else:
            w = 1.0
        T += w * np.outer(axis, axis); W += w
    if W > 0: T /= W
    eigvals, eigvecs = np.linalg.eigh(T)
    gdir = eigvecs[:, np.argmax(eigvals)]
    doa  = float(np.max(eigvals) / (np.trace(T) + 1e-12))
    log(f"[RFC]   v_ref (Z,Y,X): {gdir.round(4)}  DOA: {doa:.4f}")
    return gdir, doa


def classify_fibers(records, gdir, algo, suffix=''):
    col = f'misalignment_deg{suffix}'
    for r in records:
        r[col] = round(angle_deg(r['_axis'], gdir), 4)
        if algo == 'B' and suffix == '':
            r['kinked'] = bool(r.get('straightness_index', 1.0) < STRAIGHTNESS_CUTOFF)
    return records


# ─────────────────────────────────────────────────────────────
# STAGE 4 -- CSV OUTPUT
# ─────────────────────────────────────────────────────────────

def save_csv(rec_a, rec_b, gdir_a, gdir_b, doa_a, doa_b, dirs):
    out  = dirs['orientation']
    base = dirs['base']
    df_a = df_b = None

    if rec_a:
        rows = [{k: v for k, v in r.items() if not k.startswith('_')} for r in rec_a]
        df_a = pd.DataFrame(rows)
        for thr in sorted(THRESHOLDS_DEG):
            df_a[f'rogue_flag_{thr}deg'] = (df_a['misalignment_deg'] > thr).astype(int)
        if REFERENCE_MODE in ('known', 'both') and 'misalignment_deg_known' in df_a.columns:
            for thr in sorted(THRESHOLDS_DEG):
                df_a[f'rogue_flag_known_{thr}deg'] = (
                    df_a['misalignment_deg_known'] > thr).astype(int)
        base_cols = ['label', 'n_voxels', 'length_pca_um', 'length_proj_um', 'volume_um3',
                     'lambda1', 'lambda2', 'lambda3',
                     'anisotropy_l1_l2', 'anisotropy_l2_l3',
                     'centroid_z', 'centroid_y', 'centroid_x',
                     'axis_z', 'axis_y', 'axis_x', 'misalignment_deg',
                     'azimuthal_angle_deg', 'polar_angle_deg',
                     'in_plane_angle_deg', 'out_of_plane_angle_deg',
                     'local_orientation_coherence'] + \
                    [f'rogue_flag_{t}deg' for t in sorted(THRESHOLDS_DEG)]
        if REFERENCE_MODE in ('known', 'both'):
            base_cols += ['misalignment_deg_known'] + \
                         [f'rogue_flag_known_{t}deg' for t in sorted(THRESHOLDS_DEG)]
        df_a = df_a[[c for c in base_cols if c in df_a.columns]]
        df_a.to_csv(os.path.join(out, 'pca_orientation_metrics.csv'), index=False)
        log("[RFC] Saved: orientation/pca_orientation_metrics.csv")

    if rec_b:
        rows = [{k: v for k, v in r.items() if not k.startswith('_')} for r in rec_b]
        df_b = pd.DataFrame(rows)
        for thr in sorted(THRESHOLDS_DEG):
            df_b[f'rogue_flag_{thr}deg'] = (df_b['misalignment_deg'] > thr).astype(int)
        if REFERENCE_MODE in ('known', 'both') and 'misalignment_deg_known' in df_b.columns:
            for thr in sorted(THRESHOLDS_DEG):
                df_b[f'rogue_flag_known_{thr}deg'] = (
                    df_b['misalignment_deg_known'] > thr).astype(int)
        base_cols = ['label', 'n_voxels', 'n_valid_slices',
                     'arc_length_um', 'end_to_end_length_um', 'volume_um3',
                     'straightness_index', 'waviness_index', 'max_drift_um',
                     'centerline_fit_status',
                     'centroid_z', 'centroid_y', 'centroid_x',
                     'axis_z', 'axis_y', 'axis_x',
                     'misalignment_deg', 'kinked',
                     'azimuthal_angle_deg', 'polar_angle_deg',
                     'in_plane_angle_deg', 'out_of_plane_angle_deg',
                     'local_orientation_coherence'] + \
                    [f'rogue_flag_{t}deg' for t in sorted(THRESHOLDS_DEG)]
        if REFERENCE_MODE in ('known', 'both'):
            base_cols += ['misalignment_deg_known'] + \
                         [f'rogue_flag_known_{t}deg' for t in sorted(THRESHOLDS_DEG)]
        df_b = df_b[[c for c in base_cols if c in df_b.columns]]
        df_b.to_csv(os.path.join(out, 'centerline_orientation_metrics.csv'), index=False)
        log("[RFC] Saved: orientation/centerline_orientation_metrics.csv")

    _save_summary_csv(df_a, df_b, gdir_a, gdir_b, doa_a, doa_b, base)
    if df_a is not None and df_b is not None:
        _save_comparison_csv(df_a, df_b, out)
    return df_a, df_b


def _save_summary_csv(df_a, df_b, gdir_a, gdir_b, doa_a, doa_b, base):
    rows = []
    for thr in sorted(THRESHOLDS_DEG):
        row = {'threshold_deg': thr}
        for algo, df, gdir, doa, lencol in [
            ('PCA',        df_a, gdir_a, doa_a, 'length_pca_um'),
            ('Centerline', df_b, gdir_b, doa_b, 'arc_length_um'),
        ]:
            if df is None: continue
            a       = df['misalignment_deg'].values
            n_rogue = int((a > thr).sum())
            f_len   = (round(float(df.loc[a > thr, lencol].sum() /
                             (df[lencol].sum() + 1e-12)), 4)
                       if lencol in df.columns else '')
            row.update({
                f'{algo}_n_total'         : len(a),
                f'{algo}_n_rogue'         : n_rogue,
                f'{algo}_F_number'        : round(float((a > thr).mean()), 4),
                f'{algo}_F_length'        : f_len,
                f'{algo}_F_volume'        : round(float(
                    df.loc[a > thr, 'volume_um3'].sum() /
                    (df['volume_um3'].sum() + 1e-12)), 4),
                f'{algo}_mean_theta'      : round(float(np.mean(a)),            4),
                f'{algo}_median_theta'    : round(float(np.median(a)),          4),
                f'{algo}_std_theta'       : round(float(np.std(a)),             4),
                f'{algo}_p90_theta'       : round(float(np.percentile(a, 90)),  4),
                f'{algo}_p95_theta'       : round(float(np.percentile(a, 95)),  4),
                f'{algo}_degree_alignment': round(doa, 4) if doa is not None else '',
                f'{algo}_vref_z'          : round(float(gdir[0]), 6) if gdir is not None else '',
                f'{algo}_vref_y'          : round(float(gdir[1]), 6) if gdir is not None else '',
                f'{algo}_vref_x'          : round(float(gdir[2]), 6) if gdir is not None else '',
            })
        rows.append(row)
    pd.DataFrame(rows).to_csv(
        os.path.join(base, 'summary_rogue_metrics.csv'), index=False)
    log("[RFC] Saved: summary_rogue_metrics.csv")


def _save_comparison_csv(df_a, df_b, out):
    mg = pd.merge(
        df_a[['label', 'misalignment_deg', 'axis_z', 'axis_y', 'axis_x']].rename(
            columns={'misalignment_deg': 'theta_pca',
                     'axis_z': 'az_A', 'axis_y': 'ay_A', 'axis_x': 'ax_A'}),
        df_b[['label', 'misalignment_deg', 'axis_z', 'axis_y', 'axis_x']].rename(
            columns={'misalignment_deg': 'theta_centerline',
                     'axis_z': 'az_B', 'axis_y': 'ay_B', 'axis_x': 'ax_B'}),
        on='label')
    if len(mg) == 0: return
    mg['algo_disagreement_deg'] = (
        mg['theta_pca'] - mg['theta_centerline']).abs().round(4)
    vA   = mg[['az_A', 'ay_A', 'ax_A']].values
    vB   = mg[['az_B', 'ay_B', 'ax_B']].values
    dots = np.clip(np.abs(np.einsum('ij,ij->i', vA, vB)), 0.0, 1.0)
    mg['axis_angle_difference_deg'] = np.degrees(np.arccos(dots)).round(4)
    mg['orientation_agreement']  = (
        mg['algo_disagreement_deg'] <= ALGO_DISAGREEMENT_THRESHOLD)
    mg['high_disagreement_flag'] = (
        mg['algo_disagreement_deg'] > ALGO_DISAGREEMENT_THRESHOLD)
    cols = ['label', 'theta_pca', 'theta_centerline',
            'algo_disagreement_deg', 'axis_angle_difference_deg',
            'orientation_agreement', 'high_disagreement_flag']
    mg[cols].to_csv(os.path.join(out, 'pca_centerline_comparison.csv'), index=False)
    n_dis = int(mg['high_disagreement_flag'].sum())
    log(f"[RFC] Saved: orientation/pca_centerline_comparison.csv  "
        f"({n_dis}/{len(mg)} high-disagreement)")


# ─────────────────────────────────────────────────────────────
# TIFF ROGUE MAPS
# ─────────────────────────────────────────────────────────────

def _imsave(path, arr):
    """Safe tifffile writer — avoids Windows dtype 'l' issue."""
    if np.issubdtype(arr.dtype, np.floating):
        tifffile.imwrite(path, arr.astype(np.float32), imagej=True)
    elif arr.dtype == np.bool_:
        tifffile.imwrite(path, arr.astype(np.uint8))
    else:
        safe = arr.astype(np.float32).astype(np.int32)
        tifffile.imwrite(path, safe)


def save_rogue_tif(img, df, threshold_deg, rogue_dir, tag):
    if df is None or 'misalignment_deg' not in df.columns:
        return
    out_vol     = np.zeros(img.shape, dtype=np.uint8)
    rogue_set   = set(df.loc[df['misalignment_deg'] >  threshold_deg, 'label'].values)
    aligned_set = set(df.loc[df['misalignment_deg'] <= threshold_deg, 'label'].values)
    for lbl in aligned_set: out_vol[img == lbl] = 1
    for lbl in rogue_set:   out_vol[img == lbl] = 2
    fname = f'rogue_labels_{tag}.tif'
    _imsave(os.path.join(rogue_dir, fname), out_vol)
    log(f"[RFC] Saved: rogue_maps/{fname}  "
        f"(aligned=1:{len(aligned_set)}  rogue=2:{len(rogue_set)})")


# ─────────────────────────────────────────────────────────────
# PLOTS
# ─────────────────────────────────────────────────────────────

_C_ORANGE = '#F56600'
_C_PURPLE = '#522D80'


def _thr_colors(n):
    return plt.cm.plasma(np.linspace(0.15, 0.85, n))


def _save_histogram(angles, tag, label, out):
    thrs = sorted(THRESHOLDS_DEG)
    fig, ax = plt.subplots(figsize=(11, 6), dpi=PLOT_DPI)
    fig.patch.set_facecolor('#FFFDF8'); ax.set_facecolor('#FFFDF8')
    color = _C_ORANGE if 'PCA' in tag else _C_PURPLE
    ax.hist(angles, bins=HIST_BINS, color=color, edgecolor='white',
            linewidth=0.5, alpha=0.85)
    for thr, col in zip(thrs, _thr_colors(len(thrs))):
        pct = np.mean(angles <= thr) * 100
        ax.axvline(thr, color=col, linestyle='--', linewidth=2,
                   label=f'{thr} deg  ->  {pct:.1f}% aligned')
    ax.set_xlabel('Misalignment Angle (degrees)', fontsize=13)
    ax.set_ylabel('Number of Fibers', fontsize=13)
    ax.set_title(f'Fiber Misalignment Histogram -- {label}',
                 fontsize=15, fontweight='bold', color='#3E1C00')
    ax.legend(title='Threshold lines', fontsize=10, framealpha=0.8)
    ax.set_xlim(0, 90); ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    fname = f'misalignment_histogram_{tag.lower().replace(" ", "_")}.png'
    fig.savefig(os.path.join(out, fname), dpi=PLOT_DPI); plt.close(fig)
    log(f"[RFC] Saved: plots/{fname}")


def _save_cdf(angles, tag, label, out):
    thrs  = sorted(THRESHOLDS_DEG)
    color = _C_ORANGE if 'PCA' in tag else _C_PURPLE
    fig, ax = plt.subplots(figsize=(11, 6), dpi=PLOT_DPI)
    fig.patch.set_facecolor('#FFFDF8'); ax.set_facecolor('#FFFDF8')
    sa  = np.sort(angles)
    cdf = np.arange(1, len(sa) + 1) / len(sa) * 100
    ax.plot(sa, cdf, color=color, linewidth=2.5)
    ax.fill_between(sa, cdf, alpha=0.15, color=color)
    for thr, col in zip(thrs, _thr_colors(len(thrs))):
        pct = float(np.interp(thr, sa, cdf))
        ax.axvline(thr, color=col, linestyle='--', linewidth=1.8)
        ax.plot(thr, pct, 'o', color=col, markersize=7)
        ax.annotate(f'{pct:.1f}%', xy=(thr, pct), xytext=(thr+1.5, pct+2),
                    fontsize=9, color=col, fontweight='bold')
    ax.set_xlabel('Misalignment Angle (degrees)', fontsize=13)
    ax.set_ylabel('Cumulative % of Fibers', fontsize=13)
    ax.set_title(f'Cumulative Misalignment -- {label}',
                 fontsize=15, fontweight='bold', color='#3E1C00')
    ax.set_xlim(0, 90); ax.set_ylim(0, 105)
    ax.grid(True, alpha=0.25, linestyle=':')
    ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    fname = f'cdf_{tag.lower().replace(" ", "_")}.png'
    fig.savefig(os.path.join(out, fname), dpi=PLOT_DPI); plt.close(fig)
    log(f"[RFC] Saved: plots/{fname}")


def _save_bar(angles, tag, label, out):
    thrs  = sorted(THRESHOLDS_DEG)
    fracs = [np.mean(angles <= t) * 100 for t in thrs]
    fig, ax = plt.subplots(figsize=(9, 5), dpi=PLOT_DPI)
    fig.patch.set_facecolor('#FFFDF8'); ax.set_facecolor('#FFFDF8')
    bars = ax.bar([f'<={t} deg' for t in thrs], fracs,
                  color=[plt.cm.RdYlGn(f / 100) for f in fracs],
                  edgecolor='#5C3317', linewidth=0.8, width=0.55)
    for bar, frac in zip(bars, fracs):
        ax.text(bar.get_x() + bar.get_width() / 2, bar.get_height() + 1.2,
                f'{frac:.1f}%', ha='center', fontsize=12,
                fontweight='bold', color='#3E1C00')
    ax.set_title(f'Alignment by Threshold -- {label}',
                 fontsize=15, fontweight='bold', color='#3E1C00')
    ax.set_xlabel('Misalignment Threshold', fontsize=13)
    ax.set_ylabel('% Within Threshold', fontsize=13)
    ax.set_ylim(0, 115)
    ax.axhline(100, color='#AAAAAA', linestyle='--', linewidth=0.8)
    ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    fname = f'threshold_rogue_summary_{tag.lower().replace(" ", "_")}.png'
    fig.savefig(os.path.join(out, fname), dpi=PLOT_DPI); plt.close(fig)
    log(f"[RFC] Saved: plots/{fname}")


def save_threshold_rogue_summary_combined(df_a, df_b, out):
    thrs = sorted(THRESHOLDS_DEG)
    x    = np.arange(len(thrs))
    w    = 0.35
    fig, ax = plt.subplots(figsize=(11, 6), dpi=PLOT_DPI)
    fig.patch.set_facecolor('#FFFDF8'); ax.set_facecolor('#FFFDF8')
    if df_a is not None:
        a      = df_a['misalignment_deg'].values
        fracs_a = [np.mean(a <= t) * 100 for t in thrs]
        bars_a  = ax.bar(x - w/2, fracs_a, w, label='Algorithm A (PCA)',
                         color=_C_ORANGE, edgecolor='white', linewidth=0.6, alpha=0.88)
        for bar, f in zip(bars_a, fracs_a):
            ax.text(bar.get_x() + bar.get_width()/2, bar.get_height() + 1.0,
                    f'{f:.1f}%', ha='center', fontsize=10,
                    fontweight='bold', color='#7A2800')
    if df_b is not None:
        b      = df_b['misalignment_deg'].values
        fracs_b = [np.mean(b <= t) * 100 for t in thrs]
        bars_b  = ax.bar(x + w/2, fracs_b, w, label='Algorithm B (Centerline)',
                         color=_C_PURPLE, edgecolor='white', linewidth=0.6, alpha=0.88)
        for bar, f in zip(bars_b, fracs_b):
            ax.text(bar.get_x() + bar.get_width()/2, bar.get_height() + 1.0,
                    f'{f:.1f}%', ha='center', fontsize=10,
                    fontweight='bold', color='#2A1040')
    ax.set_xticks(x)
    ax.set_xticklabels([f'<= {t} deg' for t in thrs], fontsize=12)
    ax.set_ylabel('% of Fibers Within Threshold', fontsize=13)
    ax.set_xlabel('Misalignment Threshold', fontsize=13)
    ax.set_title('Rogue Fiber Threshold Summary',
                 fontsize=15, fontweight='bold', color='#3E1C00')
    ax.set_ylim(0, 118)
    ax.axhline(100, color='#AAAAAA', linestyle='--', linewidth=0.8)
    ax.legend(fontsize=11, framealpha=0.85)
    ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    fig.savefig(os.path.join(out, 'threshold_rogue_summary.png'), dpi=PLOT_DPI)
    plt.close(fig)
    log("[RFC] Saved: plots/threshold_rogue_summary.png")


def save_straightness_histogram(df_b, out):
    si       = df_b['straightness_index'].values
    n_kinked = int((si < STRAIGHTNESS_CUTOFF).sum())
    fig, ax  = plt.subplots(figsize=(11, 6), dpi=PLOT_DPI)
    fig.patch.set_facecolor('#FFFDF8'); ax.set_facecolor('#FFFDF8')
    ax.hist(si, bins=60, color=_C_PURPLE, edgecolor='white', linewidth=0.5, alpha=0.85)
    ax.axvline(STRAIGHTNESS_CUTOFF, color=_C_ORANGE, linestyle='--', linewidth=2.5,
               label=f'Cutoff={STRAIGHTNESS_CUTOFF}  '
                     f'-> {n_kinked} kinked ({n_kinked/max(len(si),1)*100:.1f}%)')
    ax.set_xlabel('Straightness Index', fontsize=13)
    ax.set_ylabel('Number of Fibers', fontsize=13)
    ax.set_title('Fiber Straightness Index',
                 fontsize=15, fontweight='bold', color='#3E1C00')
    ax.legend(fontsize=11, framealpha=0.8)
    ax.set_xlim(0, 1.05); ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    fig.savefig(os.path.join(out, 'straightness_histogram.png'), dpi=PLOT_DPI)
    plt.close(fig)
    log("[RFC] Saved: plots/straightness_histogram.png")


def save_waviness_histogram(df_b, out):
    if 'waviness_index' not in df_b.columns: return
    wi = df_b['waviness_index'].values
    fig, ax = plt.subplots(figsize=(11, 6), dpi=PLOT_DPI)
    fig.patch.set_facecolor('#FFFDF8'); ax.set_facecolor('#FFFDF8')
    ax.hist(wi, bins=60, color=_C_PURPLE, edgecolor='white', linewidth=0.5, alpha=0.85)
    ax.set_xlabel('Geometric Waviness Index  (arc - e2e) / e2e', fontsize=13)
    ax.set_ylabel('Number of Fibers', fontsize=13)
    ax.set_title('Fiber Geometric Waviness Index',
                 fontsize=15, fontweight='bold', color='#3E1C00')
    ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    fig.savefig(os.path.join(out, 'waviness_histogram.png'), dpi=PLOT_DPI)
    plt.close(fig)
    log("[RFC] Saved: plots/waviness_histogram.png")


def save_comparison_scatter(df_a, df_b, out):
    mg = pd.merge(
        df_a[['label', 'misalignment_deg']].rename(
            columns={'misalignment_deg': 'theta_A'}),
        df_b[['label', 'misalignment_deg']].rename(
            columns={'misalignment_deg': 'theta_B'}),
        on='label')
    if len(mg) == 0: return
    ta, tb = mg['theta_A'].values, mg['theta_B'].values
    delta  = np.abs(ta - tb)
    fig, axes = plt.subplots(1, 2, figsize=(16, 7), dpi=PLOT_DPI)
    fig.patch.set_facecolor('#FFFDF8')
    ax = axes[0]; ax.set_facecolor('#FFFDF8')
    sc = ax.scatter(ta, tb, c=delta, cmap='plasma', alpha=0.45, s=8)
    lim = max(ta.max(), tb.max()) * 1.05
    ax.plot([0, lim], [0, lim], 'k--', linewidth=1, label='Perfect agreement')
    plt.colorbar(sc, ax=ax, label='|theta_A - theta_B| (deg)')
    ax.set_xlabel('theta_A  PCA (deg)', fontsize=12)
    ax.set_ylabel('theta_B  Centerline (deg)', fontsize=12)
    ax.set_title('Algorithm Comparison',
                 fontsize=14, fontweight='bold', color='#3E1C00')
    ax.legend(fontsize=10); ax.spines[['top', 'right']].set_visible(False)
    ax2 = axes[1]; ax2.set_facecolor('#FFFDF8')
    ax2.hist(delta, bins=60, color=_C_PURPLE, edgecolor='white',
             linewidth=0.5, alpha=0.85)
    for cut, col in [(2, _C_ORANGE), (ALGO_DISAGREEMENT_THRESHOLD, '#CC0000')]:
        n = int((delta > cut).sum())
        ax2.axvline(cut, color=col, linestyle='--', linewidth=2,
                    label=f'>{cut} deg: {n} ({n/max(len(delta),1)*100:.1f}%)')
    ax2.set_xlabel('|theta_A - theta_B| (deg)', fontsize=12)
    ax2.set_ylabel('Number of Fibers', fontsize=12)
    ax2.set_title('Algorithm Disagreement',
                  fontsize=14, fontweight='bold', color='#3E1C00')
    ax2.legend(fontsize=10); ax2.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    fig.savefig(os.path.join(out, 'pca_vs_centerline_scatter.png'), dpi=PLOT_DPI)
    plt.close(fig)
    log("[RFC] Saved: plots/pca_vs_centerline_scatter.png")


def save_delta_theta_histogram(df_a, df_b, out):
    mg = pd.merge(
        df_a[['label', 'misalignment_deg']].rename(
            columns={'misalignment_deg': 'theta_A'}),
        df_b[['label', 'misalignment_deg']].rename(
            columns={'misalignment_deg': 'theta_B'}),
        on='label')
    if len(mg) == 0: return
    delta   = np.abs(mg['theta_A'].values - mg['theta_B'].values)
    n_flag  = int((delta > ALGO_DISAGREEMENT_THRESHOLD).sum())
    fig, ax = plt.subplots(figsize=(11, 6), dpi=PLOT_DPI)
    fig.patch.set_facecolor('#FFFDF8'); ax.set_facecolor('#FFFDF8')
    ax.hist(delta, bins=60, color=_C_PURPLE, edgecolor='white',
            linewidth=0.5, alpha=0.85)
    ax.axvline(ALGO_DISAGREEMENT_THRESHOLD, color='#CC0000',
               linestyle='--', linewidth=2.5,
               label=f'Threshold {ALGO_DISAGREEMENT_THRESHOLD} deg  '
                     f'-> {n_flag} flagged ({n_flag/max(len(delta),1)*100:.1f}%)')
    ax.set_xlabel('|theta_PCA - theta_Centerline| (deg)', fontsize=13)
    ax.set_ylabel('Number of Fibers', fontsize=13)
    ax.set_title('Algorithm Disagreement Distribution',
                 fontsize=15, fontweight='bold', color='#3E1C00')
    ax.legend(fontsize=11, framealpha=0.8)
    ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    fig.savefig(os.path.join(out, 'delta_theta_histogram.png'), dpi=PLOT_DPI)
    plt.close(fig)
    log("[RFC] Saved: plots/delta_theta_histogram.png")


def save_spatial_rogue_map(img, df_a, df_b, out):
    available = [(df, lbl) for df, lbl in
                 [(df_a, 'Algorithm A -- PCA'),
                  (df_b, 'Algorithm B -- Centerline')]
                 if df is not None and 'misalignment_deg' in df.columns]
    if not available: return
    max_thr = float(max(sorted(THRESHOLDS_DEG)[-1],
                        max(df['misalignment_deg'].max() for df, _ in available)))
    n_plots = len(available)
    fig, axes = plt.subplots(1, n_plots, figsize=(10 * n_plots, 8), dpi=PLOT_DPI)
    if n_plots == 1: axes = [axes]
    fig.patch.set_facecolor('#FFFDF8')
    for ax, (df, label) in zip(axes, available):
        angle_map = np.zeros(img.shape[1:], dtype=np.float32)
        for _, row in df.iterrows():
            lbl   = int(row['label'])
            theta = float(row['misalignment_deg'])
            proj  = (img == lbl).any(axis=0)
            angle_map[proj] = np.maximum(angle_map[proj], theta)
        im = ax.imshow(angle_map, cmap='RdYlGn_r', vmin=0, vmax=max_thr,
                       origin='lower', interpolation='nearest')
        plt.colorbar(im, ax=ax, label='Misalignment Angle (deg)', shrink=0.85)
        ax.set_title(f'Spatial Rogue Map\n{label}',
                     fontsize=13, fontweight='bold', color='#3E1C00')
        ax.set_xlabel('X (voxels)'); ax.set_ylabel('Y (voxels)')
    fig.suptitle('Spatial Rogue Fiber Map  (Z-projection)',
                 fontsize=14, fontweight='bold', y=1.01)
    plt.tight_layout()
    fig.savefig(os.path.join(out, 'spatial_rogue_map.png'),
                dpi=PLOT_DPI, bbox_inches='tight')
    plt.close(fig)
    log("[RFC] Saved: plots/spatial_rogue_map.png")


def _build_fiber_segments(df):
    from matplotlib.colors import Normalize
    max_thr = max(sorted(THRESHOLDS_DEG)[-1],
                  float(df['misalignment_deg'].max())) if len(df) > 0 else 20.0
    norm    = Normalize(vmin=0, vmax=max_thr)
    cmap    = plt.cm.RdYlGn_r
    len_col = ('length_pca_um' if 'length_pca_um' in df.columns
               else 'arc_length_um' if 'arc_length_um' in df.columns else None)
    segs = []
    for _, row in df.iterrows():
        cz, cy, cx = float(row['centroid_z']), float(row['centroid_y']), float(row['centroid_x'])
        az, ay, ax = float(row['axis_z']),     float(row['axis_y']),     float(row['axis_x'])
        L     = float(row[len_col]) / 2.0 if len_col else 50.0
        theta = float(row['misalignment_deg'])
        color = cmap(norm(theta))
        start = (cz - L*az, cy - L*ay, cx - L*ax)
        end   = (cz + L*az, cy + L*ay, cx + L*ax)
        rogue = theta > PRIMARY_THRESHOLD
        hover = (f"Label: {int(row['label'])}<br>Misalignment: {theta:.2f} deg<br>"
                 f"Status: {'ROGUE' if rogue else 'Aligned'}<br>")
        if len_col:
            hover += f"Length: {float(row[len_col]):.1f} um<br>"
        hover += f"Volume: {float(row.get('volume_um3',0)):.1f} um3"
        segs.append({'start': start, 'end': end,
                     'color': color, 'theta': theta,
                     'label': int(row['label']), 'hover': hover,
                     'cx': cx, 'cy': cy, 'cz': cz})
    return segs, max_thr


def save_3d_fiber_visualization(df_a, df_b, out):
    df = df_a if df_a is not None else df_b
    if df is None or 'misalignment_deg' not in df.columns or len(df) == 0: return
    algo_lbl = "Algorithm A (PCA)" if df_a is not None else "Algorithm B (Centerline)"
    segs, max_thr = _build_fiber_segments(df)
    from matplotlib.colors import Normalize
    from matplotlib.cm import ScalarMappable
    from mpl_toolkits.mplot3d import Axes3D  # noqa: F401
    norm = Normalize(vmin=0, vmax=max_thr); cmap = plt.cm.RdYlGn_r
    BG = '#0A0A1E'; FG = '#E8E8FF'
    fig = plt.figure(figsize=(20, 15), dpi=PLOT_DPI); fig.patch.set_facecolor(BG)
    ax3d = fig.add_subplot(2, 2, 1, projection='3d'); ax3d.set_facecolor('#0D0D28')
    for s in segs:
        ax3d.plot([s['start'][2], s['end'][2]],
                  [s['start'][1], s['end'][1]],
                  [s['start'][0], s['end'][0]],
                  color=s['color'], linewidth=1.4, alpha=0.82)
    ax3d.set_xlabel('X (um)', color=FG, fontsize=8); ax3d.set_ylabel('Y (um)', color=FG, fontsize=8)
    ax3d.set_zlabel('Z (um)', color=FG, fontsize=8); ax3d.tick_params(colors=FG, labelsize=6)
    ax3d.view_init(elev=25, azim=-55); ax3d.set_title('3D Isometric View', color=FG, fontsize=11, fontweight='bold')
    proj_cfgs = [
        (2,2,2,'Z-X Projection (Top)','X (um)','Z (um)',2,0),
        (2,2,3,'Z-Y Projection (Front)','Y (um)','Z (um)',1,0),
        (2,2,4,'X-Y Cross-section','X (um)','Y (um)',2,1),
    ]
    for r, c, pos, title, xlabel, ylabel, idx1, idx2 in proj_cfgs:
        ax2 = fig.add_subplot(r, c, pos); ax2.set_facecolor('#0D0D28')
        for s in segs:
            ax2.plot([s['start'][idx1], s['end'][idx1]],
                     [s['start'][idx2], s['end'][idx2]],
                     color=s['color'], linewidth=1.2, alpha=0.75)
        ax2.set_xlabel(xlabel, color=FG, fontsize=9); ax2.set_ylabel(ylabel, color=FG, fontsize=9)
        ax2.tick_params(colors=FG, labelsize=7); ax2.set_title(title, color=FG, fontsize=10, fontweight='bold')
    sm = ScalarMappable(cmap=cmap, norm=norm); sm.set_array([])
    cbar_ax = fig.add_axes([0.92, 0.15, 0.015, 0.65]); cbar = fig.colorbar(sm, cax=cbar_ax)
    cbar.set_label('Misalignment Angle (deg)', color=FG, fontsize=10)
    cbar.ax.yaxis.set_tick_params(color=FG); plt.setp(cbar.ax.yaxis.get_ticklabels(), color=FG)
    n_rogue = int((df['misalignment_deg'] > PRIMARY_THRESHOLD).sum())
    fig.suptitle(f'3D Fiber Orientation Map\n{len(segs)} fibers | {algo_lbl} | {n_rogue} rogue (>{PRIMARY_THRESHOLD} deg)',
                 color=FG, fontsize=13, fontweight='bold', y=0.98)
    plt.subplots_adjust(left=0.05, right=0.90, top=0.93, bottom=0.05, wspace=0.30, hspace=0.35)
    fig.savefig(os.path.join(out, 'fiber_3d_overview.png'), dpi=PLOT_DPI, facecolor=BG, bbox_inches='tight')
    plt.close(fig); log("[RFC] Saved: plots/fiber_3d_overview.png")


def save_3d_fiber_interactive(df_a, df_b, out):
    try:
        import plotly.graph_objects as go
    except ImportError:
        log("[RFC]   plotly not installed -- skipping fiber_3d_interactive.html")
        log("[RFC]   Install with:  pip install plotly"); return
    df = df_a if df_a is not None else df_b
    if df is None or 'misalignment_deg' not in df.columns or len(df) == 0: return
    algo_lbl = "Algorithm A — PCA" if df_a is not None else "Algorithm B — Centerline"
    if df_a is not None and df_b is not None: algo_lbl = "Both Algorithms"
    segs, max_thr = _build_fiber_segments(df)
    xs, ys, zs, cx_pts, cy_pts, cz_pts, marker_colors, hover_texts = [], [], [], [], [], [], [], []
    for s in segs:
        xs += [s['start'][2], s['end'][2], None]; ys += [s['start'][1], s['end'][1], None]
        zs += [s['start'][0], s['end'][0], None]
        cx_pts.append(s['cx']); cy_pts.append(s['cy']); cz_pts.append(s['cz'])
        marker_colors.append(s['theta']); hover_texts.append(s['hover'])
    fig = go.Figure()
    fig.add_trace(go.Scatter3d(x=xs, y=ys, z=zs, mode='lines',
                               line=dict(color='rgba(160,160,200,0.35)', width=2),
                               name='Fiber axes', hoverinfo='skip'))
    fig.add_trace(go.Scatter3d(x=cx_pts, y=cy_pts, z=cz_pts, mode='markers',
                               marker=dict(size=5, color=marker_colors,
                                           colorscale='RdYlGn_r', cmin=0, cmax=max_thr,
                                           colorbar=dict(title=dict(text='Misalignment (deg)',
                                                                    font=dict(color='white')),
                                                         thickness=16, len=0.65,
                                                         tickfont=dict(color='white')),
                                           opacity=0.92),
                               text=hover_texts, hovertemplate='%{text}<extra></extra>',
                               name='Fiber centroids'))
    n_rogue = int((df['misalignment_deg'] > PRIMARY_THRESHOLD).sum())
    fig.update_layout(
        title=dict(text=f'Interactive 3D Fiber Map<br><sub>{len(segs)} fibers | {algo_lbl} | '
                        f'{n_rogue} rogue > {PRIMARY_THRESHOLD} deg | Rotate: drag | Zoom: scroll</sub>',
                   x=0.5, font=dict(size=15, color='white')),
        scene=dict(xaxis=dict(title='X (um)', gridcolor='#2A2A55', backgroundcolor='#080818', color='white'),
                   yaxis=dict(title='Y (um)', gridcolor='#2A2A55', backgroundcolor='#080818', color='white'),
                   zaxis=dict(title='Z (um)', gridcolor='#2A2A55', backgroundcolor='#080818', color='white'),
                   bgcolor='#080818', camera=dict(eye=dict(x=1.4, y=1.0, z=0.8))),
        paper_bgcolor='#0A0A1E', font=dict(color='white', size=11),
        legend=dict(x=0.01, y=0.98, bgcolor='rgba(20,20,50,0.8)'),
        margin=dict(l=0, r=0, t=90, b=0))
    fig.write_html(os.path.join(out, 'fiber_3d_interactive.html'), include_plotlyjs='cdn')
    log("[RFC] Saved: plots/fiber_3d_interactive.html")


# ─────────────────────────────────────────────────────────────
# ORIENTATION ANALYSIS PLOTS
# ─────────────────────────────────────────────────────────────

def _angle_hist(ax, vals, xlabel, title, color, bins=36):
    ax.hist(vals, bins=bins, color=color, edgecolor='white', linewidth=0.5, alpha=0.85)
    ax.set_xlabel(xlabel, fontsize=12)
    ax.set_ylabel('Number of Fibers', fontsize=12)
    ax.set_title(title, fontsize=14, fontweight='bold', color='#3E1C00')
    ax.spines[['top', 'right']].set_visible(False)


def save_orientation_angle_histograms(df, out):
    """Generate azimuthal, polar, and out-of-plane elevation histograms."""
    BG = '#FFFDF8'
    for col, fname, xlabel, title in [
        ('azimuthal_angle_deg',    'hist_azimuthal_angle.png',
         'Azimuthal Angle (deg)',  'Fiber Azimuthal Angle Distribution'),
        ('polar_angle_deg',        'hist_polar_angle.png',
         'Polar Angle from Z-axis (deg)', 'Fiber Polar Angle Distribution'),
        ('out_of_plane_angle_deg', 'hist_out_of_plane.png',
         'Out-of-Plane (Elevation) Angle (deg)', 'Fiber Elevation Angle Distribution'),
    ]:
        if col not in df.columns:
            continue
        vals = df[col].dropna().values
        if len(vals) == 0:
            continue
        fig, ax = plt.subplots(figsize=(11, 6), dpi=PLOT_DPI)
        fig.patch.set_facecolor(BG); ax.set_facecolor(BG)
        _angle_hist(ax, vals, xlabel, title, _C_PURPLE)
        ax.axvline(float(np.mean(vals)), color=_C_ORANGE, linestyle='--',
                   linewidth=2, label=f'Mean: {np.mean(vals):.1f} deg')
        ax.legend(fontsize=10, framealpha=0.8)
        plt.tight_layout()
        fig.savefig(os.path.join(out, fname), dpi=PLOT_DPI)
        plt.close(fig)
        log(f"[RFC] Saved: plots/{fname}")


def save_local_coherence_histogram(df, out):
    """Histogram of local orientation coherence values."""
    if 'local_orientation_coherence' not in df.columns:
        return
    vals = df['local_orientation_coherence'].dropna().values
    if len(vals) == 0:
        return
    BG = '#FFFDF8'
    fig, ax = plt.subplots(figsize=(11, 6), dpi=PLOT_DPI)
    fig.patch.set_facecolor(BG); ax.set_facecolor(BG)
    ax.hist(vals, bins=40, color=_C_PURPLE, edgecolor='white', linewidth=0.5, alpha=0.85)
    ax.axvline(float(np.mean(vals)), color=_C_ORANGE, linestyle='--', linewidth=2,
               label=f'Mean coherence: {np.mean(vals):.3f}')
    ax.set_xlabel('Local Orientation Coherence (0=random, 1=perfectly aligned)', fontsize=12)
    ax.set_ylabel('Number of Fibers', fontsize=12)
    ax.set_title('Local Orientation Coherence Distribution',
                 fontsize=14, fontweight='bold', color='#3E1C00')
    ax.set_xlim(0, 1.05)
    ax.legend(fontsize=10, framealpha=0.8)
    ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    fig.savefig(os.path.join(out, 'hist_local_coherence.png'), dpi=PLOT_DPI)
    plt.close(fig)
    log("[RFC] Saved: plots/hist_local_coherence.png")


def save_polar_rose_plot(df, out):
    """Polar rose plot showing azimuthal orientation distribution."""
    if 'azimuthal_angle_deg' not in df.columns:
        return
    az = df['azimuthal_angle_deg'].dropna().values
    if len(az) == 0:
        return
    BG = '#FFFDF8'
    n_bins = 36
    az_rad  = np.deg2rad(az)
    counts, bin_edges = np.histogram(az_rad, bins=n_bins,
                                     range=(-np.pi, np.pi))
    bin_centers = 0.5 * (bin_edges[:-1] + bin_edges[1:])
    width = 2 * np.pi / n_bins

    fig, ax = plt.subplots(figsize=(8, 8), dpi=PLOT_DPI,
                           subplot_kw=dict(projection='polar'))
    fig.patch.set_facecolor(BG); ax.set_facecolor(BG)
    bars = ax.bar(bin_centers, counts, width=width * 0.9,
                  align='center', alpha=0.85, edgecolor='white', linewidth=0.4)
    norm_c = counts / (counts.max() + 1e-12)
    for bar, nc in zip(bars, norm_c):
        bar.set_facecolor(plt.cm.plasma(0.2 + 0.6 * nc))
    ax.set_theta_zero_location('E')
    ax.set_theta_direction(1)
    ax.set_title('Azimuthal Orientation Rose Plot\n(Fiber in-plane directions)',
                 fontsize=13, fontweight='bold', color='#3E1C00', pad=20)
    ax.tick_params(labelsize=9)
    plt.tight_layout()
    fig.savefig(os.path.join(out, 'polar_orientation_rose.png'), dpi=PLOT_DPI)
    plt.close(fig)
    log("[RFC] Saved: plots/polar_orientation_rose.png")


def save_orientation_tensor_heatmap(rec, out):
    """3×3 orientation tensor heatmap from fiber axis vectors."""
    axes = [r['_axis'] for r in rec if r.get('_axis') is not None]
    if len(axes) < 2:
        return
    vecs  = np.array(axes, dtype=float)
    norms = np.linalg.norm(vecs, axis=1, keepdims=True)
    vecs  = vecs / np.where(norms > 1e-12, norms, 1.0)
    T     = (vecs.T @ vecs) / len(vecs)
    labels = ['Z', 'Y', 'X']
    BG = '#FFFDF8'
    fig, ax = plt.subplots(figsize=(6, 5), dpi=PLOT_DPI)
    fig.patch.set_facecolor(BG); ax.set_facecolor(BG)
    im = ax.imshow(T, cmap='RdYlGn', vmin=0, vmax=1, aspect='auto')
    plt.colorbar(im, ax=ax, label='Tensor component value')
    ax.set_xticks([0, 1, 2]); ax.set_yticks([0, 1, 2])
    ax.set_xticklabels(labels, fontsize=13, fontweight='bold')
    ax.set_yticklabels(labels, fontsize=13, fontweight='bold')
    for i in range(3):
        for j in range(3):
            ax.text(j, i, f'{T[i, j]:.3f}', ha='center', va='center',
                    fontsize=12, fontweight='bold',
                    color='white' if T[i, j] < 0.5 else '#1A0A00')
    ax.set_title('Orientation Tensor  T  (3×3)\n'
                 '(diagonal = alignment; off-diagonal = cross-correlation)',
                 fontsize=12, fontweight='bold', color='#3E1C00')
    plt.tight_layout()
    fig.savefig(os.path.join(out, 'orientation_tensor_heatmap.png'), dpi=PLOT_DPI)
    plt.close(fig)
    log("[RFC] Saved: plots/orientation_tensor_heatmap.png")


def save_plots(df_a, df_b, img, plot_dir):
    df_src = df_b if df_b is not None else df_a   # primary source for orientation plots
    if df_a is not None:
        a = df_a['misalignment_deg'].values
        _save_histogram(a, 'PCA',        'Algorithm A -- PCA', plot_dir)
        _save_cdf(      a, 'PCA',        'Algorithm A -- PCA', plot_dir)
        _save_bar(      a, 'PCA',        'Algorithm A -- PCA', plot_dir)
    if df_b is not None:
        b = df_b['misalignment_deg'].values
        _save_histogram(b, 'Centerline', 'Algorithm B -- Centerline', plot_dir)
        _save_cdf(      b, 'Centerline', 'Algorithm B -- Centerline', plot_dir)
        _save_bar(      b, 'Centerline', 'Algorithm B -- Centerline', plot_dir)
        save_straightness_histogram(df_b, plot_dir)
        save_waviness_histogram(df_b, plot_dir)
    save_threshold_rogue_summary_combined(df_a, df_b, plot_dir)
    save_spatial_rogue_map(img, df_a, df_b, plot_dir)
    if df_a is not None and df_b is not None:
        save_comparison_scatter(df_a, df_b, plot_dir)
        save_delta_theta_histogram(df_a, df_b, plot_dir)
    save_3d_fiber_visualization(df_a, df_b, plot_dir)
    save_3d_fiber_interactive(df_a, df_b, plot_dir)
    # Orientation analysis plots (shared — uses Centerline if available, else PCA)
    if df_src is not None:
        save_orientation_angle_histograms(df_src, plot_dir)
        save_local_coherence_histogram(df_src, plot_dir)
        save_polar_rose_plot(df_src, plot_dir)


# ─────────────────────────────────────────────────────────────
# ORIENTATION SUMMARY
# ─────────────────────────────────────────────────────────────

def save_orientation_summary(rec_a, rec_b, df_a, df_b, out):
    axes   = []
    src_df = None
    if rec_a:
        axes   = [r['_axis'] for r in rec_a if r.get('_axis') is not None]
        src_df = df_a
    elif rec_b:
        axes   = [r['_axis'] for r in rec_b if r.get('_axis') is not None]
        src_df = df_b
    if len(axes) < 2 or src_df is None:
        log("[RFC]   Not enough fibers for orientation summary."); return
    vecs  = np.array(axes, dtype=float)
    norms = np.linalg.norm(vecs, axis=1, keepdims=True)
    vecs  = vecs / np.where(norms > 1e-12, norms, 1.0)
    T     = (vecs.T @ vecs) / len(vecs)
    T_ev  = np.linalg.eigvalsh(T)[::-1]
    alignment_index = float(T_ev[0]); dispersion = float(1.0 - alignment_index)
    az_col = (src_df['azimuthal_angle_deg'].dropna().values
              if 'azimuthal_angle_deg' in src_df.columns else np.array([]))
    if len(az_col) > 0:
        counts, _ = np.histogram(az_col, bins=36, range=(-180, 180))
        probs = counts / max(counts.sum(), 1); probs = probs[probs > 0]
        entropy = float(-np.sum(probs * np.log2(probs)))
    else:
        entropy = np.nan
    summary = {
        'n_fibers': int(len(vecs)), 'alignment_index': round(alignment_index, 6),
        'orientation_dispersion': round(dispersion, 6),
        'orientation_entropy_bits': round(entropy, 6) if not np.isnan(entropy) else '',
        'tensor_eigenvalue_1': round(float(T_ev[0]), 6),
        'tensor_eigenvalue_2': round(float(T_ev[1]), 6),
        'tensor_eigenvalue_3': round(float(T_ev[2]), 6),
        'T_zz': round(float(T[0,0]),6), 'T_zy': round(float(T[0,1]),6),
        'T_zx': round(float(T[0,2]),6), 'T_yy': round(float(T[1,1]),6),
        'T_yx': round(float(T[1,2]),6), 'T_xx': round(float(T[2,2]),6),
    }
    for col, key in [('azimuthal_angle_deg','mean_azimuthal_deg'),
                     ('azimuthal_angle_deg','std_azimuthal_deg'),
                     ('polar_angle_deg','mean_polar_deg'),('polar_angle_deg','std_polar_deg'),
                     ('out_of_plane_angle_deg','mean_out_of_plane_deg'),
                     ('out_of_plane_angle_deg','std_out_of_plane_deg'),
                     ('local_orientation_coherence','mean_local_coherence')]:
        stat = 'std' if key.startswith('std') else 'mean'
        summary[key] = (round(float(getattr(src_df[col].dropna(), stat)()), 4)
                        if col in src_df.columns and len(src_df[col].dropna()) > 0 else '')
    pd.DataFrame([summary]).to_csv(os.path.join(out, 'orientation_summary.csv'), index=False)
    log("[RFC] Saved: plots/orientation_summary.csv")


# ─────────────────────────────────────────────────────────────
# QC REPORT
# ─────────────────────────────────────────────────────────────

def write_qc_report(img_shape, voxel, n_raw, n_accepted,
                    df_a, df_b, gdir_a, gdir_b, elapsed, dirs):
    n_rej  = n_raw - n_accepted
    lines  = ["=" * 70,
               "  Rogue Fiber Quantification",
               "  Clemson University  |  Raj Kumar  |  v4.0",
               "=" * 70,
               f"Date/Time   : {time.strftime('%Y-%m-%d %H:%M:%S')}",
               f"Runtime     : {elapsed:.1f} s", "",
               "--- Inputs ---",
               f"Label map   : {INPUT_LABELMAP}",
               f"Output dir  : {OUTPUT_DIR}",
               f"Volume shape: {img_shape}",
               f"Voxel spacing: {voxel[2]:.4f} x {voxel[1]:.4f} x {voxel[0]:.4f}  um (X,Y,Z)", "",
               "--- Filtering ---",
               f"Min voxels  : {MIN_VOXELS_PER_FIBER}",
               f"Min Z-span  : {MIN_Z_SPAN}",
               f"Min anisotropy: {MIN_ANISOTROPY_L1_L2}", "",
               "--- Label statistics ---",
               f"Raw labels  : {n_raw}",
               f"Accepted    : {n_accepted}",
               f"Rejected    : {n_rej}", "",
               "--- Reference direction ---",
               f"Mode        : {REFERENCE_MODE}"]
    if gdir_a is not None:
        lines.append(f"v_ref PCA  (Z,Y,X): {gdir_a.round(4)}")
    if REFERENCE_MODE in ('known', 'both'):
        lines.append(f"Known v_ref (Z,Y,X): [{KNOWN_VREF_Z}, {KNOWN_VREF_Y}, {KNOWN_VREF_X}]")
    lines += ["", "--- Rogue fractions ---", f"Algorithm: {ALGORITHM}"]
    for algo, df in [('PCA', df_a), ('Centerline', df_b)]:
        if df is None: continue
        a = df['misalignment_deg'].values
        for thr in sorted(THRESHOLDS_DEG):
            pct = np.mean(a <= thr) * 100
            lines.append(f"  {algo:<12} <= {thr:2d} deg : "
                         f"{pct:.1f}%  ({int((a<=thr).sum())}/{len(a)} fibers)")
    lines += ["", "=" * 70, f"  Results -> {OUTPUT_DIR}", "=" * 70]
    with open(os.path.join(dirs['base'], 'QC_report.txt'), 'w', encoding='utf-8') as f:
        f.write('\n'.join(lines))
    log("[RFC] Saved: QC_report.txt")


# ─────────────────────────────────────────────────────────────
# MAIN
# ─────────────────────────────────────────────────────────────

def main():
    start_time = time.time()
    log("=" * 64)
    log("   Rogue Fiber Quantification  v4.0")
    log("   Clemson University  |  Raj Kumar")
    log("=" * 64)
    log(f"Label map  : {INPUT_LABELMAP}")
    log(f"Output     : {OUTPUT_DIR}")
    log(f"Algorithm  : {ALGORITHM}")
    log(f"Run mode   : {RUN_MODE}")

    dirs  = setup_output_dirs(OUTPUT_DIR)
    voxel = (VOXEL_SIZE_Z, VOXEL_SIZE_Y, VOXEL_SIZE_X)

    # ── Stage 2+3 only: load existing filtered labels ─────────────────────────
    if RUN_MODE == "stage23_only":
        lrel_path = os.path.join(dirs['base'], 'L_reliable.tif')
        if not os.path.isfile(lrel_path):
            log(f"[RFC] ERROR: L_reliable.tif not found at {lrel_path}")
            log("[RFC]   Run Stage 1 first."); sys.exit(1)
        log(f"\n[RFC] Stage23-only: loading {lrel_path}")
        L_reliable   = tifffile.imread(lrel_path).astype(np.int32)
        reliable_all = [int(x) for x in np.unique(L_reliable) if x > 0]
        log(f"[RFC]   {len(reliable_all)} labels loaded")
        _run_stages23(L_reliable, reliable_all, voxel, dirs, start_time)
        return

    # ── Guard ─────────────────────────────────────────────────────────────────
    if not INPUT_LABELMAP or not os.path.isfile(INPUT_LABELMAP):
        log("[RFC] ERROR: Instance label map is mandatory.")
        log("[RFC]   Please select it in Input Files."); sys.exit(1)

    # ── Stage 1A: Load label map ───────────────────────────────────────────────
    log("\n[RFC] -- Stage 1A: Load Instance Label Map --------------")
    img, raw_lbls = load_labelmap(INPUT_LABELMAP)

    # ── Stage 1B: Basic filtering ──────────────────────────────────────────────
    log("\n[RFC] -- Stage 1B: Basic Filtering ----------------------")
    accepted = filter_labels(img, raw_lbls, voxel)
    if not accepted:
        log("[RFC] ERROR: No fibers passed filtering. Adjust parameters."); sys.exit(1)

    L_reliable = img.copy()
    L_reliable[~np.isin(img, accepted)] = 0
    _imsave(os.path.join(dirs['base'], 'L_reliable.tif'), L_reliable)
    log(f"[RFC] Saved: L_reliable.tif  ({len(accepted)} labels)")

    # ── Stage 1 only ─────────────────────────────────────────────────────────
    if RUN_MODE == "stage1_only":
        elapsed = time.time() - start_time
        log("\n" + "=" * 64)
        log("   Stage 1 Complete")
        log(f"   Accepted: {len(accepted)} / {len(raw_lbls)}")
        log(f"   Runtime : {elapsed:.1f} s")
        log("=" * 64)
        return

    # ── Stage 2+3 ─────────────────────────────────────────────────────────────
    _run_stages23(L_reliable, accepted, voxel, dirs, start_time,
                  img_shape=img.shape, n_raw=len(raw_lbls), n_accepted=len(accepted))


def _run_stages23(L_reliable, reliable_all, voxel, dirs, start_time,
                  img_shape=None, n_raw=0, n_accepted=0):
    rec_a = rec_b = None
    gdir_a = gdir_b = doa_a = doa_b = None
    cl_pts_rows = []

    if ALGORITHM in ("PCA", "BOTH"):
        log("\n[RFC] -- Stage 2A: PCA Orientation ----------------------")
        rec_a = run_pca(L_reliable, reliable_all, voxel)
        if rec_a:
            gdir_data, doa_a = compute_global_direction(rec_a, WEIGHT_MODE)
            gdir_a = known_reference_vector() if REFERENCE_MODE == 'known' else gdir_data
            if REFERENCE_MODE == 'known':
                log(f"[RFC]   Using known reference for PCA classification: {gdir_a.round(4)}")
            rec_a = classify_fibers(rec_a, gdir_a, 'A')
            if REFERENCE_MODE in ('known', 'both'):
                kv = known_reference_vector()
                rec_a = classify_fibers(rec_a, kv, 'A', suffix='_known')

    if ALGORITHM in ("CENTERLINE", "BOTH"):
        log("\n[RFC] -- Stage 2B: Centroid Centerline ------------------")
        rec_b, cl_pts_rows = run_centerline(L_reliable, reliable_all, voxel)
        if rec_b:
            if gdir_a is not None:
                gdir_b, doa_b = gdir_a, doa_a
                log(f"[RFC]   Shared reference from A: {gdir_a.round(4)}")
            else:
                gdir_data, doa_b = compute_global_direction(rec_b, WEIGHT_MODE)
                gdir_b = known_reference_vector() if REFERENCE_MODE == 'known' else gdir_data
                if REFERENCE_MODE == 'known':
                    log(f"[RFC]   Using known reference for Centerline classification: {gdir_b.round(4)}")
            rec_b = classify_fibers(rec_b, gdir_b, 'B')
            if REFERENCE_MODE in ('known', 'both'):
                kv = known_reference_vector()
                rec_b = classify_fibers(rec_b, kv, 'B', suffix='_known')

    log("\n[RFC] -- Stage 3A: CSV Outputs --------------------------")
    df_a, df_b = save_csv(rec_a, rec_b, gdir_a, gdir_b, doa_a, doa_b, dirs)
    if cl_pts_rows:
        pd.DataFrame(cl_pts_rows).to_csv(
            os.path.join(dirs['orientation'], 'centerline_points.csv'), index=False)
        log("[RFC] Saved: orientation/centerline_points.csv")

    log("\n[RFC] -- Stage 3B: Rogue TIFFs --------------------------")
    if df_a is not None:
        save_rogue_tif(L_reliable, df_a, PRIMARY_THRESHOLD, dirs['rogue_maps'], 'pca')
    if df_b is not None:
        save_rogue_tif(L_reliable, df_b, PRIMARY_THRESHOLD, dirs['rogue_maps'], 'centerline')

    log("\n[RFC] -- Stage 3C: Plots --------------------------------")
    save_plots(df_a, df_b, L_reliable, dirs['plots'])

    log("\n[RFC] -- Stage 3D: Orientation Summary ------------------")
    save_orientation_summary(rec_a, rec_b, df_a, df_b, dirs['plots'])

    # Orientation tensor heatmap (needs raw axis vectors from records)
    rec_src = rec_b if rec_b else rec_a
    if rec_src:
        save_orientation_tensor_heatmap(rec_src, dirs['plots'])

    elapsed = time.time() - start_time
    write_qc_report(img_shape or L_reliable.shape, voxel,
                    n_raw, n_accepted, df_a, df_b, gdir_a, gdir_b, elapsed, dirs)

    log("\n" + "=" * 64)
    log("   Done!")
    if rec_a: log(f"   Algorithm A (PCA)        : {len(rec_a)} fibers")
    if rec_b: log(f"   Algorithm B (Centerline) : {len(rec_b)} fibers")
    log(f"   Results -> {OUTPUT_DIR}")
    log("=" * 64)


if __name__ == '__main__':
    try:
        main()
    except Exception as exc:
        import traceback
        print(f"\n[RFC] UNHANDLED EXCEPTION: {type(exc).__name__}: {exc}", flush=True)
        traceback.print_exc()
        sys.exit(1)
