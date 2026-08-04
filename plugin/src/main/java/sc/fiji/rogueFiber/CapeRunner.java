package sc.fiji.rogueFiber;

import ij.IJ;

import javax.swing.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * CapeRunner — runs the bundled cape_rfq_pipeline.py.
 * Supports ALGORITHM_MODE = "known" | "self".
 */
public class CapeRunner extends SwingWorker<Integer, String> {

    private final String  pythonExe;
    private final String  inputMap;
    private final String  outputDir;
    private final double  voxelX, voxelY, voxelZ;

    // Algorithm mode
    private final String  algorithmMode;   // "known" | "self"

    // Known-reference direction (used when algorithmMode == "known")
    private final double  refDirZ, refDirY, refDirX;

    // Self-referenced mode parameters
    private final int     nSphereCandidates;
    private final int     maxIterRefinement;
    private final double  convergenceTolDeg;

    // Slab-based cross-section correction
    private final int     nSlabs;
    private final int     minVoxelsPerSlab;
    private final String  robustMethod;    // "mean" | "median" | "trimmed"

    // Fiber filters
    private final int     minVoxels;
    private final double  minProjLength;

    // Classification
    private final List<Double> thresholds;
    private final boolean useAdaptive;
    private final double  adaptiveK;
    private final double  epsilon;

    // Output
    private final int     histBins;
    private final int     plotDpi;

    // Stage 2 — Instance Integrity Audit
    private final String  auditMode;          // "audit" | "filter"
    private final double  underegFracThr;
    private final int     underegMinSlabs;
    private final int     underegGapVoxels;
    private final double  overegMaxLenRatio;
    private final double  overegMaxVoxRatio;
    private final double  overegEndpointGapUm;
    private final double  overegAngleDeg;
    private final double  overegRadiusRatio;

    private final Consumer<String>  lineCallback;
    private final Consumer<Boolean> doneCallback;

    private Process process;
    private File    patchedScript;

    public CapeRunner(
            String  pythonExe,    String  inputMap,    String  outputDir,
            double  voxelX,       double  voxelY,      double  voxelZ,
            String  algorithmMode,
            double  refDirZ,      double  refDirY,     double  refDirX,
            int     nSphereCandidates, int maxIterRefinement, double convergenceTolDeg,
            int     nSlabs,       int     minVoxelsPerSlab, String robustMethod,
            int     minVoxels,    double  minProjLength,
            List<Double> thresholds, boolean useAdaptive, double adaptiveK,
            double  epsilon,
            int     histBins,     int     plotDpi,
            // Stage 2/3 audit parameters
            String  auditMode,
            double  underegFracThr,   int underegMinSlabs, int underegGapVoxels,
            double  overegMaxLenRatio, double overegMaxVoxRatio,
            double  overegEndpointGapUm, double overegAngleDeg, double overegRadiusRatio,
            Consumer<String>  lineCallback,
            Consumer<Boolean> doneCallback) {

        this.pythonExe           = pythonExe;
        this.inputMap            = inputMap;
        this.outputDir           = outputDir;
        this.voxelX              = voxelX;
        this.voxelY              = voxelY;
        this.voxelZ              = voxelZ;
        this.algorithmMode       = algorithmMode;
        this.refDirZ             = refDirZ;
        this.refDirY             = refDirY;
        this.refDirX             = refDirX;
        this.nSphereCandidates   = nSphereCandidates;
        this.maxIterRefinement   = maxIterRefinement;
        this.convergenceTolDeg   = convergenceTolDeg;
        this.nSlabs              = nSlabs;
        this.minVoxelsPerSlab    = minVoxelsPerSlab;
        this.robustMethod        = robustMethod;
        this.minVoxels           = minVoxels;
        this.minProjLength       = minProjLength;
        this.thresholds          = thresholds;
        this.useAdaptive         = useAdaptive;
        this.adaptiveK           = adaptiveK;
        this.epsilon             = epsilon;
        this.histBins            = histBins;
        this.plotDpi             = plotDpi;
        this.auditMode           = auditMode;
        this.underegFracThr      = underegFracThr;
        this.underegMinSlabs     = underegMinSlabs;
        this.underegGapVoxels    = underegGapVoxels;
        this.overegMaxLenRatio   = overegMaxLenRatio;
        this.overegMaxVoxRatio   = overegMaxVoxRatio;
        this.overegEndpointGapUm = overegEndpointGapUm;
        this.overegAngleDeg      = overegAngleDeg;
        this.overegRadiusRatio   = overegRadiusRatio;
        this.lineCallback        = lineCallback;
        this.doneCallback        = doneCallback;
    }

    @Override
    protected void process(List<String> chunks) {
        if (lineCallback != null)
            for (String line : chunks) lineCallback.accept(line);
    }

    @Override
    protected Integer doInBackground() throws Exception {
        try { patchedScript = preparePatchedScript(); }
        catch (Exception e) {
            publish("[CAPE] ERROR -- could not prepare script: " + e.getMessage()); throw e;
        }
        publish("[CAPE] Script: " + patchedScript.getAbsolutePath());
        publish("[CAPE] Python: " + pythonExe);

        ProcessBuilder pb = new ProcessBuilder(pythonExe, patchedScript.getAbsolutePath());
        pb.directory(patchedScript.getParentFile());
        pb.redirectErrorStream(true);
        pb.environment().put("PYTHONIOENCODING", "utf-8");
        pb.environment().put("PYTHONUTF8",       "1");
        try { process = pb.start(); }
        catch (Exception e) {
            publish("[CAPE] ERROR -- could not launch Python: " + e.getMessage()); throw e;
        }
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) publish(line);
        }
        return process.waitFor();
    }

    @Override
    protected void done() {
        int exit;
        try { exit = get(); }
        catch (Exception e) {
            exit = -1;
            if (lineCallback != null)
                lineCallback.accept("[CAPE] EXCEPTION: "
                        + e.getClass().getSimpleName() + " -- " + e.getMessage());
        }
        if (patchedScript != null) patchedScript.deleteOnExit();
        if (doneCallback  != null) doneCallback.accept(exit == 0);
        if (exit != 0) IJ.log("[CAPE] Pipeline exited with code " + exit);
    }

    public void stopProcess() {
        if (process != null && process.isAlive()) process.destroyForcibly();
        cancel(true);
    }

    private File preparePatchedScript() throws IOException {
        String src;
        try (InputStream is = CapeRunner.class.getResourceAsStream("cape_rfq_pipeline.py")) {
            if (is == null)
                throw new IOException("cape_rfq_pipeline.py not found in jar.");
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] block = new byte[4096]; int n;
            while ((n = is.read(block)) != -1) buf.write(block, 0, n);
            src = buf.toString(StandardCharsets.UTF_8.name());
        }

        src = patch(src, "INPUT_LABELMAP",        "r\"" + esc(inputMap)  + "\"");
        src = patch(src, "OUTPUT_DIR",            "r\"" + esc(outputDir) + "\"");
        src = patch(src, "VOXEL_SIZE_X",          String.valueOf(voxelX));
        src = patch(src, "VOXEL_SIZE_Y",          String.valueOf(voxelY));
        src = patch(src, "VOXEL_SIZE_Z",          String.valueOf(voxelZ));
        src = patch(src, "ALGORITHM_MODE",        "\"" + algorithmMode + "\"");
        src = patch(src, "REF_DIR_Z",             String.valueOf(refDirZ));
        src = patch(src, "REF_DIR_Y",             String.valueOf(refDirY));
        src = patch(src, "REF_DIR_X",             String.valueOf(refDirX));
        src = patch(src, "N_SPHERE_CANDIDATES",   String.valueOf(nSphereCandidates));
        src = patch(src, "MAX_ITER_REFINEMENT",   String.valueOf(maxIterRefinement));
        src = patch(src, "CONVERGENCE_TOL_DEG",   String.valueOf(convergenceTolDeg));
        src = patch(src, "N_SLABS",               String.valueOf(nSlabs));
        src = patch(src, "MIN_VOXELS_PER_SLAB",   String.valueOf(minVoxelsPerSlab));
        src = patch(src, "ROBUST_METHOD",         "\"" + robustMethod + "\"");
        src = patch(src, "MIN_VOXELS",            String.valueOf(minVoxels));
        src = patch(src, "MIN_PROJ_LENGTH",       String.valueOf(minProjLength));
        src = patch(src, "THRESHOLDS_DEG",        buildThreshList());
        src = patch(src, "USE_ADAPTIVE",          useAdaptive ? "True" : "False");
        src = patch(src, "ADAPTIVE_K",            String.valueOf(adaptiveK));
        src = patch(src, "EPSILON",               String.valueOf(epsilon));
        src = patch(src, "HIST_BINS",             String.valueOf(histBins));
        src = patch(src, "PLOT_DPI",              String.valueOf(plotDpi));
        src = patch(src, "AUDIT_MODE",            "\"" + auditMode + "\"");
        src = patch(src, "UNDEREG_FRAC_THRESHOLD", String.valueOf(underegFracThr));
        src = patch(src, "UNDEREG_MIN_SLABS",      String.valueOf(underegMinSlabs));
        src = patch(src, "UNDEREG_GAP_VOXELS",     String.valueOf(underegGapVoxels));
        src = patch(src, "OVEREG_MAX_LENGTH_RATIO", String.valueOf(overegMaxLenRatio));
        src = patch(src, "OVEREG_MAX_VOXELS_RATIO", String.valueOf(overegMaxVoxRatio));
        src = patch(src, "OVEREG_ENDPOINT_GAP_UM",  String.valueOf(overegEndpointGapUm));
        src = patch(src, "OVEREG_ANGLE_DEG",         String.valueOf(overegAngleDeg));
        src = patch(src, "OVEREG_RADIUS_RATIO",      String.valueOf(overegRadiusRatio));

        String ts  = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
        File   tmp = new File(System.getProperty("java.io.tmpdir"),
                              "cape_rfq_run_" + ts + ".py");
        Files.write(tmp.toPath(), src.getBytes(StandardCharsets.UTF_8));
        return tmp;
    }

    private String patch(String src, String varName, String newVal) {
        Pattern p = Pattern.compile("(?m)^(\\s*" + Pattern.quote(varName) + "\\s*=\\s*).*$");
        Matcher m = p.matcher(src);
        if (m.find()) return m.replaceFirst("$1" + Matcher.quoteReplacement(newVal));
        return src + "\n" + varName + " = " + newVal + "\n";
    }

    private String buildThreshList() {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < thresholds.size(); i++) {
            if (i > 0) sb.append(", ");
            double v = thresholds.get(i);
            sb.append(v == Math.floor(v) ? String.valueOf((int) v) : String.valueOf(v));
        }
        return sb.append("]").toString();
    }

    private String esc(String path) {
        return path == null ? "" : path.replace("\\", "\\\\");
    }
}
