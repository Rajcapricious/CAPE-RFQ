#!/usr/bin/env python3
"""
CAPE-RFQ + Misalignment — Three-Algorithm Comparative Analysis
Loads results from:
  1. Known-Reference CAPE-RFQ   (per_fiber_CAPE.csv  -> theta_CAPE_deg)
  2. Self-Referenced CAPE-RFQ   (per_fiber_CAPE.csv  -> theta_CAPE_deg)
  3. PCA / Centerline Misalignment (pca_orientation_metrics.csv /
                                    centerline_orientation_metrics.csv
                                    -> misalignment_deg)

Generates side-by-side comparison plots, manuscript-grade validation plots,
and merged summary CSV files.
"""

import numpy as np
import pandas as pd
import os, sys, json, warnings
warnings.filterwarnings('ignore')

import matplotlib
matplotlib.use('Agg')
import matplotlib.pyplot as plt

plt.rcParams.update({
    'font.family': 'Times New Roman',
    'font.size': 11,
    'axes.labelsize': 12,
    'axes.titlesize': 13,
    'legend.fontsize': 9,
    'xtick.labelsize': 10,
    'ytick.labelsize': 10,
    'pdf.fonttype': 42,
    'ps.fonttype': 42,
    'svg.fonttype': 'none',
})

if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8', errors='replace')

# ============================================================
# PARAMETERS  -- patched by plugin at runtime
# ============================================================
KNOWN_REF_DIR    = r""   # CAPE Known-Ref output folder
SELF_REF_DIR     = r""   # CAPE Self-Ref output folder
MISALIGN_DIR     = r""   # PCA/Centerline Misalignment output folder (optional, "" to skip)
OUTPUT_DIR       = r""
THRESHOLDS_DEG   = [5, 10, 15, 20]
HIST_BINS        = 60
PLOT_DPI         = 200
MISALIGN_PREFERENCE = "centerline"  # "centerline" | "pca" | "auto"
PREFER_KNOWN_MISALIGNMENT = True
THRESHOLD_MARGIN_DEG = 0.25
SAVE_VECTOR_FIGURES = True
# ============================================================


def log(msg):
    try:
        print(msg, flush=True)
    except UnicodeEncodeError:
        print(msg.encode('ascii', errors='replace').decode('ascii'), flush=True)


def save_pubfig(fig, plots_dir, stem):
    """Save display and publication-editable copies of a figure."""
    fig.savefig(os.path.join(plots_dir, stem + '.png'), dpi=PLOT_DPI)
    if SAVE_VECTOR_FIGURES:
        fig.savefig(os.path.join(plots_dir, stem + '.pdf'))
        fig.savefig(os.path.join(plots_dir, stem + '.svg'))


def threshold_fraction(theta, threshold, margin=0.0):
    return float(np.mean(np.asarray(theta, dtype=float) > (threshold + margin)))


def method_stats(theta, thresholds):
    theta = np.asarray(theta, dtype=float)
    row = {
        'n_fibers': int(len(theta)),
        'mean_angle_deg': round(float(np.mean(theta)), 4),
        'median_angle_deg': round(float(np.median(theta)), 4),
        'p95_angle_deg': round(float(np.percentile(theta, 95)), 4),
        'max_angle_deg': round(float(np.max(theta)), 4),
    }
    for thr in sorted(thresholds):
        row[f'F_number_gt_{thr}deg_strict'] = round(threshold_fraction(theta, thr), 4)
        row[f'F_number_gt_{thr}deg_margin_{THRESHOLD_MARGIN_DEG:g}deg'] = \
            round(threshold_fraction(theta, thr, THRESHOLD_MARGIN_DEG), 4)
    return row


def load_cape_results(folder, label):
    """Load per_fiber_CAPE.csv from a CAPE run folder."""
    csv = os.path.join(folder, 'per_fiber_CAPE.csv')
    if not os.path.isfile(csv):
        log(f"[COMPARE] ERROR: {csv} not found. Run {label} first.")
        sys.exit(1)
    df  = pd.read_csv(csv)
    df  = df[df.get('status', 'accepted') == 'accepted'].copy()
    sj  = os.path.join(folder, 'summary_CAPE.json')
    summary = {}
    if os.path.isfile(sj):
        with open(sj) as f:
            summary = json.load(f)
    log(f"[COMPARE]   {label}: {len(df)} fibers  "
        f"mean theta_CAPE={df['theta_CAPE_deg'].mean():.2f} deg")
    return df, summary


def load_misalignment_results(folder):
    """
    Load PCA or Centerline misalignment results.
    Defaults to Centerline first for CAPE-RFQ validation, then PCA fallback.
    If a known-reference angle column exists, it is used for comparison.
    Returns (df, algo_name) or (None, None) if not found.
    """
    candidates = [
        ('pca_orientation_metrics.csv',        'PCA'),
        ('centerline_orientation_metrics.csv',  'Centerline'),
        (os.path.join('orientation', 'pca_orientation_metrics.csv'),        'PCA'),
        (os.path.join('orientation', 'centerline_orientation_metrics.csv'), 'Centerline'),
    ]
    pref = str(MISALIGN_PREFERENCE).lower()
    if pref == 'centerline':
        candidates = sorted(candidates, key=lambda item: 0 if item[1] == 'Centerline' else 1)
    elif pref == 'pca':
        candidates = sorted(candidates, key=lambda item: 0 if item[1] == 'PCA' else 1)

    for fname, algo in candidates:
        path = os.path.join(folder, fname)
        if os.path.isfile(path):
            df = pd.read_csv(path)
            angle_col = None
            if PREFER_KNOWN_MISALIGNMENT and 'misalignment_deg_known' in df.columns:
                angle_col = 'misalignment_deg_known'
            elif 'misalignment_deg' in df.columns:
                angle_col = 'misalignment_deg'
            if angle_col is not None:
                df = df.dropna(subset=[angle_col]).copy()
                if angle_col != 'misalignment_deg':
                    df['misalignment_deg_data_driven'] = df.get('misalignment_deg', np.nan)
                    df['misalignment_deg'] = df[angle_col]
                df['misalignment_angle_source'] = angle_col
                df.attrs['source_path'] = path
                df.attrs['angle_col'] = angle_col
                log(f"[COMPARE]   Misalignment ({algo}): {len(df)} fibers  "
                    f"mean={df['misalignment_deg'].mean():.2f} deg  source={angle_col}")
                return df, algo
    log(f"[COMPARE]   WARNING: No misalignment CSV found in {folder}. Skipping.")
    return None, None


def save_publication_outputs(datasets, plots_dir, output_dir):
    """Create compact manuscript figures and a reproducible summary table."""
    thrs = sorted(THRESHOLDS_DEG)
    labels = [d[2] for d in datasets]
    colors = [d[1] for d in datasets]
    angles = [np.asarray(d[0], dtype=float) for d in datasets]

    rows = []
    for theta, _, label, _ in datasets:
        row = {'algorithm': label}
        row.update(method_stats(theta, thrs))
        rows.append(row)
    pd.DataFrame(rows).to_csv(
        os.path.join(output_dir, 'publication_summary.csv'), index=False)
    log("[COMPARE] Saved: publication_summary.csv")

    bg = 'white'

    # Publication 1: CDF overlay for angle-distribution recovery.
    fig, ax = plt.subplots(figsize=(6.8, 4.2), dpi=PLOT_DPI)
    fig.patch.set_facecolor(bg); ax.set_facecolor(bg)
    for theta, color, label in zip(angles, colors, labels):
        sa = np.sort(theta)
        cdf = np.arange(1, len(sa) + 1) / len(sa)
        ax.plot(sa, cdf, color=color, linewidth=2.0, label=label)
    for thr in thrs:
        ax.axvline(thr, color='0.72', linestyle=':', linewidth=0.9)
    ax.set_xlabel('Misalignment angle (deg)')
    ax.set_ylabel('Cumulative fraction of fibers')
    ax.set_ylim(0, 1.02)
    ax.set_xlim(left=0)
    ax.grid(True, alpha=0.18, linestyle=':')
    ax.legend(frameon=False, loc='lower right')
    ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    save_pubfig(fig, plots_dir, 'publication_cdf_overlay')
    plt.close(fig); log("[COMPARE] Saved: plots/publication_cdf_overlay.[png/pdf/svg]")

    # Publication 2: strict rogue fraction and margin-aware threshold audit.
    x = np.arange(len(thrs))
    w = 0.8 / max(len(angles), 1)
    fig, axes = plt.subplots(1, 2, figsize=(7.4, 3.8), dpi=PLOT_DPI, sharey=True)
    fig.patch.set_facecolor(bg)
    for ax, margin, subtitle in [
            (axes[0], 0.0, 'Strict: angle > threshold'),
            (axes[1], THRESHOLD_MARGIN_DEG,
             f'Margin audit: angle > threshold + {THRESHOLD_MARGIN_DEG:g} deg')]:
        ax.set_facecolor(bg)
        for i, (theta, color, label) in enumerate(zip(angles, colors, labels)):
            fracs = [threshold_fraction(theta, thr, margin) * 100.0 for thr in thrs]
            off = (i - (len(angles) - 1) / 2.0) * w
            bars = ax.bar(x + off, fracs, width=w, color=color, alpha=0.86,
                          edgecolor='white', linewidth=0.4, label=label)
            for bar, frac in zip(bars, fracs):
                if frac >= 1.0:
                    ax.text(bar.get_x() + bar.get_width()/2, frac + 0.8,
                            f'{frac:.1f}', ha='center', va='bottom',
                            fontsize=7)
        ax.set_xticks(x)
        ax.set_xticklabels([f'>{thr:g}' for thr in thrs])
        ax.set_xlabel('Threshold (deg)')
        ax.set_title(subtitle, fontsize=10)
        ax.spines[['top', 'right']].set_visible(False)
        ax.grid(True, axis='y', alpha=0.16, linestyle=':')
    axes[0].set_ylabel('Rogue fibers (%)')
    axes[1].legend(frameon=False, loc='upper right')
    ymax = max([threshold_fraction(theta, thr) * 100.0 for theta in angles for thr in thrs] + [5.0])
    axes[0].set_ylim(0, ymax * 1.22 + 3.0)
    plt.tight_layout()
    save_pubfig(fig, plots_dir, 'publication_rogue_fraction_audit')
    plt.close(fig); log("[COMPARE] Saved: plots/publication_rogue_fraction_audit.[png/pdf/svg]")

    # Publication 3: distribution compactness and outlier spread.
    fig, ax = plt.subplots(figsize=(6.8, 4.2), dpi=PLOT_DPI)
    fig.patch.set_facecolor(bg); ax.set_facecolor(bg)
    b = ax.boxplot(angles, tick_labels=labels, patch_artist=True, showfliers=True,
                   whis=(5, 95), medianprops={'color': 'white', 'linewidth': 1.8})
    for patch, color in zip(b['boxes'], colors):
        patch.set_facecolor(color)
        patch.set_alpha(0.82)
        patch.set_edgecolor('0.25')
    for thr in thrs:
        ax.axhline(thr, color='0.75', linestyle=':', linewidth=0.8)
    ax.set_ylabel('Misalignment angle (deg)')
    ax.set_xticklabels(labels, rotation=12, ha='right')
    ax.grid(True, axis='y', alpha=0.16, linestyle=':')
    ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    save_pubfig(fig, plots_dir, 'publication_angle_boxplot')
    plt.close(fig); log("[COMPARE] Saved: plots/publication_angle_boxplot.[png/pdf/svg]")


def save_bland_altman(merged, col_a, col_b, label_a, label_b, plots_dir, stem):
    if merged is None or len(merged) == 0:
        return
    a = merged[col_a].values.astype(float)
    b = merged[col_b].values.astype(float)
    mean_ab = (a + b) / 2.0
    diff = a - b
    bias = float(np.mean(diff))
    sd = float(np.std(diff, ddof=1)) if len(diff) > 1 else 0.0
    loa_hi = bias + 1.96 * sd
    loa_lo = bias - 1.96 * sd

    fig, ax = plt.subplots(figsize=(6.2, 4.0), dpi=PLOT_DPI)
    fig.patch.set_facecolor('white'); ax.set_facecolor('white')
    ax.scatter(mean_ab, diff, s=16, color='#1565C0', alpha=0.62, edgecolors='none')
    ax.axhline(bias, color='#F56600', linewidth=1.8, label=f'Bias = {bias:.2f} deg')
    ax.axhline(loa_hi, color='0.35', linestyle='--', linewidth=1.0)
    ax.axhline(loa_lo, color='0.35', linestyle='--', linewidth=1.0,
               label=f'95% limits: {loa_lo:.2f}, {loa_hi:.2f} deg')
    ax.set_xlabel(f'Mean angle: {label_a} and {label_b} (deg)')
    ax.set_ylabel(f'{label_a} - {label_b} (deg)')
    ax.legend(frameon=False, loc='best')
    ax.grid(True, alpha=0.18, linestyle=':')
    ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    save_pubfig(fig, plots_dir, stem)
    plt.close(fig); log(f"[COMPARE] Saved: plots/{stem}.[png/pdf/svg]")


def main():
    log("=" * 64)
    log("   CAPE-RFQ + Misalignment — Three-Algorithm Comparison")
    log("   Clemson University  |  Raj Kumar")
    log("=" * 64)

    # Validate CAPE folders
    for path, name in [(KNOWN_REF_DIR, 'Known-Reference'),
                       (SELF_REF_DIR,  'Self-Referenced')]:
        if not path or not os.path.isdir(path):
            log(f"[COMPARE] ERROR: {name} folder not found: {path}")
            sys.exit(1)

    os.makedirs(OUTPUT_DIR, exist_ok=True)
    plots_dir = os.path.join(OUTPUT_DIR, 'plots')
    os.makedirs(plots_dir, exist_ok=True)

    # Load results
    log("\n[COMPARE] Loading results ...")
    df_kn, sum_kn = load_cape_results(KNOWN_REF_DIR, 'Known-Ref CAPE')
    df_sf, sum_sf = load_cape_results(SELF_REF_DIR,  'Self-Ref CAPE')

    theta_kn  = df_kn['theta_CAPE_deg'].values
    theta_sf  = df_sf['theta_CAPE_deg'].values

    # Optional: Misalignment (PCA/Centerline)
    df_ma = None; theta_ma = None; algo_ma = None
    if MISALIGN_DIR and os.path.isdir(MISALIGN_DIR):
        df_ma, algo_ma = load_misalignment_results(MISALIGN_DIR)
        if df_ma is not None:
            theta_ma = df_ma['misalignment_deg'].values

    # Build dataset list for plots
    datasets = [
        (theta_kn, '#F56600',  'Known-Ref CAPE-RFQ',  sum_kn),
        (theta_sf, '#522D80',  'Self-Ref CAPE-RFQ',   sum_sf),
    ]
    if theta_ma is not None:
        datasets.append((theta_ma, '#1565C0', f'Misalignment ({algo_ma})', {}))

    n_algo = len(datasets)
    BG     = '#FFFDF8'
    log(f"\n[COMPARE] Comparing {n_algo} algorithms ...")
    provenance = {
        'known_ref_dir': KNOWN_REF_DIR,
        'self_ref_dir': SELF_REF_DIR,
        'misalign_dir': MISALIGN_DIR,
        'misalignment_algorithm': algo_ma,
        'misalignment_source_csv': df_ma.attrs.get('source_path') if df_ma is not None else None,
        'misalignment_angle_column': df_ma.attrs.get('angle_col') if df_ma is not None else None,
        'misalignment_preference': MISALIGN_PREFERENCE,
        'prefer_known_misalignment': bool(PREFER_KNOWN_MISALIGNMENT),
        'thresholds_deg': sorted(THRESHOLDS_DEG),
        'threshold_margin_deg': THRESHOLD_MARGIN_DEG,
    }
    with open(os.path.join(OUTPUT_DIR, 'comparison_input_provenance.json'), 'w') as f:
        json.dump(provenance, f, indent=2)
    log("[COMPARE] Saved: comparison_input_provenance.json")
    save_publication_outputs(datasets, plots_dir, OUTPUT_DIR)

    # ── 1. Overlaid histogram ─────────────────────────────────
    fig, ax = plt.subplots(figsize=(13, 6), dpi=PLOT_DPI)
    fig.patch.set_facecolor(BG); ax.set_facecolor(BG)
    all_vals = np.concatenate([d[0] for d in datasets])
    bins = np.linspace(0, np.percentile(all_vals, 99) * 1.05, HIST_BINS)
    for theta, col, lbl, _ in datasets:
        ax.hist(theta, bins=bins, color=col, alpha=0.60, label=lbl,
                edgecolor='white', linewidth=0.4)
        ax.axvline(np.median(theta), color=col, linestyle='--', linewidth=2,
                   label=f'{lbl[:8]}.. median={np.median(theta):.1f}°')
    for thr in sorted(THRESHOLDS_DEG):
        ax.axvline(thr, color='grey', linestyle=':', linewidth=1)
        ax.text(thr + 0.2, ax.get_ylim()[1] * 0.02 if ax.get_ylim()[1] > 0 else 1,
                f'{thr}°', fontsize=8, color='grey')
    ax.set_xlabel('Misalignment Angle (degrees)', fontsize=13)
    ax.set_ylabel('Number of Fibers', fontsize=13)
    ax.set_title('Three-Algorithm Comparison: Angle Distribution',
                 fontsize=15, fontweight='bold', color='#3E1C00')
    ax.legend(fontsize=9, framealpha=0.85)
    ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    fig.savefig(os.path.join(plots_dir, 'compare_histogram.png'), dpi=PLOT_DPI)
    plt.close(fig); log("[COMPARE] Saved: plots/compare_histogram.png")

    # ── 2. CDF comparison ─────────────────────────────────────
    fig, ax = plt.subplots(figsize=(13, 6), dpi=PLOT_DPI)
    fig.patch.set_facecolor(BG); ax.set_facecolor(BG)
    for theta, col, lbl, _ in datasets:
        sa  = np.sort(theta)
        cdf = np.arange(1, len(sa) + 1) / len(sa) * 100
        ax.plot(sa, cdf, color=col, linewidth=2.5, label=lbl)
        ax.fill_between(sa, cdf, alpha=0.10, color=col)
    for thr in sorted(THRESHOLDS_DEG):
        ax.axvline(thr, color='grey', linestyle=':', linewidth=1)
        ax.text(thr + 0.2, 4, f'{thr}°', fontsize=8, color='grey')
    ax.set_xlabel('Angle (degrees)', fontsize=13)
    ax.set_ylabel('Cumulative % of Fibers', fontsize=13)
    ax.set_title('Three-Algorithm Comparison: CDF',
                 fontsize=15, fontweight='bold', color='#3E1C00')
    ax.set_ylim(0, 105); ax.legend(fontsize=10, framealpha=0.85)
    ax.grid(True, alpha=0.2, linestyle=':')
    ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    fig.savefig(os.path.join(plots_dir, 'compare_cdf.png'), dpi=PLOT_DPI)
    plt.close(fig); log("[COMPARE] Saved: plots/compare_cdf.png")

    # ── 3. Side-by-side rogue fractions ───────────────────────
    thrs  = sorted(THRESHOLDS_DEG)
    x     = np.arange(len(thrs))
    w     = 0.8 / n_algo
    fig, ax = plt.subplots(figsize=(13, 6), dpi=PLOT_DPI)
    fig.patch.set_facecolor(BG); ax.set_facecolor(BG)
    for i, (theta, col, lbl, _) in enumerate(datasets):
        fracs = [np.mean(theta > t) * 100 for t in thrs]
        offset = (i - (n_algo - 1) / 2.0) * w
        bars = ax.bar(x + offset, fracs, w, color=col, alpha=0.85,
                      label=lbl, edgecolor='white', linewidth=0.5)
        for bar, f in zip(bars, fracs):
            if f > 1:
                ax.text(bar.get_x() + bar.get_width()/2, bar.get_height() + 0.4,
                        f'{f:.1f}%', ha='center', fontsize=8, fontweight='bold', color='#3E1C00')
    ax.set_xticks(x); ax.set_xticklabels([f'> {t}°' for t in thrs], fontsize=12)
    ax.set_ylabel('% Fibers Rogue', fontsize=13)
    ax.set_title('Three-Algorithm Comparison: Rogue Fraction by Threshold',
                 fontsize=14, fontweight='bold', color='#3E1C00')
    ax.legend(fontsize=10, framealpha=0.85)
    ax.set_ylim(0, max(max(np.mean(d[0] > t) * 100 for t in thrs) for d in datasets) * 1.35 + 5)
    ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    fig.savefig(os.path.join(plots_dir, 'compare_rogue_fractions.png'), dpi=PLOT_DPI)
    plt.close(fig); log("[COMPARE] Saved: plots/compare_rogue_fractions.png")

    # Overwrite the standard UI plot with a threshold audit:
    # left panel preserves strict thresholding; right panel shows robustness
    # to small voxelization/rounding errors near the threshold.
    fig, axes = plt.subplots(1, 2, figsize=(15, 5.8), dpi=PLOT_DPI, sharey=True)
    fig.patch.set_facecolor(BG)
    max_strict = max(max(np.mean(d[0] > t) * 100 for t in thrs) for d in datasets)
    for ax2, margin, subtitle in [
            (axes[0], 0.0, 'Strict: angle > threshold'),
            (axes[1], THRESHOLD_MARGIN_DEG,
             f'Margin audit: angle > threshold + {THRESHOLD_MARGIN_DEG:g} deg')]:
        ax2.set_facecolor(BG)
        for i, (theta, col, lbl, _) in enumerate(datasets):
            fracs = [np.mean(theta > (t + margin)) * 100 for t in thrs]
            offset = (i - (n_algo - 1) / 2.0) * w
            bars = ax2.bar(x + offset, fracs, w, color=col, alpha=0.85,
                           label=lbl, edgecolor='white', linewidth=0.5)
            for bar, f in zip(bars, fracs):
                if f > 1:
                    ax2.text(bar.get_x() + bar.get_width()/2, bar.get_height() + 0.4,
                             f'{f:.1f}%', ha='center', fontsize=7,
                             fontweight='bold', color='#3E1C00')
        ax2.set_xticks(x)
        ax2.set_xticklabels([f'> {t} deg' for t in thrs], fontsize=10)
        ax2.set_xlabel('Rogue threshold', fontsize=12)
        ax2.set_title(subtitle, fontsize=12, fontweight='bold', color='#3E1C00')
        ax2.grid(True, axis='y', alpha=0.18, linestyle=':')
        ax2.spines[['top', 'right']].set_visible(False)
    axes[0].set_ylabel('% Fibers Rogue', fontsize=13)
    axes[1].legend(fontsize=9, framealpha=0.85)
    axes[0].set_ylim(0, max_strict * 1.35 + 5)
    fig.suptitle('Three-Algorithm Comparison: Rogue Fraction by Threshold',
                 fontsize=14, fontweight='bold', color='#3E1C00')
    plt.tight_layout()
    fig.savefig(os.path.join(plots_dir, 'compare_rogue_fractions.png'), dpi=PLOT_DPI)
    plt.close(fig); log("[COMPARE] Updated: plots/compare_rogue_fractions.png includes strict and margin audit")

    # ── 4. Per-fiber scatter: Known-Ref vs Self-Ref ───────────
    merged_cs = pd.merge(
        df_kn[['fiber_id', 'theta_CAPE_deg']].rename(columns={'theta_CAPE_deg': 'theta_known'}),
        df_sf[['fiber_id', 'theta_CAPE_deg']].rename(columns={'theta_CAPE_deg': 'theta_self'}),
        on='fiber_id')
    if len(merged_cs) > 0:
        fig, ax = plt.subplots(figsize=(8, 7), dpi=PLOT_DPI)
        fig.patch.set_facecolor(BG); ax.set_facecolor(BG)
        diff = np.abs(merged_cs['theta_known'].values - merged_cs['theta_self'].values)
        sc   = ax.scatter(merged_cs['theta_known'], merged_cs['theta_self'],
                          c=diff, cmap='RdYlGn_r', alpha=0.6, s=14, edgecolors='none',
                          vmin=0, vmax=np.percentile(diff, 95))
        plt.colorbar(sc, ax=ax, label='|theta_KN - theta_SR| (deg)')
        lim = max(merged_cs['theta_known'].max(), merged_cs['theta_self'].max()) * 1.05
        ax.plot([0, lim], [0, lim], 'k--', linewidth=1, label='Perfect agreement')
        ax.set_xlabel('Known-Ref theta_CAPE (deg)', fontsize=12)
        ax.set_ylabel('Self-Ref theta_CAPE (deg)', fontsize=12)
        ax.set_title('Per-Fiber: Known-Ref vs Self-Ref',
                     fontsize=14, fontweight='bold', color='#3E1C00')
        ax.legend(fontsize=10); ax.spines[['top', 'right']].set_visible(False)
        plt.tight_layout()
        fig.savefig(os.path.join(plots_dir, 'compare_scatter.png'), dpi=PLOT_DPI)
        plt.close(fig); log("[COMPARE] Saved: plots/compare_scatter.png")
        save_bland_altman(merged_cs, 'theta_known', 'theta_self',
                          'Known-Ref CAPE', 'Self-Ref CAPE',
                          plots_dir, 'publication_bland_altman_known_vs_self')

    # ── 5. Per-fiber scatter: CAPE vs Misalignment ────────────
    if df_ma is not None and 'fiber_id' in df_ma.columns:
        for df_cape, col_cape, lbl_cape in [
                (df_kn, '#F56600', 'Known-Ref CAPE'),
                (df_sf, '#522D80', 'Self-Ref CAPE')]:
            merged_cm = pd.merge(
                df_cape[['fiber_id', 'theta_CAPE_deg']].rename(
                    columns={'theta_CAPE_deg': 'theta_cape'}),
                df_ma[['fiber_id', 'misalignment_deg']].rename(
                    columns={'misalignment_deg': 'theta_mis'}),
                on='fiber_id')
            if len(merged_cm) == 0:
                continue
            fig, ax = plt.subplots(figsize=(8, 7), dpi=PLOT_DPI)
            fig.patch.set_facecolor(BG); ax.set_facecolor(BG)
            diff_cm = np.abs(merged_cm['theta_cape'].values - merged_cm['theta_mis'].values)
            sc2 = ax.scatter(merged_cm['theta_mis'], merged_cm['theta_cape'],
                             c=diff_cm, cmap='RdYlGn_r', alpha=0.6, s=14,
                             edgecolors='none', vmin=0, vmax=np.percentile(diff_cm, 95))
            plt.colorbar(sc2, ax=ax, label='|theta difference| (deg)')
            lim2 = max(merged_cm['theta_mis'].max(), merged_cm['theta_cape'].max()) * 1.05
            ax.plot([0, lim2], [0, lim2], 'k--', linewidth=1, label='Perfect agreement')
            ax.set_xlabel(f'Misalignment ({algo_ma}) (deg)', fontsize=12)
            ax.set_ylabel(f'{lbl_cape} theta_CAPE (deg)', fontsize=12)
            ax.set_title(f'{lbl_cape} vs {algo_ma} Misalignment',
                         fontsize=13, fontweight='bold', color='#3E1C00')
            ax.legend(fontsize=10); ax.spines[['top', 'right']].set_visible(False)
            plt.tight_layout()
            safe = lbl_cape.lower().replace(' ', '_').replace('-', '_')
            fname = f'compare_scatter_{safe}_vs_misalign.png'
            fig.savefig(os.path.join(plots_dir, fname), dpi=PLOT_DPI)
            plt.close(fig); log(f"[COMPARE] Saved: plots/{fname}")
            save_bland_altman(merged_cm, 'theta_cape', 'theta_mis',
                              lbl_cape, f'Misalignment ({algo_ma})',
                              plots_dir, f'publication_bland_altman_{safe}_vs_misalign')

    # ── 6. Key statistics bar chart ───────────────────────────
    stat_names = ['Mean', 'Median', 'P95', 'Max']
    x2 = np.arange(len(stat_names)); w2 = 0.8 / n_algo
    fig, ax = plt.subplots(figsize=(11, 5), dpi=PLOT_DPI)
    fig.patch.set_facecolor(BG); ax.set_facecolor(BG)
    for i, (theta, col, lbl, _) in enumerate(datasets):
        vals = [np.mean(theta), np.median(theta),
                np.percentile(theta, 95), np.max(theta)]
        offset = (i - (n_algo - 1) / 2.0) * w2
        bars = ax.bar(x2 + offset, vals, w2, color=col, alpha=0.85,
                      label=lbl, edgecolor='white', linewidth=0.5)
        for bar, v in zip(bars, vals):
            ax.text(bar.get_x() + bar.get_width()/2, bar.get_height() + 0.3,
                    f'{v:.1f}', ha='center', fontsize=8, fontweight='bold', color='#3E1C00')
    ax.set_xticks(x2); ax.set_xticklabels(stat_names, fontsize=12)
    ax.set_ylabel('Angle (degrees)', fontsize=12)
    ax.set_title('Key Statistics Comparison — All Algorithms',
                 fontsize=14, fontweight='bold', color='#3E1C00')
    ax.legend(fontsize=10, framealpha=0.85)
    ax.spines[['top', 'right']].set_visible(False)
    plt.tight_layout()
    fig.savefig(os.path.join(plots_dir, 'compare_statistics.png'), dpi=PLOT_DPI)
    plt.close(fig); log("[COMPARE] Saved: plots/compare_statistics.png")

    # ── 7. Violin plot — angle distributions ──────────────────
    try:
        fig, ax = plt.subplots(figsize=(10, 6), dpi=PLOT_DPI)
        fig.patch.set_facecolor(BG); ax.set_facecolor(BG)
        vdata  = [d[0] for d in datasets]
        labels = [d[2] for d in datasets]
        colors = [d[1] for d in datasets]
        parts  = ax.violinplot(vdata, positions=range(len(vdata)),
                               showmedians=True, showextrema=True)
        for i, (pc, col) in enumerate(zip(parts['bodies'], colors)):
            pc.set_facecolor(col); pc.set_alpha(0.7)
        parts['cmedians'].set_color('white'); parts['cmedians'].set_linewidth(2)
        ax.set_xticks(range(len(labels))); ax.set_xticklabels(labels, fontsize=11)
        ax.set_ylabel('Angle (degrees)', fontsize=12)
        ax.set_title('Angle Distribution (Violin) — All Algorithms',
                     fontsize=14, fontweight='bold', color='#3E1C00')
        for thr in sorted(THRESHOLDS_DEG):
            ax.axhline(thr, color='grey', linestyle=':', linewidth=1, alpha=0.7)
        ax.spines[['top', 'right']].set_visible(False)
        plt.tight_layout()
        fig.savefig(os.path.join(plots_dir, 'compare_violin.png'), dpi=PLOT_DPI)
        plt.close(fig); log("[COMPARE] Saved: plots/compare_violin.png")
    except Exception as e:
        log(f"[COMPARE]   Violin plot skipped: {e}")

    # ── Merged summary CSV ────────────────────────────────────
    rows = []
    for theta, col, lbl, summary in datasets:
        row = {'algorithm': lbl}
        row.update(method_stats(theta, THRESHOLDS_DEG))
        for thr in sorted(THRESHOLDS_DEG):
            row[f'F_number_{thr}deg'] = round(float(np.mean(theta > thr)), 4)
        rows.append(row)
    pd.DataFrame(rows).to_csv(
        os.path.join(OUTPUT_DIR, 'comparison_summary.csv'), index=False)
    log("[COMPARE] Saved: comparison_summary.csv")

    log("\n" + "=" * 64)
    log("   Three-Algorithm Comparative Analysis complete!")
    log(f"   Results -> {OUTPUT_DIR}")
    log("=" * 64)


if __name__ == '__main__':
    try:
        main()
    except Exception as exc:
        import traceback
        print(f"\n[COMPARE] EXCEPTION: {type(exc).__name__}: {exc}", flush=True)
        traceback.print_exc()
        sys.exit(1)
