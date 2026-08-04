package sc.fiji.rogueFiber;

import ij.IJ;
import ij.ImagePlus;
import ij.WindowManager;
import ij.measure.ResultsTable;

import java.io.*;
import java.nio.charset.StandardCharsets;

/**
 * Loads CSV outputs and PNG plots from the pipeline output directory into Fiji.
 */
public class ResultsLoader {

    private final String outputDir;

    public ResultsLoader(String outputDir) {
        this.outputDir = outputDir;
    }

    public void load() {
        loadCsv("per_fiber_orientation_misalignment.csv", "Rogue Fiber — Per Fiber Results");
        loadCsv("summary_alignment_metrics.csv",          "Rogue Fiber — Summary");
        loadPng("misalignment_histogram.png");
        loadPng("cumulative_misalignment_distribution.png");
        loadPng("threshold_alignment_summary.png");
        IJ.run("Tile");
    }

    private void loadCsv(String filename, String title) {
        File csv = new File(outputDir, filename);
        if (!csv.exists()) {
            IJ.log("ResultsLoader: not found — " + csv.getAbsolutePath());
            return;
        }

        ResultsTable rt = new ResultsTable();
        String[] headers = null;

        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(csv), StandardCharsets.UTF_8))) {

            String line = br.readLine();
            if (line == null) return;
            headers = parseCsvLine(line);

            while ((line = br.readLine()) != null) {
                String[] vals = parseCsvLine(line);
                rt.incrementCounter();
                for (int i = 0; i < headers.length; i++) {
                    String val = i < vals.length ? vals[i] : "";
                    try {
                        rt.addValue(headers[i], Double.parseDouble(val));
                    } catch (NumberFormatException e) {
                        rt.addValue(headers[i], val);
                    }
                }
            }

        } catch (IOException e) {
            IJ.log("ResultsLoader error reading " + filename + ": " + e.getMessage());
            return;
        }

        rt.show(title);
    }

    private void loadPng(String filename) {
        File png = new File(outputDir, filename);
        if (!png.exists()) return;
        ImagePlus imp = IJ.openImage(png.getAbsolutePath());
        if (imp != null) imp.show();
    }

    private String[] parseCsvLine(String line) {
        // Simple CSV parser that handles quoted fields
        java.util.List<String> fields = new java.util.ArrayList<>();
        StringBuilder sb = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
            } else if (c == ',' && !inQuotes) {
                fields.add(sb.toString().trim());
                sb.setLength(0);
            } else {
                sb.append(c);
            }
        }
        fields.add(sb.toString().trim());
        return fields.toArray(new String[0]);
    }
}
