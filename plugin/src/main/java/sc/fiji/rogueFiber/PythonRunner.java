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
 * Rogue Fiber Quantification — PythonRunner v4.0
 * Input: instance label map only.
 * Patches parameters, launches the pipeline, streams output.
 */
public class PythonRunner extends SwingWorker<Integer, String> {

    private final String  pythonExe;
    private final String  inputMap;          // mandatory instance label map
    private final String  outputDir;
    private final double  voxelX, voxelY, voxelZ;
    private final String  algorithm;
    private final String  runMode;

    // Stage 1 basic filters
    private final int     minVoxels;
    private final int     minZSpan;
    private final Double  minAniso;          // null = disabled

    // Algorithm B
    private final int     minPxPerSlice;
    private final double  maxCentroidJump;
    private final int     splineDegree;
    private final double  straightnessCutoff;
    private final double  outlierSigma;

    // Stage 3
    private final String       weightMode;
    private final List<Double> thresholds;
    private final int          primaryThreshold;
    private final String       referenceMode;
    private final double       knownVrefZ, knownVrefY, knownVrefX;
    private final double       algoDisagreeThr;

    // Output
    private final int     histBins;
    private final int     plotDpi;

    // Callbacks
    private final Consumer<String>  lineCallback;
    private final Consumer<Boolean> doneCallback;

    private Process process;
    private File    patchedScript;

    public PythonRunner(
            String  pythonExe,      String  inputMap,
            String  outputDir,
            double  voxelX,         double  voxelY,     double  voxelZ,
            String  algorithm,      String  runMode,
            int     minVoxels,      int     minZSpan,    Double  minAniso,
            int     minPxPerSlice,  double  maxCentroidJump,
            int     splineDegree,   double  straightnessCutoff, double outlierSigma,
            String  weightMode,     List<Double> thresholds,
            int     primaryThreshold,
            String  referenceMode,
            double  knownVrefZ,     double  knownVrefY,  double  knownVrefX,
            double  algoDisagreeThr,
            int     histBins,       int     plotDpi,
            Consumer<String>  lineCallback,
            Consumer<Boolean> doneCallback) {

        this.pythonExe          = pythonExe;
        this.inputMap           = inputMap;
        this.outputDir          = outputDir;
        this.voxelX             = voxelX;
        this.voxelY             = voxelY;
        this.voxelZ             = voxelZ;
        this.algorithm          = algorithm;
        this.runMode            = runMode;
        this.minVoxels          = minVoxels;
        this.minZSpan           = minZSpan;
        this.minAniso           = minAniso;
        this.minPxPerSlice      = minPxPerSlice;
        this.maxCentroidJump    = maxCentroidJump;
        this.splineDegree       = splineDegree;
        this.straightnessCutoff = straightnessCutoff;
        this.outlierSigma       = outlierSigma;
        this.weightMode         = weightMode;
        this.thresholds         = thresholds;
        this.primaryThreshold   = primaryThreshold;
        this.referenceMode      = referenceMode;
        this.knownVrefZ         = knownVrefZ;
        this.knownVrefY         = knownVrefY;
        this.knownVrefX         = knownVrefX;
        this.algoDisagreeThr    = algoDisagreeThr;
        this.histBins           = histBins;
        this.plotDpi            = plotDpi;
        this.lineCallback       = lineCallback;
        this.doneCallback       = doneCallback;
    }

    @Override
    protected void process(List<String> chunks) {
        if (lineCallback != null)
            for (String line : chunks) lineCallback.accept(line);
    }

    @Override
    protected Integer doInBackground() throws Exception {
        try {
            patchedScript = preparePatchedScript();
        } catch (Exception e) {
            publish("[RFC] ERROR -- could not prepare pipeline script: " + e.getMessage());
            throw e;
        }
        publish("[RFC] Script written to: " + patchedScript.getAbsolutePath());
        publish("[RFC] Python executable: " + pythonExe);

        ProcessBuilder pb = new ProcessBuilder(pythonExe, patchedScript.getAbsolutePath());
        pb.directory(patchedScript.getParentFile());
        pb.redirectErrorStream(true);
        pb.environment().put("PYTHONIOENCODING", "utf-8");
        pb.environment().put("PYTHONUTF8",       "1");

        try {
            process = pb.start();
        } catch (Exception e) {
            publish("[RFC] ERROR -- could not launch Python: " + e.getMessage());
            throw e;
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
                lineCallback.accept("[RFC] EXCEPTION: "
                        + e.getClass().getSimpleName() + " -- " + e.getMessage());
        }
        if (patchedScript != null) patchedScript.deleteOnExit();
        if (doneCallback  != null) doneCallback.accept(exit == 0);
        if (exit != 0) IJ.log("[RFC] Pipeline exited with code " + exit);
    }

    public void stopProcess() {
        if (process != null && process.isAlive()) process.destroyForcibly();
        cancel(true);
    }

    private File preparePatchedScript() throws IOException {
        String src;
        try (InputStream is = PythonRunner.class
                .getResourceAsStream("fiber_analysis_pipeline.py")) {
            if (is == null)
                throw new IOException(
                    "Bundled pipeline script not found in jar. Re-build the plugin.");
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] block = new byte[4096]; int n;
            while ((n = is.read(block)) != -1) buf.write(block, 0, n);
            src = buf.toString(StandardCharsets.UTF_8.name());
        }

        src = patch(src, "INPUT_LABELMAP",           "r\"" + esc(inputMap)  + "\"");
        src = patch(src, "OUTPUT_DIR",               "r\"" + esc(outputDir) + "\"");
        src = patch(src, "VOXEL_SIZE_X",             String.valueOf(voxelX));
        src = patch(src, "VOXEL_SIZE_Y",             String.valueOf(voxelY));
        src = patch(src, "VOXEL_SIZE_Z",             String.valueOf(voxelZ));
        src = patch(src, "ALGORITHM",                "\"" + algorithm + "\"");
        src = patch(src, "RUN_MODE",                 "\"" + runMode   + "\"");
        src = patch(src, "MIN_VOXELS_PER_FIBER",     String.valueOf(minVoxels));
        src = patch(src, "MIN_Z_SPAN",               String.valueOf(minZSpan));
        src = patch(src, "MIN_ANISOTROPY_L1_L2",
                    minAniso == null ? "None" : String.valueOf(minAniso));
        src = patch(src, "MIN_PX_PER_SLICE",         String.valueOf(minPxPerSlice));
        src = patch(src, "MAX_CENTROID_JUMP",        String.valueOf(maxCentroidJump));
        src = patch(src, "SPLINE_DEGREE",            String.valueOf(splineDegree));
        src = patch(src, "STRAIGHTNESS_CUTOFF",      String.valueOf(straightnessCutoff));
        src = patch(src, "OUTLIER_SIGMA",            String.valueOf(outlierSigma));
        src = patch(src, "WEIGHT_MODE",              "\"" + weightMode + "\"");
        src = patch(src, "THRESHOLDS_DEG",           buildThreshList());
        src = patch(src, "PRIMARY_THRESHOLD",        String.valueOf(primaryThreshold));
        src = patch(src, "REFERENCE_MODE",           "\"" + referenceMode + "\"");
        src = patch(src, "KNOWN_VREF_Z",             String.valueOf(knownVrefZ));
        src = patch(src, "KNOWN_VREF_Y",             String.valueOf(knownVrefY));
        src = patch(src, "KNOWN_VREF_X",             String.valueOf(knownVrefX));
        src = patch(src, "ALGO_DISAGREEMENT_THRESHOLD", String.valueOf(algoDisagreeThr));
        src = patch(src, "HIST_BINS",                String.valueOf(histBins));
        src = patch(src, "PLOT_DPI",                 String.valueOf(plotDpi));

        String ts  = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
        File   tmp = new File(System.getProperty("java.io.tmpdir"),
                              "rogue_fiber_run_" + ts + ".py");
        Files.write(tmp.toPath(), src.getBytes(StandardCharsets.UTF_8));
        return tmp;
    }

    private String patch(String src, String varName, String newVal) {
        Pattern p = Pattern.compile(
                "(?m)^(\\s*" + Pattern.quote(varName) + "\\s*=\\s*).*$");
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
