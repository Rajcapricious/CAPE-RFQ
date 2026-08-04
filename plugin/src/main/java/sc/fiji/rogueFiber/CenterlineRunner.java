package sc.fiji.rogueFiber;

import ij.IJ;

import javax.swing.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts the bundled centerline pipeline script, patches parameters,
 * launches it via ProcessBuilder, and streams output line-by-line to the UI log.
 */
public class CenterlineRunner extends SwingWorker<Integer, String> {

    private final String  pythonExe;
    private final String  rawMaskPath;
    private final String  instanceMapPath;
    private final String  outputDir;
    private final double  voxelX, voxelY, voxelZ;
    private final double  toleranceUm;
    private final boolean toleranceInVoxels;
    private final double  minBranchLength;
    private final boolean doOverlays;
    private final boolean doTables;
    private final boolean doCompMaps;
    private final boolean doCsv;

    private final Consumer<String>  lineCallback;
    private final Consumer<Boolean> doneCallback;

    private Process process;
    private File    patchedScript;

    public CenterlineRunner(
            String pythonExe, String rawMaskPath, String instanceMapPath, String outputDir,
            double voxelX, double voxelY, double voxelZ,
            double toleranceUm, boolean toleranceInVoxels, double minBranchLength,
            boolean doOverlays, boolean doTables, boolean doCompMaps, boolean doCsv,
            Consumer<String> lineCallback, Consumer<Boolean> doneCallback) {
        this.pythonExe          = pythonExe;
        this.rawMaskPath        = rawMaskPath;
        this.instanceMapPath    = instanceMapPath;
        this.outputDir          = outputDir;
        this.voxelX             = voxelX;
        this.voxelY             = voxelY;
        this.voxelZ             = voxelZ;
        this.toleranceUm        = toleranceUm;
        this.toleranceInVoxels  = toleranceInVoxels;
        this.minBranchLength    = minBranchLength;
        this.doOverlays         = doOverlays;
        this.doTables           = doTables;
        this.doCompMaps         = doCompMaps;
        this.doCsv              = doCsv;
        this.lineCallback       = lineCallback;
        this.doneCallback       = doneCallback;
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
            publish("[CL] ERROR — could not prepare pipeline script: " + e.getMessage());
            throw e;
        }

        publish("[CL] Script: " + patchedScript.getAbsolutePath());
        publish("[CL] Python: " + pythonExe);

        ProcessBuilder pb = new ProcessBuilder(pythonExe, patchedScript.getAbsolutePath());
        pb.directory(patchedScript.getParentFile());
        pb.redirectErrorStream(true);
        pb.environment().put("PYTHONIOENCODING", "utf-8");
        pb.environment().put("PYTHONUTF8", "1");

        try {
            process = pb.start();
        } catch (Exception e) {
            publish("[CL] ERROR — could not launch Python: " + e.getMessage());
            publish("[CL]   Verify '" + pythonExe + "' is installed and on PATH.");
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
                lineCallback.accept("[CL] EXCEPTION: " + e.getClass().getSimpleName()
                        + " — " + e.getMessage());
        }
        if (patchedScript != null) patchedScript.deleteOnExit();
        if (doneCallback  != null) doneCallback.accept(exit == 0);
        if (exit != 0) IJ.log("[CL] Pipeline exited with code " + exit);
    }

    public void stopProcess() {
        if (process != null && process.isAlive()) process.destroyForcibly();
        cancel(true);
    }

    // ── Script preparation ────────────────────────────────────────────────────

    private File preparePatchedScript() throws IOException {
        String src;
        try (InputStream is = CenterlineRunner.class
                .getResourceAsStream("fiber_centerline_pipeline.py")) {
            if (is == null)
                throw new IOException(
                        "Bundled centerline script not found in jar. Re-build the plugin.");
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] block = new byte[4096];
            int n;
            while ((n = is.read(block)) != -1) buf.write(block, 0, n);
            src = buf.toString(StandardCharsets.UTF_8.name());
        }

        src = patch(src, "RAW_MASK_PATH",       "r\"" + esc(rawMaskPath)     + "\"");
        src = patch(src, "INSTANCE_MAP_PATH",    "r\"" + esc(instanceMapPath) + "\"");
        src = patch(src, "OUTPUT_DIR",           "r\"" + esc(outputDir)       + "\"");
        src = patch(src, "VOXEL_X",              String.valueOf(voxelX));
        src = patch(src, "VOXEL_Y",              String.valueOf(voxelY));
        src = patch(src, "VOXEL_Z",              String.valueOf(voxelZ));
        src = patch(src, "TOLERANCE_UM",         String.valueOf(toleranceUm));
        src = patch(src, "TOLERANCE_IN_VOXELS",  toleranceInVoxels ? "True" : "False");
        src = patch(src, "MIN_BRANCH_LENGTH",    String.valueOf(minBranchLength));
        src = patch(src, "DO_VISUAL_OVERLAYS",   doOverlays  ? "True" : "False");
        src = patch(src, "DO_GRAPH_TABLES",      doTables    ? "True" : "False");
        src = patch(src, "DO_COMPARISON_MAPS",   doCompMaps  ? "True" : "False");
        src = patch(src, "DO_CSV_EXPORT",        doCsv       ? "True" : "False");

        String ts  = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
        File   tmp = new File(System.getProperty("java.io.tmpdir"), "cl_run_" + ts + ".py");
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
