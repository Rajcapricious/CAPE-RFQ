package sc.fiji.rogueFiber;

import ij.IJ;

import javax.swing.SwingWorker;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts the bundled fiber_morph_pipeline.py, patches all parameters,
 * launches it via ProcessBuilder, and streams output line-by-line to the UI log.
 */
public class FiberMorphRunner extends SwingWorker<Integer, String> {

    private final String  pythonExe;
    private final String  inputLabelMap;
    private final String  outputDir;
    private final double  voxelX, voxelY, voxelZ;
    private final double  minVolume, minLength;
    private final boolean computeSurfaceArea;
    private final boolean computeCrossSection;
    private final boolean saveCenterlinePoints;
    private final boolean saveDiameterMap;

    private final Consumer<String>  lineCallback;
    private final Consumer<Boolean> doneCallback;

    private Process process;
    private File    patchedScript;

    public FiberMorphRunner(
            String pythonExe, String inputLabelMap, String outputDir,
            double voxelX, double voxelY, double voxelZ,
            double minVolume, double minLength,
            boolean computeSurfaceArea, boolean computeCrossSection,
            boolean saveCenterlinePoints, boolean saveDiameterMap,
            Consumer<String> lineCallback, Consumer<Boolean> doneCallback) {
        this.pythonExe            = pythonExe;
        this.inputLabelMap        = inputLabelMap;
        this.outputDir            = outputDir;
        this.voxelX               = voxelX;
        this.voxelY               = voxelY;
        this.voxelZ               = voxelZ;
        this.minVolume            = minVolume;
        this.minLength            = minLength;
        this.computeSurfaceArea   = computeSurfaceArea;
        this.computeCrossSection  = computeCrossSection;
        this.saveCenterlinePoints = saveCenterlinePoints;
        this.saveDiameterMap      = saveDiameterMap;
        this.lineCallback         = lineCallback;
        this.doneCallback         = doneCallback;
    }

    @Override
    protected void process(java.util.List<String> chunks) {
        if (lineCallback != null)
            for (String line : chunks) lineCallback.accept(line);
    }

    @Override
    protected Integer doInBackground() throws Exception {
        try {
            patchedScript = preparePatchedScript();
        } catch (Exception e) {
            publish("[FM] ERROR preparing pipeline script: " + e.getMessage());
            throw e;
        }

        publish("[FM] Script : " + patchedScript.getAbsolutePath());
        publish("[FM] Python : " + pythonExe);

        ProcessBuilder pb = new ProcessBuilder(pythonExe, patchedScript.getAbsolutePath());
        pb.directory(patchedScript.getParentFile());
        pb.redirectErrorStream(true);
        pb.environment().put("PYTHONIOENCODING", "utf-8");
        pb.environment().put("PYTHONUTF8", "1");

        try {
            process = pb.start();
        } catch (Exception e) {
            publish("[FM] ERROR launching Python: " + e.getMessage());
            publish("[FM]   Verify '" + pythonExe + "' is on PATH.");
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
        try {
            exit = get();
        } catch (Exception e) {
            exit = -1;
            if (lineCallback != null)
                lineCallback.accept("[FM] EXCEPTION: " + e.getClass().getSimpleName()
                        + " — " + e.getMessage());
        }
        if (patchedScript != null) patchedScript.deleteOnExit();
        if (doneCallback  != null) doneCallback.accept(exit == 0);
        if (exit != 0) IJ.log("[FM] Pipeline exited with code " + exit);
    }

    public void stopProcess() {
        if (process != null && process.isAlive()) process.destroyForcibly();
        cancel(true);
    }

    // ── Script preparation ────────────────────────────────────────────────────

    private File preparePatchedScript() throws IOException {
        String src;
        try (InputStream is = FiberMorphRunner.class
                .getResourceAsStream("fiber_morph_pipeline.py")) {
            if (is == null)
                throw new IOException(
                        "Bundled fiber_morph_pipeline.py not found in jar. Re-build the plugin.");
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] block = new byte[4096];
            int n;
            while ((n = is.read(block)) != -1) buf.write(block, 0, n);
            src = buf.toString(StandardCharsets.UTF_8.name());
        }

        src = patch(src, "INPUT_LABEL_MAP",       "r\"" + esc(inputLabelMap) + "\"");
        src = patch(src, "OUTPUT_DIR",             "r\"" + esc(outputDir)     + "\"");
        src = patch(src, "VOXEL_X",               String.valueOf(voxelX));
        src = patch(src, "VOXEL_Y",               String.valueOf(voxelY));
        src = patch(src, "VOXEL_Z",               String.valueOf(voxelZ));
        src = patch(src, "MIN_FIBER_VOLUME",       String.valueOf(minVolume));
        src = patch(src, "MIN_FIBER_LENGTH",       String.valueOf(minLength));
        src = patch(src, "COMPUTE_SURFACE_AREA",   computeSurfaceArea   ? "True" : "False");
        src = patch(src, "COMPUTE_CROSS_SECTION",  computeCrossSection  ? "True" : "False");
        src = patch(src, "SAVE_CENTERLINE_POINTS", saveCenterlinePoints ? "True" : "False");
        src = patch(src, "SAVE_DIAMETER_MAP",      saveDiameterMap      ? "True" : "False");

        String ts  = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
        File   tmp = new File(System.getProperty("java.io.tmpdir"), "fm_run_" + ts + ".py");
        Files.write(tmp.toPath(), src.getBytes(StandardCharsets.UTF_8));
        return tmp;
    }

    private String patch(String src, String varName, String newVal) {
        Pattern p = Pattern.compile("(?m)^(\\s*" + Pattern.quote(varName) + "\\s*=\\s*).*$");
        Matcher m = p.matcher(src);
        if (m.find()) return m.replaceFirst("$1" + Matcher.quoteReplacement(newVal));
        return src + "\n" + varName + " = " + newVal + "\n";
    }

    private String esc(String path) { return path.replace("\\", "\\\\"); }
}
