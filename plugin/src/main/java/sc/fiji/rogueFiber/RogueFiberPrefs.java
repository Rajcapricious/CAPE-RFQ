package sc.fiji.rogueFiber;

import ij.Prefs;

/**
 * Persists all SA-RFQ dialog settings using Fiji's ij.Prefs  (v3.0).
 */
public class RogueFiberPrefs {

    // ── Inputs ────────────────────────────────────────────────
    public static final String KEY_PYTHON_EXE       = "RogueFiber.pythonExe";
    public static final String KEY_SCRIPT_PATH      = "RogueFiber.scriptPath";
    public static final String KEY_PROB_MAP         = "RogueFiber.probMap";      // mandatory
    public static final String KEY_INPUT_MAP        = "RogueFiber.inputMap";     // optional
    public static final String KEY_ENVELOPE_MASK    = "RogueFiber.envelopeMask"; // optional
    public static final String KEY_CORE_MASK        = "RogueFiber.coreMask";     // optional
    public static final String KEY_MARKERS          = "RogueFiber.markers";      // optional
    public static final String KEY_OUTPUT_DIR       = "RogueFiber.outputDir";

    // ── Voxel spacing ─────────────────────────────────────────
    public static final String KEY_VOXEL_X          = "RogueFiber.voxelX";
    public static final String KEY_VOXEL_Y          = "RogueFiber.voxelY";
    public static final String KEY_VOXEL_Z          = "RogueFiber.voxelZ";

    // ── Algorithm ─────────────────────────────────────────────
    public static final String KEY_ALGORITHM        = "RogueFiber.algorithm";

    // ── Probability thresholds ────────────────────────────────
    public static final String KEY_PROB_CORE_THR    = "RogueFiber.probCoreThr";
    public static final String KEY_PROB_ENV_THR     = "RogueFiber.probEnvThr";
    public static final String KEY_FIBER_CHANNEL    = "RogueFiber.fiberChannel";

    // ── Stage 1 reliability ───────────────────────────────────
    public static final String KEY_MIN_VOXELS       = "RogueFiber.minVoxels";
    public static final String KEY_MIN_Z_SPAN       = "RogueFiber.minZSpan";
    public static final String KEY_MIN_ENV_SUPPORT  = "RogueFiber.minEnvSupport";
    public static final String KEY_MIN_CORE_SUPPORT = "RogueFiber.minCoreSupport";
    public static final String KEY_N_CORE_MIN       = "RogueFiber.nCoreMin";
    public static final String KEY_MIN_MEAN_PROB    = "RogueFiber.minMeanProb";
    public static final String KEY_MIN_BOUNDARY     = "RogueFiber.minBoundaryDist";
    public static final String KEY_MAX_JUNCTIONS    = "RogueFiber.maxJunctions";
    public static final String KEY_MIN_ANISO        = "RogueFiber.minAniso";
    public static final String KEY_DISABLE_ANISO    = "RogueFiber.disableAniso";
    public static final String KEY_INCLUDE_FLAGGED  = "RogueFiber.includeFlagged";

    // ── Algorithm B ───────────────────────────────────────────
    public static final String KEY_MIN_PX_PER_SLICE     = "RogueFiber.minPxPerSlice";
    public static final String KEY_MAX_CENTROID_JUMP    = "RogueFiber.maxCentroidJump";
    public static final String KEY_SPLINE_DEGREE        = "RogueFiber.splineDegree";
    public static final String KEY_STRAIGHTNESS_CUTOFF  = "RogueFiber.straightnessCutoff";
    public static final String KEY_OUTLIER_SIGMA        = "RogueFiber.outlierSigma";

    // ── Stage 3 ───────────────────────────────────────────────
    public static final String KEY_WEIGHT_MODE          = "RogueFiber.weightMode";
    public static final String KEY_THRESHOLDS           = "RogueFiber.thresholds";
    public static final String KEY_PRIMARY_THRESHOLD    = "RogueFiber.primaryThreshold";
    public static final String KEY_REFERENCE_MODE       = "RogueFiber.referenceMode";
    public static final String KEY_KNOWN_VREF_Z         = "RogueFiber.knownVrefZ";
    public static final String KEY_KNOWN_VREF_Y         = "RogueFiber.knownVrefY";
    public static final String KEY_KNOWN_VREF_X         = "RogueFiber.knownVrefX";
    public static final String KEY_ALGO_DISAGREE_THR    = "RogueFiber.algoDisagreeThr";

    // ── Output ────────────────────────────────────────────────
    public static final String KEY_HIST_BINS        = "RogueFiber.histBins";
    public static final String KEY_PLOT_DPI         = "RogueFiber.plotDpi";
    public static final String KEY_OPEN_FOLDER      = "RogueFiber.openFolder";
    public static final String KEY_LOAD_RESULTS     = "RogueFiber.loadResults";
    public static final String KEY_SHOW_LOG         = "RogueFiber.showLog";

    // ── UI state ──────────────────────────────────────────────
    public static final String KEY_ADVANCED_MODE    = "RogueFiber.advancedMode";

    // ── Defaults ──────────────────────────────────────────────
    public static final String  DEF_PYTHON_EXE          = "python";
    public static final String  DEF_SCRIPT_PATH         = "";
    public static final String  DEF_PROB_MAP            = "";
    public static final String  DEF_INPUT_MAP           = "";
    public static final String  DEF_ENVELOPE_MASK       = "";
    public static final String  DEF_CORE_MASK           = "";
    public static final String  DEF_MARKERS             = "";
    public static final String  DEF_OUTPUT_DIR          = "";
    public static final double  DEF_VOXEL_X             = 1.895;
    public static final double  DEF_VOXEL_Y             = 1.895;
    public static final double  DEF_VOXEL_Z             = 1.895;
    public static final String  DEF_ALGORITHM           = "BOTH";
    public static final double  DEF_PROB_CORE_THR       = 0.80;
    public static final double  DEF_PROB_ENV_THR        = 0.35;
    public static final int     DEF_FIBER_CHANNEL       = -1;   // -1 = auto-detect
    public static final int     DEF_MIN_VOXELS          = 200;
    public static final int     DEF_MIN_Z_SPAN          = 10;
    public static final double  DEF_MIN_ENV_SUPPORT     = 0.95;
    public static final double  DEF_MIN_CORE_SUPPORT    = 0.10;
    public static final int     DEF_N_CORE_MIN          = 10;
    public static final double  DEF_MIN_MEAN_PROB       = 0.50;
    public static final double  DEF_MIN_BOUNDARY        = 2.0;
    public static final int     DEF_MAX_JUNCTIONS       = 1;
    public static final double  DEF_MIN_ANISO           = 2.0;
    public static final boolean DEF_DISABLE_ANISO       = false;
    public static final boolean DEF_INCLUDE_FLAGGED     = true;
    public static final int     DEF_MIN_PX_PER_SLICE    = 5;
    public static final double  DEF_MAX_CENTROID_JUMP   = 0.0;
    public static final int     DEF_SPLINE_DEGREE       = 3;
    public static final double  DEF_STRAIGHTNESS_CUTOFF = 0.95;
    public static final double  DEF_OUTLIER_SIGMA       = 3.0;
    public static final String  DEF_WEIGHT_MODE         = "length";
    public static final String  DEF_THRESHOLDS          = "5,10,15,20";
    public static final int     DEF_PRIMARY_THRESHOLD   = 15;
    public static final String  DEF_REFERENCE_MODE      = "known";
    public static final double  DEF_KNOWN_VREF_Z        = 1.0;
    public static final double  DEF_KNOWN_VREF_Y        = 0.0;
    public static final double  DEF_KNOWN_VREF_X        = 0.0;
    public static final double  DEF_ALGO_DISAGREE_THR   = 10.0;
    public static final int     DEF_HIST_BINS           = 60;
    public static final int     DEF_PLOT_DPI            = 250;
    public static final boolean DEF_OPEN_FOLDER         = true;
    public static final boolean DEF_LOAD_RESULTS        = true;
    public static final boolean DEF_SHOW_LOG            = true;
    public static final boolean DEF_ADVANCED_MODE       = false;

    // ── Getters ───────────────────────────────────────────────
    public static String  get(String k, String  d) { return Prefs.get(k, d); }
    public static double  getDouble(String k, double  d) { return Prefs.get(k, d); }
    public static int     getInt(String k, int d) { return (int) Prefs.get(k, (double) d); }
    public static boolean getBoolean(String k, boolean d) { return Prefs.get(k, d); }

    // ── Setters ───────────────────────────────────────────────
    public static void set(String k, String  v) { Prefs.set(k, v); }
    public static void set(String k, double  v) { Prefs.set(k, v); }
    public static void set(String k, boolean v) { Prefs.set(k, v); }

    // ── Save all ──────────────────────────────────────────────
    public static void saveAll(
            String  pythonExe,      String  probMapPath,
            String  inputMap,       String  envelopeMask,
            String  coreMask,       String  markers,
            String  outputDir,
            double  voxelX,         double  voxelY,         double  voxelZ,
            String  algorithm,
            double  probCoreThr,    double  probEnvThr,
            int     fiberChannel,
            int     minVoxels,      int     minZSpan,
            double  minEnvSupport,  double  minCoreSupport,  int     nCoreMin,
            double  minMeanProb,    double  minBoundary,
            int     maxJunctions,   double  minAniso,        boolean disableAniso,
            boolean includeFlagged,
            int     minPxPerSlice,  double  maxCentroidJump,
            int     splineDegree,   double  straightnessCutoff, double outlierSigma,
            String  weightMode,     String  thresholds,
            int     primaryThreshold,
            String  referenceMode,
            double  knownVrefZ,     double  knownVrefY,      double  knownVrefX,
            double  algoDisagreeThr,
            int     histBins,       int     plotDpi,
            boolean openFolder,     boolean loadResults,     boolean showLog,
            boolean advancedMode) {

        Prefs.set(KEY_PYTHON_EXE,        pythonExe);
        Prefs.set(KEY_PROB_MAP,          probMapPath);
        Prefs.set(KEY_INPUT_MAP,         inputMap);
        Prefs.set(KEY_ENVELOPE_MASK,     envelopeMask);
        Prefs.set(KEY_CORE_MASK,         coreMask);
        Prefs.set(KEY_MARKERS,           markers);
        Prefs.set(KEY_OUTPUT_DIR,        outputDir);
        Prefs.set(KEY_VOXEL_X,           voxelX);
        Prefs.set(KEY_VOXEL_Y,           voxelY);
        Prefs.set(KEY_VOXEL_Z,           voxelZ);
        Prefs.set(KEY_ALGORITHM,         algorithm);
        Prefs.set(KEY_PROB_CORE_THR,     probCoreThr);
        Prefs.set(KEY_PROB_ENV_THR,      probEnvThr);
        Prefs.set(KEY_FIBER_CHANNEL,     (double) fiberChannel);
        Prefs.set(KEY_MIN_VOXELS,        (double) minVoxels);
        Prefs.set(KEY_MIN_Z_SPAN,        (double) minZSpan);
        Prefs.set(KEY_MIN_ENV_SUPPORT,   minEnvSupport);
        Prefs.set(KEY_MIN_CORE_SUPPORT,  minCoreSupport);
        Prefs.set(KEY_N_CORE_MIN,        (double) nCoreMin);
        Prefs.set(KEY_MIN_MEAN_PROB,     minMeanProb);
        Prefs.set(KEY_MIN_BOUNDARY,      minBoundary);
        Prefs.set(KEY_MAX_JUNCTIONS,     (double) maxJunctions);
        Prefs.set(KEY_MIN_ANISO,         minAniso);
        Prefs.set(KEY_DISABLE_ANISO,     disableAniso);
        Prefs.set(KEY_INCLUDE_FLAGGED,   includeFlagged);
        Prefs.set(KEY_MIN_PX_PER_SLICE,  (double) minPxPerSlice);
        Prefs.set(KEY_MAX_CENTROID_JUMP, maxCentroidJump);
        Prefs.set(KEY_SPLINE_DEGREE,     (double) splineDegree);
        Prefs.set(KEY_STRAIGHTNESS_CUTOFF, straightnessCutoff);
        Prefs.set(KEY_OUTLIER_SIGMA,     outlierSigma);
        Prefs.set(KEY_WEIGHT_MODE,       weightMode);
        Prefs.set(KEY_THRESHOLDS,        thresholds);
        Prefs.set(KEY_PRIMARY_THRESHOLD, (double) primaryThreshold);
        Prefs.set(KEY_REFERENCE_MODE,    referenceMode);
        Prefs.set(KEY_KNOWN_VREF_Z,      knownVrefZ);
        Prefs.set(KEY_KNOWN_VREF_Y,      knownVrefY);
        Prefs.set(KEY_KNOWN_VREF_X,      knownVrefX);
        Prefs.set(KEY_ALGO_DISAGREE_THR, algoDisagreeThr);
        Prefs.set(KEY_HIST_BINS,         (double) histBins);
        Prefs.set(KEY_PLOT_DPI,          (double) plotDpi);
        Prefs.set(KEY_OPEN_FOLDER,       openFolder);
        Prefs.set(KEY_LOAD_RESULTS,      loadResults);
        Prefs.set(KEY_SHOW_LOG,          showLog);
        Prefs.set(KEY_ADVANCED_MODE,     advancedMode);
        Prefs.savePreferences();
    }

    public static void resetDefaults() {
        Prefs.set(KEY_PYTHON_EXE,        DEF_PYTHON_EXE);
        Prefs.set(KEY_PROB_MAP,          DEF_PROB_MAP);
        Prefs.set(KEY_INPUT_MAP,         DEF_INPUT_MAP);
        Prefs.set(KEY_ENVELOPE_MASK,     DEF_ENVELOPE_MASK);
        Prefs.set(KEY_CORE_MASK,         DEF_CORE_MASK);
        Prefs.set(KEY_MARKERS,           DEF_MARKERS);
        Prefs.set(KEY_OUTPUT_DIR,        DEF_OUTPUT_DIR);
        Prefs.set(KEY_VOXEL_X,           DEF_VOXEL_X);
        Prefs.set(KEY_VOXEL_Y,           DEF_VOXEL_Y);
        Prefs.set(KEY_VOXEL_Z,           DEF_VOXEL_Z);
        Prefs.set(KEY_ALGORITHM,         DEF_ALGORITHM);
        Prefs.set(KEY_PROB_CORE_THR,     DEF_PROB_CORE_THR);
        Prefs.set(KEY_PROB_ENV_THR,      DEF_PROB_ENV_THR);
        Prefs.set(KEY_FIBER_CHANNEL,     (double) DEF_FIBER_CHANNEL);
        Prefs.set(KEY_MIN_VOXELS,        (double) DEF_MIN_VOXELS);
        Prefs.set(KEY_MIN_Z_SPAN,        (double) DEF_MIN_Z_SPAN);
        Prefs.set(KEY_MIN_ENV_SUPPORT,   DEF_MIN_ENV_SUPPORT);
        Prefs.set(KEY_MIN_CORE_SUPPORT,  DEF_MIN_CORE_SUPPORT);
        Prefs.set(KEY_N_CORE_MIN,        (double) DEF_N_CORE_MIN);
        Prefs.set(KEY_MIN_MEAN_PROB,     DEF_MIN_MEAN_PROB);
        Prefs.set(KEY_MIN_BOUNDARY,      DEF_MIN_BOUNDARY);
        Prefs.set(KEY_MAX_JUNCTIONS,     (double) DEF_MAX_JUNCTIONS);
        Prefs.set(KEY_MIN_ANISO,         DEF_MIN_ANISO);
        Prefs.set(KEY_DISABLE_ANISO,     DEF_DISABLE_ANISO);
        Prefs.set(KEY_INCLUDE_FLAGGED,   DEF_INCLUDE_FLAGGED);
        Prefs.set(KEY_MIN_PX_PER_SLICE,  (double) DEF_MIN_PX_PER_SLICE);
        Prefs.set(KEY_MAX_CENTROID_JUMP, DEF_MAX_CENTROID_JUMP);
        Prefs.set(KEY_SPLINE_DEGREE,     (double) DEF_SPLINE_DEGREE);
        Prefs.set(KEY_STRAIGHTNESS_CUTOFF, DEF_STRAIGHTNESS_CUTOFF);
        Prefs.set(KEY_OUTLIER_SIGMA,     DEF_OUTLIER_SIGMA);
        Prefs.set(KEY_WEIGHT_MODE,       DEF_WEIGHT_MODE);
        Prefs.set(KEY_THRESHOLDS,        DEF_THRESHOLDS);
        Prefs.set(KEY_PRIMARY_THRESHOLD, (double) DEF_PRIMARY_THRESHOLD);
        Prefs.set(KEY_REFERENCE_MODE,    DEF_REFERENCE_MODE);
        Prefs.set(KEY_KNOWN_VREF_Z,      DEF_KNOWN_VREF_Z);
        Prefs.set(KEY_KNOWN_VREF_Y,      DEF_KNOWN_VREF_Y);
        Prefs.set(KEY_KNOWN_VREF_X,      DEF_KNOWN_VREF_X);
        Prefs.set(KEY_ALGO_DISAGREE_THR, DEF_ALGO_DISAGREE_THR);
        Prefs.set(KEY_HIST_BINS,         (double) DEF_HIST_BINS);
        Prefs.set(KEY_PLOT_DPI,          (double) DEF_PLOT_DPI);
        Prefs.set(KEY_OPEN_FOLDER,       DEF_OPEN_FOLDER);
        Prefs.set(KEY_LOAD_RESULTS,      DEF_LOAD_RESULTS);
        Prefs.set(KEY_SHOW_LOG,          DEF_SHOW_LOG);
        Prefs.set(KEY_ADVANCED_MODE,     DEF_ADVANCED_MODE);
        Prefs.savePreferences();
    }
}
