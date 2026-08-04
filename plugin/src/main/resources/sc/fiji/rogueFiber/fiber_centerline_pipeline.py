"""
Fiber Centerline Comparator — Python pipeline
Clemson University, Mechanical Engineering
Author: Raj Kumar

Compares fiber centerlines before (high-envelope binary mask) and after
(instance label map) cleaning/separation to evaluate architecture preservation.
No segmentation, cleaning, or morphological alteration is performed on inputs.
"""

from __future__ import annotations
import os, sys, json, time
import numpy as np
from pathlib import Path

# ── Patched parameters (replaced by FiberCLRunner before execution) ───────────
RAW_MASK_PATH      = r""
INSTANCE_MAP_PATH  = r""
OUTPUT_DIR         = r""
VOXEL_X            = 1.895
VOXEL_Y            = 1.895
VOXEL_Z            = 1.895
TOLERANCE_UM       = 5.0
TOLERANCE_IN_VOXELS = False
MIN_BRANCH_LENGTH  = 0.0
DO_VISUAL_OVERLAYS = True
DO_GRAPH_TABLES    = True
DO_COMPARISON_MAPS = True
DO_CSV_EXPORT      = True
# ─────────────────────────────────────────────────────────────────────────────

def log(msg: str):
    print(msg, flush=True)

# ════════════════════════════════════════════════════════════════════════════
#  DEPENDENCY CHECK
# ════════════════════════════════════════════════════════════════════════════

def check_deps():
    missing = []
    for pkg in ["tifffile", "skimage", "scipy", "numpy", "matplotlib", "pandas"]:
        try:
            __import__(pkg if pkg != "skimage" else "skimage")
        except ImportError:
            missing.append(pkg if pkg != "skimage" else "scikit-image")
    if missing:
        log(f"[FCL] ERROR — missing packages: {', '.join(missing)}")
        log("[FCL] Install with:  pip install " + " ".join(missing))
        sys.exit(1)

# ════════════════════════════════════════════════════════════════════════════
#  INPUT / OUTPUT
# ════════════════════════════════════════════════════════════════════════════

def load_tiff_stack(path: str) -> np.ndarray:
    import tifffile
    arr = tifffile.imread(path)
    if arr.ndim == 2:
        arr = arr[np.newaxis]   # treat 2D as single-slice 3D
    return arr


def validate_inputs(raw_mask: np.ndarray, instance_map: np.ndarray):
    """Confirm binary mask and integer label map without modifying either."""
    unique_raw = np.unique(raw_mask)
    if not np.all(np.isin(unique_raw, [0, 1, 255])):
        log("[FCL] WARNING — binary mask contains values other than 0/1/255; treating >0 as foreground.")
    if raw_mask.shape != instance_map.shape:
        log(f"[FCL] WARNING — shape mismatch: raw={raw_mask.shape} inst={instance_map.shape}")
        log("[FCL] Shapes do not match — continuing but comparison may be unreliable.")
    log(f"[FCL] Raw mask    : shape={raw_mask.shape} dtype={raw_mask.dtype} "
        f"foreground_voxels={np.sum(raw_mask > 0)}")
    n_labels = len(np.unique(instance_map)) - 1   # exclude background
    log(f"[FCL] Instance map: shape={instance_map.shape} dtype={instance_map.dtype} "
        f"n_instances={n_labels}")


# ════════════════════════════════════════════════════════════════════════════
#  SKELETONIZATION
# ════════════════════════════════════════════════════════════════════════════

def skeletonize_3d(binary_vol: np.ndarray) -> np.ndarray:
    """Return a binary skeleton of a boolean or 0/1 3D volume."""
    from skimage.morphology import skeletonize
    return skeletonize(binary_vol > 0).astype(np.uint8)


def extract_raw_skeleton(raw_mask: np.ndarray) -> np.ndarray:
    log("[FCL] Skeletonizing high-envelope binary mask...")
    t0 = time.time()
    skel = skeletonize_3d(raw_mask)
    log(f"[FCL]   Done in {time.time()-t0:.1f}s  — skeleton voxels: {skel.sum()}")
    return skel


def extract_instance_skeletons(instance_map: np.ndarray):
    """
    Skeletonize each instance separately.
    Returns:
        skel_labeled  : uint32 array — same label ID on each skeleton branch
        per_instance  : dict {label_id -> binary skeleton ndarray}
    """
    log("[FCL] Skeletonizing each instance separately...")
    labels = np.unique(instance_map)
    labels = labels[labels > 0]
    log(f"[FCL]   Processing {len(labels)} instances...")

    skel_labeled = np.zeros(instance_map.shape, dtype=np.uint32)
    per_instance = {}

    for i, lid in enumerate(labels):
        if (i + 1) % 50 == 0 or i == 0:
            log(f"[FCL]   Instance {i+1}/{len(labels)} ...")
        binary = (instance_map == lid).astype(np.uint8)
        sk = skeletonize_3d(binary)
        per_instance[int(lid)] = sk
        skel_labeled[sk > 0] = lid

    total_voxels = (skel_labeled > 0).sum()
    log(f"[FCL]   Instance skeleton voxels: {total_voxels}")
    return skel_labeled, per_instance


# ════════════════════════════════════════════════════════════════════════════
#  SKELETON GRAPH CONSTRUCTION
# ════════════════════════════════════════════════════════════════════════════

# 26-connectivity offsets in 3D
_OFFSETS_26 = [(dz, dy, dx)
               for dz in (-1, 0, 1)
               for dy in (-1, 0, 1)
               for dx in (-1, 0, 1)
               if not (dz == 0 and dy == 0 and dx == 0)]


def neighbor_count_map(skel: np.ndarray) -> np.ndarray:
    """For each skeleton voxel, count its 26-connected skeleton neighbours."""
    from scipy.ndimage import convolve
    kernel = np.ones((3, 3, 3), dtype=np.uint8)
    kernel[1, 1, 1] = 0
    skel_bin = (skel > 0).astype(np.uint8)
    counts = convolve(skel_bin, kernel, mode='constant', cval=0)
    counts[skel_bin == 0] = 0
    return counts


def classify_skeleton_voxels(skel: np.ndarray):
    """
    Returns:
        endpoints  : bool array (degree == 1)
        junctions  : bool array (degree >= 3)
        branches   : bool array (degree == 2)
        degrees    : int array
    """
    deg = neighbor_count_map(skel)
    skel_bin = skel > 0
    endpoints  = skel_bin & (deg == 1)
    junctions  = skel_bin & (deg >= 3)
    branches   = skel_bin & (deg == 2)
    return endpoints, junctions, branches, deg


def trace_branches(skel: np.ndarray, endpoints: np.ndarray, junctions: np.ndarray,
                   spacing: np.ndarray):
    """
    Trace all branches between node voxels (endpoints + junctions).
    Returns a list of dicts, one per branch.
    """
    from scipy.ndimage import label as nd_label

    skel_bin = skel > 0
    nodes = endpoints | junctions

    # Assign unique node IDs
    node_id_map = np.zeros(skel.shape, dtype=np.int32)
    nz, ny, nx_  = np.nonzero(nodes)
    node_coords  = list(zip(nz.tolist(), ny.tolist(), nx_.tolist()))
    node_ids_at  = {}
    for nid, (z, y, x) in enumerate(node_coords, start=1):
        node_id_map[z, y, x] = nid
        node_ids_at[(z, y, x)] = nid

    # BFS/flood to trace individual branches
    visited = np.zeros(skel.shape, dtype=bool)
    visited[nodes] = True          # nodes are already "processed"

    branches_out = []
    branch_id = 0

    # Seed from each node and walk along branch voxels
    for start_nid, (sz, sy, sx) in enumerate(node_coords, start=1):
        for dz, dy, dx in _OFFSETS_26:
            nz2, ny2, nx2 = sz + dz, sy + dy, sx + dx
            if not (0 <= nz2 < skel.shape[0] and 0 <= ny2 < skel.shape[1]
                    and 0 <= nx2 < skel.shape[2]):
                continue
            if not skel_bin[nz2, ny2, nx2]:
                continue
            if visited[nz2, ny2, nx2]:
                continue
            # Walk along this branch
            path = [(sz, sy, sx), (nz2, ny2, nx2)]
            visited[nz2, ny2, nx2] = True
            cz, cy, cx = nz2, ny2, nx2
            while True:
                found_next = False
                for dz2, dy2, dx2 in _OFFSETS_26:
                    az, ay, ax_ = cz + dz2, cy + dy2, cx + dx2
                    if not (0 <= az < skel.shape[0] and 0 <= ay < skel.shape[1]
                            and 0 <= ax_ < skel.shape[2]):
                        continue
                    if not skel_bin[az, ay, ax_]:
                        continue
                    if visited[az, ay, ax_]:
                        # Hit another node or already-visited → end of branch
                        if nodes[az, ay, ax_]:
                            path.append((az, ay, ax_))
                        break
                    visited[az, ay, ax_] = True
                    path.append((az, ay, ax_))
                    cz, cy, cx = az, ay, ax_
                    found_next = True
                    break
                if not found_next:
                    break

            if len(path) < 2:
                continue

            # Measure branch length in physical units
            path_arr = np.array(path, dtype=float)
            diffs     = np.diff(path_arr, axis=0) * spacing
            seg_lens  = np.linalg.norm(diffs, axis=1)
            arc_len   = float(seg_lens.sum())

            # Chord length (endpoint-to-endpoint straight line)
            chord_vec  = (path_arr[-1] - path_arr[0]) * spacing
            chord_len  = float(np.linalg.norm(chord_vec))

            tortuosity = arc_len / chord_len if chord_len > 0 else 1.0

            start_node = node_id_map[sz, sy, sx]
            end_coord  = path[-1]
            end_node   = node_id_map[end_coord[0], end_coord[1], end_coord[2]]

            branch_id += 1
            branches_out.append({
                "branch_id":    branch_id,
                "start_node":   int(start_node),
                "end_node":     int(end_node),
                "path_voxels":  path,
                "arc_length":   arc_len,
                "chord_length": chord_len,
                "tortuosity":   tortuosity,
                "n_voxels":     len(path),
            })

    # Handle any isolated skeleton voxels not reached (rare edge case)
    iso_mask = skel_bin & ~visited
    if iso_mask.any():
        iz, iy, ix = np.nonzero(iso_mask)
        for z, y, x in zip(iz, iy, ix):
            branch_id += 1
            branches_out.append({
                "branch_id":    branch_id,
                "start_node":   0,
                "end_node":     0,
                "path_voxels":  [(int(z), int(y), int(x))],
                "arc_length":   0.0,
                "chord_length": 0.0,
                "tortuosity":   1.0,
                "n_voxels":     1,
            })

    return branches_out, node_coords, node_id_map


def build_graph_metrics(skel: np.ndarray, spacing: np.ndarray):
    """Full graph extraction from a binary skeleton."""
    from scipy.ndimage import label as nd_label

    endpoints, junctions, _, degrees = classify_skeleton_voxels(skel)
    branches_list, node_coords, node_id_map = trace_branches(
        skel, endpoints, junctions, spacing)

    # Connected components
    skel_bin = skel > 0
    _, n_components = nd_label(skel_bin)

    total_length = sum(b["arc_length"] for b in branches_list)
    n_endpoints  = int(endpoints.sum())
    n_junctions  = int(junctions.sum())

    metrics = {
        "total_length_um":  total_length,
        "n_endpoints":      n_endpoints,
        "n_junctions":      n_junctions,
        "n_branches":       len(branches_list),
        "n_components":     n_components,
        "graph_connectivity": (n_junctions / max(n_endpoints, 1)),
    }
    return metrics, branches_list, node_coords, node_id_map, endpoints, junctions


def build_instance_graphs(per_instance: dict, spacing: np.ndarray):
    """Run graph extraction for every instance skeleton."""
    inst_metrics = {}
    inst_branches = {}
    inst_nodes    = {}
    for lid, sk in per_instance.items():
        if sk.sum() == 0:
            continue
        m, brs, ncoords, nmap, ep, jct = build_graph_metrics(sk, spacing)
        m["instance_id"] = lid
        inst_metrics[lid]  = m
        inst_branches[lid] = brs
        inst_nodes[lid]    = ncoords
    return inst_metrics, inst_branches, inst_nodes


# ════════════════════════════════════════════════════════════════════════════
#  DISTANCE-TOLERANT COMPARISON
# ════════════════════════════════════════════════════════════════════════════

def distance_tolerant_comparison(skel_raw: np.ndarray, skel_inst_labeled: np.ndarray,
                                  spacing: np.ndarray, tolerance_um: float,
                                  tol_in_voxels: bool = False):
    """
    For every raw skeleton voxel compute its nearest distance to the instance
    skeleton and vice versa.  Returns matched/lost/new boolean arrays.
    """
    from scipy.ndimage import distance_transform_edt

    skel_raw_bin  = skel_raw > 0
    skel_inst_bin = skel_inst_labeled > 0

    if tol_in_voxels:
        # Use isotropic voxel distance
        dt_inst = distance_transform_edt(~skel_inst_bin)
        dt_raw  = distance_transform_edt(~skel_raw_bin)
        tol_vox = tolerance_um   # interpreted as voxels
        raw_dist_to_inst = dt_inst
        inst_dist_to_raw = dt_raw
        # Convert to µm for reporting
        mean_spacing = float(np.mean(spacing))
        tol_phys = tol_vox * mean_spacing
    else:
        dt_inst = distance_transform_edt(~skel_inst_bin, sampling=spacing)
        dt_raw  = distance_transform_edt(~skel_raw_bin,  sampling=spacing)
        tol_phys = tolerance_um
        raw_dist_to_inst = dt_inst
        inst_dist_to_raw = dt_raw

    raw_matched  = skel_raw_bin  & (raw_dist_to_inst <= tol_phys)
    raw_lost     = skel_raw_bin  & (raw_dist_to_inst >  tol_phys)
    inst_matched = skel_inst_bin & (inst_dist_to_raw <= tol_phys)
    inst_new     = skel_inst_bin & (inst_dist_to_raw >  tol_phys)

    raw_total     = int(skel_raw_bin.sum())
    inst_total    = int(skel_inst_bin.sum())
    n_matched_raw = int(raw_matched.sum())
    n_lost        = int(raw_lost.sum())
    n_new         = int(inst_new.sum())

    retention      = n_matched_raw / max(raw_total, 1)
    lost_fraction  = n_lost        / max(raw_total, 1)
    new_fraction   = n_new         / max(inst_total, 1)

    return {
        "raw_matched":   raw_matched,
        "raw_lost":      raw_lost,
        "inst_matched":  inst_matched,
        "inst_new":      inst_new,
        "retention":     retention,
        "lost_fraction": lost_fraction,
        "new_fraction":  new_fraction,
        "n_raw_voxels":  raw_total,
        "n_inst_voxels": inst_total,
        "tolerance_um":  tol_phys,
    }


def compute_branch_matched_fraction(branches: list, skel_inst_bin: np.ndarray,
                                     dist_map: np.ndarray, tol_phys: float) -> list:
    """Annotate each raw branch with its fraction matched to the instance skeleton."""
    for b in branches:
        path = b["path_voxels"]
        matched = sum(1 for (z, y, x) in path
                      if 0 <= z < dist_map.shape[0]
                      and 0 <= y < dist_map.shape[1]
                      and 0 <= x < dist_map.shape[2]
                      and dist_map[z, y, x] <= tol_phys)
        b["matched_fraction"] = matched / max(len(path), 1)
    return branches


# ════════════════════════════════════════════════════════════════════════════
#  INSTANCE CONSISTENCY ANALYSIS
# ════════════════════════════════════════════════════════════════════════════

def analyze_instance_consistency(raw_branches: list, instance_map: np.ndarray,
                                  skel_raw: np.ndarray):
    """
    For each raw branch, sample the instance label at every skeleton voxel.
    Computes dominant label, label consistency, number of transitions, and
    background fraction.
    """
    for b in raw_branches:
        path = b["path_voxels"]
        labels_along = []
        for (z, y, x) in path:
            if (0 <= z < instance_map.shape[0]
                    and 0 <= y < instance_map.shape[1]
                    and 0 <= x < instance_map.shape[2]):
                labels_along.append(int(instance_map[z, y, x]))
            else:
                labels_along.append(0)

        labels_arr = np.array(labels_along)
        fg_labels  = labels_arr[labels_arr > 0]

        if len(fg_labels) > 0:
            unique_labels, counts = np.unique(fg_labels, return_counts=True)
            dominant_idx   = int(np.argmax(counts))
            dominant_label = int(unique_labels[dominant_idx])
            dominant_frac  = float(counts[dominant_idx]) / len(labels_arr)
        else:
            dominant_label = 0
            dominant_frac  = 0.0

        bg_frac = float(np.sum(labels_arr == 0)) / max(len(labels_arr), 1)

        # Count label transitions (ignoring background→fg and fg→background)
        transitions = 0
        prev_fg = None
        for lv in labels_arr:
            if lv > 0:
                if prev_fg is not None and lv != prev_fg:
                    transitions += 1
                prev_fg = lv

        n_distinct = len(np.unique(fg_labels)) if len(fg_labels) > 0 else 0
        consistency = dominant_frac  # fraction of branch covered by dominant label

        b["dominant_label"]     = dominant_label
        b["dominant_fraction"]  = dominant_frac
        b["label_transitions"]  = transitions
        b["bg_fraction"]        = bg_frac
        b["n_distinct_labels"]  = n_distinct
        b["label_consistency"]  = consistency

    return raw_branches


# ════════════════════════════════════════════════════════════════════════════
#  ARCHITECTURE PRESERVATION METRICS
# ════════════════════════════════════════════════════════════════════════════

def compute_architecture_metrics(raw_metrics, inst_metrics_all, comparison,
                                  raw_branches, inst_branches_all):
    """Aggregate all per-instance graph metrics and compute composite scores."""

    # Aggregate instance totals
    inst_total_len = sum(m["total_length_um"]  for m in inst_metrics_all.values())
    inst_n_ep      = sum(m["n_endpoints"]      for m in inst_metrics_all.values())
    inst_n_jct     = sum(m["n_junctions"]      for m in inst_metrics_all.values())
    inst_n_br      = sum(m["n_branches"]       for m in inst_metrics_all.values())
    inst_n_comp    = sum(m["n_components"]     for m in inst_metrics_all.values())

    raw_len   = raw_metrics["total_length_um"]
    raw_n_ep  = raw_metrics["n_endpoints"]
    raw_n_jct = raw_metrics["n_junctions"]
    raw_n_br  = raw_metrics["n_branches"]
    raw_n_comp= raw_metrics["n_components"]

    len_change_pct = ((inst_total_len - raw_len) / max(raw_len, 1e-9)) * 100.0

    endpoint_change = inst_n_ep  - raw_n_ep
    junction_change = inst_n_jct - raw_n_jct
    branch_change   = inst_n_br  - raw_n_br
    comp_change     = inst_n_comp - raw_n_comp

    retention     = comparison["retention"]
    lost_fraction = comparison["lost_fraction"]
    new_fraction  = comparison["new_fraction"]

    # Fragmentation score: fraction of raw branches with >1 distinct instance label
    n_split = sum(1 for b in raw_branches if b.get("n_distinct_labels", 0) > 1)
    fragmentation_score = n_split / max(len(raw_branches), 1)

    # Label consistency score: mean per-branch label consistency
    label_consistencies = [b.get("label_consistency", 0.0) for b in raw_branches]
    label_consistency_score = float(np.mean(label_consistencies)) if label_consistencies else 0.0

    # Length preservation score
    max_raw_inst = max(raw_len, inst_total_len, 1e-9)
    length_preservation = 1.0 - abs(inst_total_len - raw_len) / max_raw_inst

    # Endpoint stability
    max_ep = max(raw_n_ep, inst_n_ep, 1)
    endpoint_stability = 1.0 - abs(endpoint_change) / max_ep

    # Junction stability
    max_jct = max(raw_n_jct, inst_n_jct, 1)
    junction_stability = 1.0 - abs(junction_change) / max_jct

    # Overall architecture preservation score (weighted average)
    overall = (
        0.35 * retention +
        0.20 * length_preservation +
        0.15 * label_consistency_score +
        0.15 * max(0.0, endpoint_stability) +
        0.15 * max(0.0, junction_stability)
    )
    overall = float(np.clip(overall, 0.0, 1.0))

    return {
        "raw_skel_len_um":            round(raw_len, 3),
        "inst_skel_len_um":           round(inst_total_len, 3),
        "length_change_pct":          round(len_change_pct, 3),
        "centerline_retention":       round(retention, 4),
        "lost_cl_fraction":           round(lost_fraction, 4),
        "new_cl_fraction":            round(new_fraction, 4),
        "raw_endpoint_count":         raw_n_ep,
        "inst_endpoint_count":        inst_n_ep,
        "endpoint_change":            endpoint_change,
        "raw_junction_count":         raw_n_jct,
        "inst_junction_count":        inst_n_jct,
        "junction_change":            junction_change,
        "raw_branch_count":           raw_n_br,
        "inst_branch_count":          inst_n_br,
        "branch_count_change":        branch_change,
        "raw_component_count":        raw_n_comp,
        "inst_component_count":       inst_n_comp,
        "component_change":           comp_change,
        "raw_graph_connectivity":     round(raw_metrics["graph_connectivity"], 4),
        "inst_graph_connectivity":    round(
            sum(m["graph_connectivity"] for m in inst_metrics_all.values())
            / max(len(inst_metrics_all), 1), 4),
        "instance_fragmentation_score":   round(fragmentation_score, 4),
        "label_consistency_score":        round(label_consistency_score, 4),
        "length_preservation_score":      round(length_preservation, 4),
        "endpoint_stability_score":       round(max(0.0, endpoint_stability), 4),
        "junction_stability_score":       round(max(0.0, junction_stability), 4),
        "architecture_preservation_score": round(overall, 4),
    }


# ════════════════════════════════════════════════════════════════════════════
#  VISUALIZATION
# ════════════════════════════════════════════════════════════════════════════

def _mid_slice(vol: np.ndarray) -> int:
    return vol.shape[0] // 2


def glasbey_color(label_id: int) -> tuple:
    """Return a distinct (R,G,B) float colour for a label ID."""
    if label_id == 0:
        return (0.0, 0.0, 0.0)
    import colorsys
    hue = (label_id * 0.618033988749895) % 1.0
    s   = 0.60 + 0.30 * ((label_id * 7) % 9) / 9.0
    v   = 0.72 + 0.28 * ((label_id * 13) % 7) / 7.0
    return colorsys.hsv_to_rgb(hue, s, v)


def save_skeleton_graph_overlay(title: str, background: np.ndarray, skel: np.ndarray,
                                 endpoints: np.ndarray, junctions: np.ndarray,
                                 branches_list: list, output_path: str,
                                 instance_labeled: bool = False,
                                 label_map: np.ndarray = None):
    """
    Save a 2D max-projection overlay of the skeleton graph on the background volume.
    """
    import matplotlib
    matplotlib.use("Agg")
    import matplotlib.pyplot as plt
    import matplotlib.patches as mpatches

    Z = background.shape[0]
    bg_proj   = background.max(axis=0).astype(float)
    ep_proj   = endpoints.max(axis=0)
    jct_proj  = junctions.max(axis=0)
    skel_bin  = (skel > 0)
    sk_proj   = skel_bin.max(axis=0)

    fig, ax = plt.subplots(figsize=(10, 8), dpi=150)
    ax.set_facecolor("black")
    ax.imshow(bg_proj, cmap="gray", alpha=0.4, interpolation="nearest")

    H, W = bg_proj.shape
    # Draw branch lines
    if instance_labeled and label_map is not None:
        lbl_proj = label_map.max(axis=0)
        for b in branches_list:
            path = b["path_voxels"]
            ys = [p[1] for p in path]
            xs = [p[2] for p in path]
            lid = b.get("dominant_label", 0)
            col = glasbey_color(int(lid))
            ax.plot(xs, ys, color=col, linewidth=0.7, alpha=0.9)
    else:
        for b in branches_list:
            path = b["path_voxels"]
            ys = [p[1] for p in path]
            xs = [p[2] for p in path]
            ax.plot(xs, ys, color=(0.4, 0.8, 1.0), linewidth=0.7, alpha=0.85)

    # Draw junction markers
    jy, jx = np.nonzero(jct_proj)
    if len(jy) > 0:
        ax.scatter(jx, jy, s=6, c="#FF6600", marker="s", zorder=5, label="Junction")

    # Draw endpoint markers
    ey, ex = np.nonzero(ep_proj)
    if len(ey) > 0:
        ax.scatter(ex, ey, s=6, c="#00FF88", marker="^", zorder=5, label="Endpoint")

    ax.set_title(title, color="white", fontsize=11)
    ax.tick_params(colors="white")
    for spine in ax.spines.values():
        spine.set_edgecolor("white")

    ep_patch  = mpatches.Patch(color="#00FF88", label="Endpoints")
    jct_patch = mpatches.Patch(color="#FF6600", label="Junctions")
    ax.legend(handles=[ep_patch, jct_patch], loc="upper right",
              facecolor="#222222", labelcolor="white", fontsize=8)

    plt.tight_layout()
    plt.savefig(output_path, dpi=150, bbox_inches="tight", facecolor="black")
    plt.close(fig)


def save_comparison_map(skel_raw: np.ndarray, skel_inst_bin: np.ndarray,
                         comparison: dict, output_dir: str):
    import matplotlib
    matplotlib.use("Agg")
    import matplotlib.pyplot as plt

    lost_proj  = comparison["raw_lost"].max(axis=0)
    new_proj   = comparison["inst_new"].max(axis=0)
    match_proj = comparison["raw_matched"].max(axis=0)

    fig, axes = plt.subplots(1, 3, figsize=(18, 6), dpi=120)
    fig.patch.set_facecolor("black")
    titles   = ["Preserved (matched)", "Lost raw centerline", "New instance centerline"]
    imgs     = [match_proj, lost_proj, new_proj]
    colormaps = ["Greens", "Reds", "Blues"]
    for ax, img, t, cm in zip(axes, imgs, titles, colormaps):
        ax.set_facecolor("black")
        ax.imshow(img, cmap=cm, interpolation="nearest")
        ax.set_title(t, color="white", fontsize=11)
        ax.axis("off")

    plt.tight_layout()
    plt.savefig(os.path.join(output_dir, "skel_comparison.png"),
                dpi=150, bbox_inches="tight", facecolor="black")
    plt.close(fig)

    # Individual maps
    for proj, name in [(lost_proj, "lost_centerline"),
                       (new_proj, "new_centerline")]:
        fig2, ax2 = plt.subplots(figsize=(8, 6), dpi=120)
        ax2.set_facecolor("black")
        ax2.imshow(proj, cmap="hot", interpolation="nearest")
        ax2.set_title(name.replace("_", " ").title() + " (max-Z projection)",
                      color="white")
        ax2.axis("off")
        plt.tight_layout()
        plt.savefig(os.path.join(output_dir, f"{name}.png"),
                    dpi=150, bbox_inches="tight", facecolor="black")
        plt.close(fig2)


def save_raw_skel_by_label(raw_branches: list, skel_raw: np.ndarray,
                            instance_map: np.ndarray, output_dir: str):
    import matplotlib
    matplotlib.use("Agg")
    import matplotlib.pyplot as plt

    H, W = skel_raw.shape[1], skel_raw.shape[2]
    rgb_label = np.zeros((H, W, 3))

    for b in raw_branches:
        col = glasbey_color(b.get("dominant_label", 0))
        for (z, y, x) in b["path_voxels"]:
            if 0 <= y < H and 0 <= x < W:
                rgb_label[y, x] = col

    # Consistency colormap
    H2, W2 = skel_raw.shape[1], skel_raw.shape[2]
    consist_map = np.zeros((H2, W2))
    for b in raw_branches:
        score = b.get("label_consistency", 0.0)
        for (z, y, x) in b["path_voxels"]:
            if 0 <= y < H2 and 0 <= x < W2:
                consist_map[y, x] = score

    fig, axes = plt.subplots(1, 2, figsize=(16, 6), dpi=120)
    fig.patch.set_facecolor("black")
    axes[0].imshow(rgb_label, interpolation="nearest")
    axes[0].set_title("Raw skeleton — colored by dominant instance label",
                      color="white")
    axes[0].set_facecolor("black"); axes[0].axis("off")

    im = axes[1].imshow(consist_map, cmap="RdYlGn", vmin=0, vmax=1,
                         interpolation="nearest")
    axes[1].set_title("Raw skeleton — colored by label-consistency score",
                      color="white")
    axes[1].set_facecolor("black"); axes[1].axis("off")
    plt.colorbar(im, ax=axes[1], shrink=0.8, label="Consistency (0–1)")

    plt.tight_layout()
    plt.savefig(os.path.join(output_dir, "raw_skel_by_label.png"),
                dpi=150, bbox_inches="tight", facecolor="black")
    plt.close(fig)

    # Save consistency map separately
    fig3, ax3 = plt.subplots(figsize=(8, 6), dpi=120)
    ax3.set_facecolor("black")
    im3 = ax3.imshow(consist_map, cmap="RdYlGn", vmin=0, vmax=1,
                     interpolation="nearest")
    ax3.set_title("Raw skeleton — label-consistency score", color="white")
    ax3.axis("off")
    plt.colorbar(im3, ax=ax3, shrink=0.8, label="Consistency")
    plt.tight_layout()
    plt.savefig(os.path.join(output_dir, "raw_skel_consistency.png"),
                dpi=150, bbox_inches="tight", facecolor="black")
    plt.close(fig3)


# ════════════════════════════════════════════════════════════════════════════
#  RESULT TABLES
# ════════════════════════════════════════════════════════════════════════════

def export_tables(arch_metrics: dict, raw_branches: list, inst_branches_all: dict,
                  raw_node_coords: list, inst_nodes_all: dict,
                  raw_endpoints: np.ndarray, raw_junctions: np.ndarray,
                  output_dir: str, min_branch_length: float = 0.0):
    import pandas as pd

    # ── A. Summary table ──────────────────────────────────────────────────
    df_sum = pd.DataFrame([arch_metrics])
    df_sum.to_csv(os.path.join(output_dir, "summary_table.csv"), index=False)

    # ── B. Raw branch table ───────────────────────────────────────────────
    rows_raw = []
    for b in raw_branches:
        if b["arc_length"] < min_branch_length:
            continue
        sn, en = b["start_node"], b["end_node"]
        rows_raw.append({
            "branch_id":        b["branch_id"],
            "start_node_id":    sn,
            "end_node_id":      en,
            "branch_length_um": round(b["arc_length"], 4),
            "chord_length_um":  round(b["chord_length"], 4),
            "tortuosity":       round(b["tortuosity"], 4),
            "start_type":       "endpoint" if sn > 0 and raw_endpoints.flat[sn-1] else "junction",
            "end_type":         "endpoint" if en > 0 and raw_endpoints.flat[en-1] else "junction",
            "matched_fraction": round(b.get("matched_fraction", 0.0), 4),
            "dominant_label":   b.get("dominant_label", 0),
            "label_consistency":round(b.get("label_consistency", 0.0), 4),
        })
    pd.DataFrame(rows_raw).to_csv(
        os.path.join(output_dir, "raw_branch_table.csv"), index=False)

    # ── C. Instance branch table ──────────────────────────────────────────
    rows_inst = []
    for lid, branches in inst_branches_all.items():
        for b in branches:
            if b["arc_length"] < min_branch_length:
                continue
            rows_inst.append({
                "instance_id":          lid,
                "branch_id":            b["branch_id"],
                "start_node_id":        b["start_node"],
                "end_node_id":          b["end_node"],
                "branch_length_um":     round(b["arc_length"], 4),
                "chord_length_um":      round(b["chord_length"], 4),
                "tortuosity":           round(b["tortuosity"], 4),
                "start_type":           "unknown",
                "end_type":             "unknown",
                "matched_fraction_to_raw": round(b.get("matched_fraction", 0.0), 4),
            })
    pd.DataFrame(rows_inst).to_csv(
        os.path.join(output_dir, "inst_branch_table.csv"), index=False)

    # ── D. Node table ─────────────────────────────────────────────────────
    rows_node = []
    nid = 1
    for (z, y, x) in raw_node_coords:
        is_ep  = bool(raw_endpoints[z, y, x])
        is_jct = bool(raw_junctions[z, y, x])
        rows_node.append({
            "node_id":     nid,
            "graph_type":  "raw",
            "instance_id": 0,
            "node_type":   "endpoint" if is_ep else ("junction" if is_jct else "unknown"),
            "z_vox": z, "y_vox": y, "x_vox": x,
            "degree": None,
            "matched": None,
        })
        nid += 1
    for lid, ncoords in inst_nodes_all.items():
        for (z, y, x) in ncoords:
            rows_node.append({
                "node_id":     nid,
                "graph_type":  "instance",
                "instance_id": lid,
                "node_type":   "unknown",
                "z_vox": z, "y_vox": y, "x_vox": x,
                "degree": None,
                "matched": None,
            })
            nid += 1
    pd.DataFrame(rows_node).to_csv(
        os.path.join(output_dir, "node_table.csv"), index=False)

    log(f"[FCL] Tables saved to {output_dir}")


def save_text_summary(arch_metrics: dict, output_dir: str):
    lines = [
        "  Architecture Preservation Summary",
        "  " + "=" * 60,
        "",
    ]
    for k, v in arch_metrics.items():
        lines.append(f"  {k:<48} {v}")
    lines += [
        "",
        "  Score interpretation:",
        "  1.00 = perfect preservation   0.00 = completely different",
    ]
    with open(os.path.join(output_dir, "architecture_summary.txt"), "w") as f:
        f.write("\n".join(lines))


def save_params(output_dir: str):
    params = {
        "RAW_MASK_PATH":      RAW_MASK_PATH,
        "INSTANCE_MAP_PATH":  INSTANCE_MAP_PATH,
        "VOXEL_X_um":         VOXEL_X,
        "VOXEL_Y_um":         VOXEL_Y,
        "VOXEL_Z_um":         VOXEL_Z,
        "TOLERANCE_UM":       TOLERANCE_UM,
        "TOLERANCE_IN_VOXELS":TOLERANCE_IN_VOXELS,
        "MIN_BRANCH_LENGTH":  MIN_BRANCH_LENGTH,
    }
    with open(os.path.join(output_dir, "run_params.json"), "w") as f:
        json.dump(params, f, indent=2)


def save_skeleton_tiffs(skel_raw: np.ndarray, skel_inst_labeled: np.ndarray,
                         output_dir: str):
    import tifffile
    tifffile.imwrite(os.path.join(output_dir, "Skel_Raw.tif"),
                     skel_raw.astype(np.uint8), compression=None)
    tifffile.imwrite(os.path.join(output_dir, "Skel_Instance.tif"),
                     skel_inst_labeled.astype(np.uint32), compression=None)
    log("[FCL] Saved Skel_Raw.tif and Skel_Instance.tif")


# ════════════════════════════════════════════════════════════════════════════
#  MAIN
# ════════════════════════════════════════════════════════════════════════════

def main():
    t_start = time.time()
    log("[FCL] ═══════════════════════════════════════════════════")
    log("[FCL]   Fiber Centerline Comparator  —  Clemson Univ.")
    log("[FCL] ═══════════════════════════════════════════════════")

    check_deps()

    os.makedirs(OUTPUT_DIR, exist_ok=True)
    save_params(OUTPUT_DIR)

    # Voxel spacing (ZYX order for scipy/skimage convention)
    spacing = np.array([VOXEL_Z, VOXEL_Y, VOXEL_X], dtype=float)

    # ── 1. Load & validate ────────────────────────────────────────────────
    log("[FCL] Loading inputs...")
    raw_mask     = load_tiff_stack(RAW_MASK_PATH)
    instance_map = load_tiff_stack(INSTANCE_MAP_PATH)
    validate_inputs(raw_mask, instance_map)

    # ── 2. Raw skeleton ───────────────────────────────────────────────────
    log("[FCL] Step 2: Raw skeleton extraction")
    skel_raw = extract_raw_skeleton(raw_mask)

    log("[FCL] Building raw skeleton graph...")
    raw_metrics, raw_branches, raw_node_coords, raw_node_id_map, \
        raw_endpoints, raw_junctions = build_graph_metrics(skel_raw, spacing)
    log(f"[FCL]   Raw — branches={raw_metrics['n_branches']}  "
        f"endpoints={raw_metrics['n_endpoints']}  junctions={raw_metrics['n_junctions']}  "
        f"length={raw_metrics['total_length_um']:.1f}µm  components={raw_metrics['n_components']}")

    # ── 3. Instance skeletons ─────────────────────────────────────────────
    log("[FCL] Step 3: Instance skeleton extraction")
    skel_inst_labeled, per_instance_skels = extract_instance_skeletons(instance_map)

    log("[FCL] Building instance skeleton graphs...")
    inst_metrics_all, inst_branches_all, inst_nodes_all = \
        build_instance_graphs(per_instance_skels, spacing)
    log(f"[FCL]   Instance — processed {len(inst_metrics_all)} instances with skeletons")

    # ── 4. Save skeleton TIFFs ────────────────────────────────────────────
    log("[FCL] Saving skeleton TIFF images...")
    save_skeleton_tiffs(skel_raw, skel_inst_labeled, OUTPUT_DIR)

    # ── 5. Distance-tolerant comparison ──────────────────────────────────
    log(f"[FCL] Step 5: Distance-tolerant comparison  (tolerance={TOLERANCE_UM}{'vox' if TOLERANCE_IN_VOXELS else 'µm'})")
    skel_inst_bin = (skel_inst_labeled > 0)
    comparison = distance_tolerant_comparison(
        skel_raw, skel_inst_labeled, spacing, TOLERANCE_UM, TOLERANCE_IN_VOXELS)
    log(f"[FCL]   Retention={comparison['retention']:.3f}  "
        f"Lost={comparison['lost_fraction']:.3f}  New={comparison['new_fraction']:.3f}")

    # Annotate raw branches with matched fractions
    from scipy.ndimage import distance_transform_edt
    dt_inst = distance_transform_edt(~skel_inst_bin, sampling=spacing)
    raw_branches = compute_branch_matched_fraction(raw_branches, skel_inst_bin,
                                                    dt_inst, comparison["tolerance_um"])
    # Annotate instance branches with matched fractions (against raw)
    dt_raw = distance_transform_edt(~(skel_raw > 0), sampling=spacing)
    for lid, br_list in inst_branches_all.items():
        inst_branches_all[lid] = compute_branch_matched_fraction(
            br_list, skel_raw > 0, dt_raw, comparison["tolerance_um"])

    # ── 6. Instance consistency ───────────────────────────────────────────
    log("[FCL] Step 6: Instance consistency analysis")
    raw_branches = analyze_instance_consistency(raw_branches, instance_map, skel_raw)

    # ── 7. Architecture metrics ───────────────────────────────────────────
    log("[FCL] Step 7: Computing architecture preservation metrics")
    arch_metrics = compute_architecture_metrics(
        raw_metrics, inst_metrics_all, comparison,
        raw_branches, inst_branches_all)
    log(f"[FCL]   Architecture preservation score: "
        f"{arch_metrics['architecture_preservation_score']:.4f}")

    save_text_summary(arch_metrics, OUTPUT_DIR)

    # ── 8. Visual overlays ────────────────────────────────────────────────
    if DO_VISUAL_OVERLAYS:
        log("[FCL] Step 8: Generating visual skeleton graph overlays")
        save_skeleton_graph_overlay(
            "Raw Skeleton Graph (pre-cleaning)",
            raw_mask, skel_raw, raw_endpoints, raw_junctions,
            raw_branches, os.path.join(OUTPUT_DIR, "skel_raw_overlay.png"))

        # Build aggregate instance endpoints/junctions for overlay
        inst_skel_bin = (skel_inst_labeled > 0).astype(np.uint8)
        inst_ep, inst_jct, _, _ = classify_skeleton_voxels(inst_skel_bin)
        # Collect all instance branches as flat list
        all_inst_branches = []
        for br_list in inst_branches_all.values():
            all_inst_branches.extend(br_list)
        save_skeleton_graph_overlay(
            "Instance Skeleton Graph (post-cleaning)",
            instance_map.astype(float), inst_skel_bin, inst_ep, inst_jct,
            all_inst_branches, os.path.join(OUTPUT_DIR, "skel_inst_overlay.png"),
            instance_labeled=True, label_map=skel_inst_labeled)

    # ── 9. Comparison maps ────────────────────────────────────────────────
    if DO_COMPARISON_MAPS:
        log("[FCL] Step 9: Generating comparison maps")
        save_comparison_map(skel_raw, skel_inst_bin, comparison, OUTPUT_DIR)
        save_raw_skel_by_label(raw_branches, skel_raw, instance_map, OUTPUT_DIR)

    # ── 10. Tables & CSV ──────────────────────────────────────────────────
    if DO_GRAPH_TABLES or DO_CSV_EXPORT:
        log("[FCL] Step 10: Exporting result tables")
        export_tables(arch_metrics, raw_branches, inst_branches_all,
                      raw_node_coords, inst_nodes_all,
                      raw_endpoints, raw_junctions,
                      OUTPUT_DIR, MIN_BRANCH_LENGTH)

    # ── Final summary ─────────────────────────────────────────────────────
    elapsed = time.time() - t_start
    log(f"[FCL] ─────────────────────────────────────────────────")
    log(f"[FCL]   Raw skeleton length  : {arch_metrics['raw_skel_len_um']:.2f} µm")
    log(f"[FCL]   Instance skel length : {arch_metrics['inst_skel_len_um']:.2f} µm")
    log(f"[FCL]   Length change        : {arch_metrics['length_change_pct']:.2f}%")
    log(f"[FCL]   Centerline retention : {arch_metrics['centerline_retention']:.4f}")
    log(f"[FCL]   Lost fraction        : {arch_metrics['lost_cl_fraction']:.4f}")
    log(f"[FCL]   New fraction         : {arch_metrics['new_cl_fraction']:.4f}")
    log(f"[FCL]   Fragmentation score  : {arch_metrics['instance_fragmentation_score']:.4f}")
    log(f"[FCL]   Label consistency    : {arch_metrics['label_consistency_score']:.4f}")
    log(f"[FCL]   ARCH. PRESERVATION   : {arch_metrics['architecture_preservation_score']:.4f}")
    log(f"[FCL]   Elapsed              : {elapsed:.1f}s")
    log(f"[FCL]   Output folder        : {OUTPUT_DIR}")
    log(f"[FCL] ═══════════════════════════════════════════════════")
    log("[FCL] Pipeline complete.")


if __name__ == "__main__":
    main()
