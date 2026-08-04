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
 * CapeCompareRunner — runs the bundled cape_rfq_compare.py.
 */
public class CapeCompareRunner extends SwingWorker<Integer, String> {

    private final String  pythonExe;
    private final String  knownRefDir;
    private final String  selfRefDir;
    private final String  misalignDir;   // optional; "" to skip
    private final String  outputDir;
    private final List<Double> thresholds;
    private final int     histBins;
    private final int     plotDpi;

    private final Consumer<String>  lineCallback;
    private final Consumer<Boolean> doneCallback;

    private Process process;
    private File    patchedScript;

    public CapeCompareRunner(
            String  pythonExe,
            String  knownRefDir,
            String  selfRefDir,
            String  misalignDir,
            String  outputDir,
            List<Double> thresholds,
            int     histBins,
            int     plotDpi,
            Consumer<String>  lineCallback,
            Consumer<Boolean> doneCallback) {

        this.pythonExe    = pythonExe;
        this.knownRefDir  = knownRefDir;
        this.selfRefDir   = selfRefDir;
        this.misalignDir  = misalignDir;
        this.outputDir    = outputDir;
        this.thresholds   = thresholds;
        this.histBins     = histBins;
        this.plotDpi      = plotDpi;
        this.lineCallback = lineCallback;
        this.doneCallback = doneCallback;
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
            publish("[COMPARE] ERROR -- could not prepare script: " + e.getMessage()); throw e;
        }
        publish("[COMPARE] Script: " + patchedScript.getAbsolutePath());

        ProcessBuilder pb = new ProcessBuilder(pythonExe, patchedScript.getAbsolutePath());
        pb.directory(patchedScript.getParentFile());
        pb.redirectErrorStream(true);
        pb.environment().put("PYTHONIOENCODING", "utf-8");
        pb.environment().put("PYTHONUTF8",       "1");
        try { process = pb.start(); }
        catch (Exception e) {
            publish("[COMPARE] ERROR -- could not launch Python: " + e.getMessage()); throw e;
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
                lineCallback.accept("[COMPARE] EXCEPTION: "
                        + e.getClass().getSimpleName() + " -- " + e.getMessage());
        }
        if (patchedScript != null) patchedScript.deleteOnExit();
        if (doneCallback  != null) doneCallback.accept(exit == 0);
        if (exit != 0) IJ.log("[COMPARE] Pipeline exited with code " + exit);
    }

    public void stopProcess() {
        if (process != null && process.isAlive()) process.destroyForcibly();
        cancel(true);
    }

    private File preparePatchedScript() throws IOException {
        String src;
        try (InputStream is = CapeCompareRunner.class
                .getResourceAsStream("cape_rfq_compare.py")) {
            if (is == null)
                throw new IOException("cape_rfq_compare.py not found in jar.");
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] block = new byte[4096]; int n;
            while ((n = is.read(block)) != -1) buf.write(block, 0, n);
            src = buf.toString(StandardCharsets.UTF_8.name());
        }

        src = patch(src, "KNOWN_REF_DIR",  "r\"" + esc(knownRefDir)  + "\"");
        src = patch(src, "SELF_REF_DIR",   "r\"" + esc(selfRefDir)   + "\"");
        src = patch(src, "MISALIGN_DIR",   "r\"" + esc(misalignDir)  + "\"");
        src = patch(src, "OUTPUT_DIR",     "r\"" + esc(outputDir)    + "\"");
        src = patch(src, "THRESHOLDS_DEG", buildThreshList());
        src = patch(src, "HIST_BINS",      String.valueOf(histBins));
        src = patch(src, "PLOT_DPI",       String.valueOf(plotDpi));

        String ts  = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
        File   tmp = new File(System.getProperty("java.io.tmpdir"),
                              "cape_compare_" + ts + ".py");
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
