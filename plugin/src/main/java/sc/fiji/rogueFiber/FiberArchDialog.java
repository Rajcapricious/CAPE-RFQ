package sc.fiji.rogueFiber;

import ij.IJ;
import ij.ImagePlus;
import ij.WindowManager;
import ij.io.FileInfo;
import ij.measure.Calibration;
import ij.process.ByteProcessor;
import ij.process.FloatProcessor;
import ij.process.ShortProcessor;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.*;
import java.nio.file.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;

/**
 * CAPE-RFQ: Fiber Architecture Quantification
 * Tab 1 — Known-Reference CAPE-RFQ
 * Tab 2 — Self-Referenced CAPE-RFQ
 * Tab 3 — Comparative Analysis
 */
public class FiberArchDialog extends JFrame {

    // ── Teak wood palette (golden-honey brown) ────────────────────────────────
    private static final Color C_HDR_BG      = new Color(0x8B, 0x63, 0x40); // teak header (golden-medium)
    private static final Color C_HDR_FG      = Color.WHITE;
    private static final Color C_HDR_SUB     = new Color(0xF0, 0xD8, 0xA8); // pale teak gold subtitle
    private static final Color C_NAV_BG      = new Color(0x00, 0x83, 0x8F); // teal nav buttons (= C_SUB_INACT)
    private static final Color C_NAV_HOV     = new Color(0x00, 0xAC, 0xC1); // light teal hover (= C_SUB_ACT)
    private static final Color C_SIDE_BG     = Color.WHITE;                  // clean white sidebar
    private static final Color C_PREV_BG     = new Color(0x0A, 0x0A, 0x0A); // near-black preview
    private static final Color C_PROG_BG     = Color.BLACK;                  // black slice/progress bar
    private static final Color C_LOG_BG      = Color.WHITE;                  // white log background
    private static final Color C_LOG_FG      = new Color(0x22, 0x22, 0x22); // dark text on white log
    private static final Color C_BTN_RUN     = new Color(0x00, 0x6E, 0x79); // teal run button
    private static final Color C_SEC_BOR     = new Color(0xC8, 0xA0, 0x60); // teak grain border
    private static final Color C_LBL         = new Color(0x6B, 0x4C, 0x2A); // dark teak labels
    private static final Color C_ACCENT      = Color.BLACK;                  // fallback active tab
    private static final Color C_TAB_INACT   = Color.BLACK;                  // fallback inactive tab

    // ── Per-algorithm top-level tab colours ──────────────────────────────────
    // active (brighter) / inactive (darker) pair for each of the 4 main tabs
    private static final Color[] TAB_ACT  = {
        new Color(0x15, 0x65, 0xC0),  // Known-Ref CAPE  — steel blue
        new Color(0x2E, 0x7D, 0x32),  // Self-Ref CAPE   — forest green
        new Color(0x6A, 0x1B, 0x9A),  // Centerline      — deep purple
        new Color(0x00, 0x83, 0x8F),  // Comparative     — dark cyan/teal
    };
    private static final Color[] TAB_INACT = {
        new Color(0x0D, 0x47, 0xA1),  // blue (darker)
        new Color(0x1B, 0x5E, 0x20),  // green (darker)
        new Color(0x4A, 0x14, 0x8C),  // purple (darker)
        new Color(0x00, 0x60, 0x64),  // cyan (darker)
    };
    // ── Result sub-tab colours (light teal) ──────────────────────────────────
    private static final Color C_SUB_ACT   = new Color(0x00, 0xAC, 0xC1); // light teal — selected
    private static final Color C_SUB_INACT = new Color(0x00, 0x83, 0x8F); // teal — unselected

    // ── Glasbey palette ───────────────────────────────────────────────────────
    private static final int[] GLASBEY = buildGlasbey();

    private static int[] buildGlasbey() {
        try {
            String lutsDir = IJ.getDirectory("luts");
            if (lutsDir != null) {
                File f = new File(lutsDir, "Glasbey_on_dark.lut");
                if (!f.exists()) f = new File(lutsDir, "glasbey_on_dark.lut");
                if (f.exists()) {
                    byte[] b = Files.readAllBytes(f.toPath());
                    if (b.length >= 768) {
                        int[] pal = new int[256];
                        for (int i = 0; i < 256; i++)
                            pal[i] = ((b[i] & 0xFF) << 16) | ((b[256 + i] & 0xFF) << 8) | (b[512 + i] & 0xFF);
                        return pal;
                    }
                }
            }
        } catch (Exception ignored) {}
        int[] pal = new int[256];
        pal[0] = 0x000000;
        for (int i = 1; i < 256; i++) {
            float h = (i * 0.618033988749895f) % 1.0f;
            float s = 0.60f + 0.30f * ((i * 7) % 9) / 9f;
            float v = 0.72f + 0.28f * ((i * 13) % 7) / 7f;
            pal[i] = Color.HSBtoRGB(h, s, v) & 0xFFFFFF;
        }
        return pal;
    }

    private static int glasbeyRGB(int label) {
        if (label == 0) return 0x000000;
        return GLASBEY[((label - 1) % 255) + 1];
    }

    // ── Shared fields ─────────────────────────────────────────────────────────
    private JTextField tfPythonExe;
    private JSpinner   spVoxelX, spVoxelY, spVoxelZ;

    // ── Mode 1 — Misalignment Analysis fields ─────────────────────────────────
    private JComboBox<String>         m1_cbOpenImages;
    private JTextArea                 m1_taImageInfo;
    private String                    m1_inputMapPath  = "";
    private JSpinner                  m1_spMinVoxels, m1_spMinAniso;
    private JCheckBox                 m1_cbDisableAniso;
    private JComboBox<String>         m1_cbWeightMode;
    private DefaultListModel<String>  m1_thresholdModel;
    private JTextField                m1_tfAddThresh;
    private JSpinner                  m1_spHistBins, m1_spPlotDpi;
    private JComboBox<String>         m1_cbAlgorithm;
    private JSpinner                  m1_spMinZSpan, m1_spMinPxPerSlice;
    private JSpinner                  m1_spStraightnessCutoff, m1_spOutlierSigma, m1_spSplineDegree;
    private JLabel                    m1_imgPreview;
    private JSlider                   m1_sliceSlider;
    private JLabel                    m1_sliceLabel;
    private JSlider                   m1_sideSliceSlider;
    private JLabel                    m1_sideSliceLabel;
    private boolean                   m1_sliderSync = false;
    private JLabel                    m1_progressLabel;
    private ImagePlus                 m1_currentImp;
    private JTextArea                 m1_runningLog;
    private PythonRunner              m1_activeRunner;
    private String                    m1_outputDir = "";

    // ── SA-RFQ v3 fields ──────────────────────────────────────────────────────
    private String            m1_probMapPath      = "";   // mandatory
    private String            m1_envelopePath     = "";   // optional
    private String            m1_coreMaskPath     = "";   // optional
    private String            m1_markersPath      = "";   // optional
    private JLabel            m1_lbProbMap, m1_lbEnvMask, m1_lbCoreMask, m1_lbMarkers;
    private JSpinner          m1_spProbCoreThr, m1_spProbEnvThr, m1_spFiberChannel;
    private JSpinner          m1_spMinEnvSupport, m1_spMinCoreSupport, m1_spNCoreMin;
    private JSpinner          m1_spMinMeanProb, m1_spMinBoundary, m1_spMaxJunctions;
    private JCheckBox         m1_cbIncludeFlagged;
    private JSpinner          m1_spMaxCentroidJump;
    private JSpinner          m1_spPrimaryThreshold;
    private JComboBox<String> m1_cbReferenceMode;
    private JSpinner          m1_spKnownVrefZ, m1_spKnownVrefY, m1_spKnownVrefX;
    private JSpinner          m1_spAlgoDisagreeThr;

    // Mode 1 result widgets
    private final Map<String, JLabel>        m1_imgLabels = new LinkedHashMap<>();
    private final Map<String, BufferedImage> m1_rawImages = new LinkedHashMap<>();
    private JTable    m1_dataTable, m1_dataTableCL;
    private JTable    m1_stage1Table;            // #12 Stage 1 reliability + confidence score
    private JTextArea m1_statsArea;
    private JTable    m1_orientSummaryTable;

    // ── Orientation summary metadata ──────────────────────────────────────────
    private static final java.util.LinkedHashMap<String, String[]> ORIENT_META;
    static {
        ORIENT_META = new java.util.LinkedHashMap<>();
        ORIENT_META.put("n_fibers",              new String[]{"Fiber count",          "Number of fibers with valid orientation"});
        ORIENT_META.put("alignment_index",       new String[]{"Alignment Index",      "Largest eigenvalue of orientation tensor (0.33=random, 1=perfectly aligned)"});
        ORIENT_META.put("dispersion_deg",        new String[]{"Dispersion (°)",       "Circular std-dev of out-of-plane angles"});
        ORIENT_META.put("entropy_bits",          new String[]{"Entropy (bits)",       "Shannon entropy of azimuthal angle histogram"});
        ORIENT_META.put("T_zz",                  new String[]{"Tensor T_zz",          "Orientation tensor component"});
        ORIENT_META.put("T_zy",                  new String[]{"Tensor T_zy",          "Orientation tensor component"});
        ORIENT_META.put("T_zx",                  new String[]{"Tensor T_zx",          "Orientation tensor component"});
        ORIENT_META.put("T_yy",                  new String[]{"Tensor T_yy",          "Orientation tensor component"});
        ORIENT_META.put("T_yx",                  new String[]{"Tensor T_yx",          "Orientation tensor component"});
        ORIENT_META.put("T_xx",                  new String[]{"Tensor T_xx",          "Orientation tensor component"});
        ORIENT_META.put("mean_azimuthal_deg",    new String[]{"Mean Azimuthal (°)",   "Mean azimuthal angle of fiber population"});
        ORIENT_META.put("std_azimuthal_deg",     new String[]{"Std Azimuthal (°)",    "Std-dev of azimuthal angles"});
        ORIENT_META.put("mean_polar_deg",        new String[]{"Mean Polar (°)",       "Mean polar angle from Z-axis"});
        ORIENT_META.put("std_polar_deg",         new String[]{"Std Polar (°)",        "Std-dev of polar angles"});
        ORIENT_META.put("mean_out_of_plane_deg", new String[]{"Mean Elevation (°)",   "Mean out-of-plane elevation angle"});
        ORIENT_META.put("std_out_of_plane_deg",  new String[]{"Std Elevation (°)",    "Std-dev of elevation angles"});
        ORIENT_META.put("mean_coherence",        new String[]{"Mean Coherence",       "Mean local orientation coherence (Algorithm B only)"});
        ORIENT_META.put("std_coherence",         new String[]{"Std Coherence",        "Std-dev of local orientation coherence"});
    }

    // ── Mode 2 — CAPE-RFQ fields ──────────────────────────────────────────────
    private String   m2_inputMapPath  = "";
    private String   m2_outputDir     = "";
    private JLabel   m2_lbInputMap, m2_lbOutputDir;
    // Instance map preview (same layout as PCA tab)
    private JLabel    m2_imgPreview;
    private JSlider   m2_sliceSlider2;
    private JLabel    m2_sliceLabel2;
    private JSlider   m2_sideSliceSlider;
    private JLabel    m2_sideSliceLabel;
    private boolean   m2_sliderSync = false;
    private ImagePlus m2_currentImp;
    private JSpinner m2_spVoxelX, m2_spVoxelY, m2_spVoxelZ;
    // Reference direction
    private JComboBox<String> m2_cbRefPreset;
    private JSpinner m2_spRefZ, m2_spRefY, m2_spRefX;
    // Parameters
    private JSpinner m2_spMinVoxels;
    private JSpinner m2_spMinProjLen;
    private JTextField m2_tfThresholds;
    private JCheckBox  m2_cbAdaptive;
    private JSpinner   m2_spAdaptiveK;
    private JSpinner   m2_spHistBins, m2_spPlotDpi;
    // UI
    private JTextArea m2_runningLog;
    private JLabel    m2_progressLabel;
    private JButton   m2_btnRun, m2_btnStop;
    private CapeRunner m2_activeRunner;
    // Results
    private final Map<String, JLabel>        m2_imgLabels = new LinkedHashMap<>();
    private final Map<String, BufferedImage> m2_rawImages = new LinkedHashMap<>();

    // ── Mode 3 — Self-Referenced CAPE-RFQ fields ─────────────────────────────
    private String            m3_inputMapPath  = "";
    private String            m3_outputDir     = "";
    private JLabel            m3_lbInputMap, m3_lbOutputDir;
    // Instance map preview (same layout as PCA tab)
    private JLabel            m3_imgPreview;
    private JSlider           m3_sliceSlider3;
    private JLabel            m3_sliceLabel3;
    private JSlider           m3_sideSliceSlider;
    private JLabel            m3_sideSliceLabel;
    private boolean           m3_sliderSync = false;
    private ImagePlus         m3_currentImp;
    private JSpinner          m3_spVoxelX, m3_spVoxelY, m3_spVoxelZ;
    private JSpinner          m3_spNCandidates, m3_spMaxIter, m3_spConvTol;
    private JSpinner          m3_spNSlabs, m3_spMinVoxPerSlab;
    private JComboBox<String> m3_cbRobustMethod;
    private JSpinner          m3_spMinVoxels, m3_spMinProjLen;
    private JTextField        m3_tfThresholds;
    private JCheckBox         m3_cbAdaptive;
    private JSpinner          m3_spAdaptiveK, m3_spHistBins, m3_spPlotDpi;
    private JTextArea         m3_runningLog;
    private JLabel            m3_progressLabel;
    private JButton           m3_btnRun, m3_btnStop;
    private CapeRunner        m3_activeRunner;
    private final Map<String, JLabel>        m3_imgLabels = new LinkedHashMap<>();
    private final Map<String, BufferedImage> m3_rawImages = new LinkedHashMap<>();

    // ── Mode 4 — Comparative Analysis fields ──────────────────────────────────
    private String   m4_knownRefDir  = "";
    private String   m4_selfRefDir   = "";
    private String   m4_misalignDir  = "";   // PCA/Centerline Misalignment output folder
    private String   m4_outputDir    = "";
    private JLabel   m4_lbKnownRef, m4_lbSelfRef, m4_lbMisalign, m4_lbOutputDir;
    private JTextField m4_tfThresholds;
    private JSpinner   m4_spHistBins, m4_spPlotDpi;
    private JTextArea  m4_runningLog;
    private JButton    m4_btnRun, m4_btnStop;
    private CapeCompareRunner m4_activeRunner;
    private final Map<String, JLabel>        m4_imgLabels = new LinkedHashMap<>();
    private final Map<String, BufferedImage> m4_rawImages = new LinkedHashMap<>();

    // ── Top-level layout controls ─────────────────────────────────────────────
    private JTabbedPane topTabs;
    private JButton     btnRun, btnStop, btnSave;
    private JButton     btnStage1, btnStage23, btnLoadPrev;
    private JLabel      statusBar;
    private boolean     stage1Done = false;           // becomes true after Stage 1 completes

    // ── Easy/Advanced mode ───────────────────────────────────────────────────
    private JCheckBox        cbEasyMode;
    private java.util.List<JButton> advNavBtns = new java.util.ArrayList<>();

    // ─────────────────────────────────────────────────────────────────────────

    public FiberArchDialog() {
        super("CAPE-RFQ: Fiber Architecture Quantification");
        initFields();
        buildUI();
        loadPrefs();
        // Mode 1 (Misalignment Analysis) removed — do not call m1_refreshDropdown() / m1_autoFill()
        // Default size: width −10%, height +10% from previous 1050×673
        final int DEF_W = 945;   // 1050 × 0.90
        final int DEF_H = 740;   // 673  × 1.10

        setMinimumSize(new Dimension(790, 620));   // scaled proportionally
        setPreferredSize(new Dimension(DEF_W, DEF_H));
        pack();

        // Cap to 82% of screen width / 90% of screen height
        Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
        int w = Math.min(DEF_W, (int)(screen.width  * 0.82));
        int h = Math.min(DEF_H, (int)(screen.height * 0.90));
        setSize(w, h);
        setLocationRelativeTo(null);
    }

    // ── Field initializer (must run before buildUI) ───────────────────────────

    private void initFields() {
        tfPythonExe = new JTextField("python", 24);
        tfPythonExe.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(C_SEC_BOR),
                BorderFactory.createEmptyBorder(2, 4, 2, 4)));

        spVoxelX = dblSpinner(1.895, 0.001, 9999.0, 0.001);
        spVoxelY = dblSpinner(1.895, 0.001, 9999.0, 0.001);
        spVoxelZ = dblSpinner(1.895, 0.001, 9999.0, 0.001);

        // Mode 1
        m1_cbOpenImages    = new JComboBox<>();
        m1_cbOpenImages.addActionListener(e -> m1_onImageSelected());
        m1_taImageInfo     = infoArea();
        m1_spMinVoxels     = intSpinner(200,  1, 10_000_000, 1);
        m1_spMinAniso      = dblSpinner(2.0,  0.1, 999.0, 0.1);
        m1_cbDisableAniso  = new JCheckBox("Disable anisotropy filter");
        m1_cbDisableAniso.setOpaque(false);
        m1_cbDisableAniso.addActionListener(e -> m1_spMinAniso.setEnabled(!m1_cbDisableAniso.isSelected()));
        m1_cbWeightMode    = new JComboBox<>(new String[]{"length","voxels","none"});
        m1_thresholdModel  = new DefaultListModel<>();
        m1_tfAddThresh     = new JTextField(5);
        m1_spHistBins      = intSpinner(60,  1, 1000, 1);
        m1_spPlotDpi       = intSpinner(150, 72, 600, 10);
        m1_cbAlgorithm     = new JComboBox<>(new String[]{"BOTH","PCA","CENTERLINE"});
        m1_spMinZSpan           = intSpinner(10,  1, 10000, 1);
        m1_spMinPxPerSlice      = intSpinner(5,   1, 10000, 1);
        m1_spStraightnessCutoff = dblSpinner(0.95, 0.0, 1.0, 0.01);
        m1_spOutlierSigma       = dblSpinner(3.0,  0.5, 10.0, 0.5);
        m1_spSplineDegree       = intSpinner(3,    1, 5, 1);

        // Mode 2 — CAPE-RFQ (Known-Ref)
        m2_imgPreview   = new JLabel("<html><center><br><b>Known-Ref CAPE-RFQ</b><br><br>Select an image via Input Files<br>to preview it here.</center></html>", SwingConstants.CENTER);
        m2_sliceSlider2 = new JSlider(1, 1, 1);
        m2_sliceLabel2  = new JLabel("  Slice: 1 / 1  ");
        m2_lbInputMap   = new JLabel("<html><i>not selected</i></html>");
        m2_lbOutputDir  = new JLabel("<html><i>not selected</i></html>");
        m2_spVoxelX     = dblSpinner(1.895, 0.001, 9999, 0.001);
        m2_spVoxelY     = dblSpinner(1.895, 0.001, 9999, 0.001);
        m2_spVoxelZ     = dblSpinner(1.895, 0.001, 9999, 0.001);
        m2_cbRefPreset  = new JComboBox<>(new String[]{
            "Z-axis (fibers along Z)",
            "Y-axis (fibers along Y)",
            "X-axis (fibers along X)",
            "Custom vector"});
        m2_spRefZ       = dblSpinner(1.0, -1.0, 1.0, 0.1);
        m2_spRefY       = dblSpinner(0.0, -1.0, 1.0, 0.1);
        m2_spRefX       = dblSpinner(0.0, -1.0, 1.0, 0.1);
        m2_spMinVoxels  = intSpinner(200,  1, 1_000_000, 10);
        m2_spMinProjLen = dblSpinner(5.0, 0.0, 9999, 0.5);
        m2_tfThresholds = new JTextField("5,10,15,20", 14);
        m2_cbAdaptive   = new JCheckBox("Use adaptive threshold  (median + k × MAD)");
        m2_cbAdaptive.setSelected(true); m2_cbAdaptive.setOpaque(false);
        m2_spAdaptiveK  = dblSpinner(1.5, 0.1, 10.0, 0.1);
        m2_spHistBins   = intSpinner(60,  10, 500, 10);
        m2_spPlotDpi    = intSpinner(200, 72, 600, 25);

        // Mode 3 — Self-Referenced CAPE-RFQ
        m3_imgPreview   = new JLabel("<html><center><br><b>Self-Ref CAPE-RFQ</b><br><br>Select an image via Input Files<br>to preview it here.</center></html>", SwingConstants.CENTER);
        m3_sliceSlider3 = new JSlider(1, 1, 1);
        m3_sliceLabel3  = new JLabel("  Slice: 1 / 1  ");
        m3_lbInputMap      = new JLabel("<html><i>not selected</i></html>");
        m3_lbInputMap.setForeground(new Color(0xAA0000));
        m3_lbOutputDir     = new JLabel("<html><i>not selected</i></html>");
        m3_spVoxelX        = dblSpinner(1.895, 0.001, 9999, 0.001);
        m3_spVoxelY        = dblSpinner(1.895, 0.001, 9999, 0.001);
        m3_spVoxelZ        = dblSpinner(1.895, 0.001, 9999, 0.001);
        m3_spNCandidates   = intSpinner(300,  10, 2000, 50);
        m3_spMaxIter       = intSpinner(5,    1,   20,   1);
        m3_spConvTol       = dblSpinner(0.5,  0.01, 5.0, 0.1);
        m3_spNSlabs        = intSpinner(10,   2, 50, 1);
        m3_spMinVoxPerSlab = intSpinner(5,    1, 50, 1);
        m3_cbRobustMethod  = new JComboBox<>(new String[]{"median","mean","trimmed"});
        m3_spMinVoxels     = intSpinner(200,  1, 1_000_000, 10);
        m3_spMinProjLen    = dblSpinner(5.0,  0.0, 9999, 0.5);
        m3_tfThresholds    = new JTextField("5,10,15,20", 14);
        m3_cbAdaptive      = new JCheckBox("Use adaptive threshold  (median + k × MAD)");
        m3_cbAdaptive.setSelected(true); m3_cbAdaptive.setOpaque(false);
        m3_spAdaptiveK     = dblSpinner(1.5,  0.1, 10.0, 0.1);
        m3_spHistBins      = intSpinner(60,   10, 500, 10);
        m3_spPlotDpi       = intSpinner(200,  72, 600, 25);

        // Mode 4 — Comparative Analysis
        m4_lbKnownRef  = new JLabel("<html><i>not set — run Known-Ref first</i></html>");
        m4_lbSelfRef   = new JLabel("<html><i>not set — run Self-Ref first</i></html>");
        m4_lbMisalign  = new JLabel("<html><i>not set — run Misalignment tab first</i></html>");
        m4_lbOutputDir = new JLabel("<html><i>not selected</i></html>");
        m4_tfThresholds = new JTextField("5,10,15,20", 14);
        m4_spHistBins   = intSpinner(60,  10, 500, 10);
        m4_spPlotDpi    = intSpinner(200, 72, 600, 25);

        // Preset listener: update ref spinners when preset changes
        m2_cbRefPreset.addActionListener(e -> {
            String sel = (String) m2_cbRefPreset.getSelectedItem();
            if (sel == null) return;
            if (sel.startsWith("Z")) { m2_spRefZ.setValue(1.0); m2_spRefY.setValue(0.0); m2_spRefX.setValue(0.0); }
            else if (sel.startsWith("Y")) { m2_spRefZ.setValue(0.0); m2_spRefY.setValue(1.0); m2_spRefX.setValue(0.0); }
            else if (sel.startsWith("X")) { m2_spRefZ.setValue(0.0); m2_spRefY.setValue(0.0); m2_spRefX.setValue(1.0); }
        });

        // SA-RFQ v3 widgets
        m1_lbProbMap          = new JLabel("<html><i>not selected</i></html>");
        m1_lbProbMap.setForeground(new Color(0xAA0000));  // red = mandatory
        m1_lbEnvMask          = new JLabel("<html><i>auto-compute from P_f</i></html>");
        m1_lbEnvMask.setForeground(new Color(0x555555));
        m1_lbCoreMask         = new JLabel("<html><i>auto-compute from P_f</i></html>");
        m1_lbCoreMask.setForeground(new Color(0x555555));
        m1_lbMarkers          = new JLabel("<html><i>auto-generate from M_core</i></html>");
        m1_lbMarkers.setForeground(new Color(0x555555));
        m1_spProbCoreThr      = dblSpinner(0.80, 0.0, 1.0, 0.05);
        m1_spProbEnvThr       = dblSpinner(0.35, 0.0, 1.0, 0.05);
        m1_spFiberChannel     = intSpinner(-1, -1, 9, 1);  // -1 = auto-detect
        m1_spMinEnvSupport    = dblSpinner(0.95, 0.0, 1.0, 0.05);
        m1_spMinCoreSupport   = dblSpinner(0.10, 0.0, 1.0, 0.01);
        m1_spNCoreMin         = intSpinner(10,   0, 100000, 5);
        m1_spMinMeanProb      = dblSpinner(0.50, 0.0, 1.0, 0.05);
        m1_spMinBoundary      = dblSpinner(2.0,  0.0, 100.0, 0.5);
        m1_spMaxJunctions     = intSpinner(1,    0, 100, 1);
        m1_cbIncludeFlagged   = new JCheckBox("Include seed-flagged labels in analysis");
        m1_cbIncludeFlagged.setSelected(true); m1_cbIncludeFlagged.setOpaque(false);
        m1_spMaxCentroidJump  = dblSpinner(0.0,  0.0, 9999.0, 1.0);
        m1_spPrimaryThreshold = intSpinner(15,   1, 90, 1);
        m1_cbReferenceMode    = new JComboBox<>(new String[]{"data_driven","known","both"});
        m1_spKnownVrefZ       = dblSpinner(0.0, -1.0, 1.0, 0.1);
        m1_spKnownVrefY       = dblSpinner(0.0, -1.0, 1.0, 0.1);
        m1_spKnownVrefX       = dblSpinner(1.0, -1.0, 1.0, 0.1);
        m1_spAlgoDisagreeThr  = dblSpinner(10.0, 0.0, 90.0, 1.0);

        // Mode 1 slice slider initialised here so m1_buildSidebar() can reference it
        m1_sliceSlider     = new JSlider(1, 1, 1);
        m1_sliceLabel      = new JLabel("  Slice: 1 / 1  ");
        // Sidebar slice controls for all 3 algorithm tabs
        m1_sideSliceSlider = new JSlider(1, 1, 1);
        m1_sideSliceLabel  = new JLabel("  1/1  ");
        m2_sideSliceSlider = new JSlider(1, 1, 1);
        m2_sideSliceLabel  = new JLabel("  1/1  ");
        m3_sideSliceSlider = new JSlider(1, 1, 1);
        m3_sideSliceLabel  = new JLabel("  1/1  ");
    }

    // ── Top-level layout ──────────────────────────────────────────────────────

    private void buildUI() {
        setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        setLayout(new BorderLayout());
        JPanel northStack = new JPanel(new BorderLayout());
        northStack.add(buildHeader(),  BorderLayout.NORTH);
        northStack.add(buildToolbar(), BorderLayout.SOUTH);
        add(northStack,       BorderLayout.NORTH);
        add(buildMainTabs(),  BorderLayout.CENTER);
        add(buildBottomBar(), BorderLayout.SOUTH);
    }

    private JPanel buildHeader() {
        JPanel hdr = new JPanel(new GridLayout(2, 1, 0, 2));
        hdr.setBackground(Color.WHITE);
        hdr.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(0xDD, 0xDD, 0xDD)),
            BorderFactory.createEmptyBorder(8, 20, 8, 20)));

        JLabel title = new JLabel("CAPE-RFQ: Fiber Architecture Quantification", SwingConstants.CENTER);
        title.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 22));
        title.setForeground(new Color(0x3E, 0x1C, 0x00));  // dark brown on white

        JLabel sub = new JLabel(
                "3D Fiber Misalignment  •  Orientation Analysis  •  Rogue Fiber Quantification  •  Clemson University",
                SwingConstants.CENTER);
        sub.setFont(new Font(Font.SANS_SERIF, Font.ITALIC, 12));
        sub.setForeground(C_LBL);  // dark teak on white

        hdr.add(title); hdr.add(sub);
        return hdr;
    }

    private JTabbedPane buildMainTabs() {
        topTabs = new JTabbedPane(JTabbedPane.TOP);
        topTabs.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
        topTabs.addTab("  Known-Ref CAPE-RFQ  ",  buildMode2Tab());    // Tab 0
        topTabs.addTab("  Self-Ref CAPE-RFQ   ",  buildSelfRefTab());  // Tab 1
        topTabs.addTab("  Centerline  ",            buildMode1Tab());    // Tab 2 — Centerline only
        topTabs.addTab("  Comparative Analysis",  buildCompareTab());  // Tab 3
        colorTopTabs();
        topTabs.addChangeListener(e -> { colorTopTabs(); updateRunBtn(); });
        return topTabs;
    }

    private void colorTopTabs() {
        for (int i = 0; i < topTabs.getTabCount(); i++) {
            boolean sel = (topTabs.getSelectedIndex() == i);
            // Same teal palette as result sub-tabs for visual unity
            topTabs.setBackgroundAt(i, sel ? C_SUB_ACT : C_SUB_INACT);
            topTabs.setForegroundAt(i, Color.WHITE);
        }
    }

    private void colorSubTabs(JTabbedPane tabs) {
        for (int i = 0; i < tabs.getTabCount(); i++) {
            boolean sel = (tabs.getSelectedIndex() == i);
            tabs.setBackgroundAt(i, sel ? C_SUB_ACT : C_SUB_INACT);
            tabs.setForegroundAt(i, Color.WHITE);
        }
    }

    private void updateRunBtn() {
        // All run buttons are inside their respective tab sidebars — always enabled
        // Bottom bar buttons are hidden / not applicable in CAPE-RFQ only mode
        if (btnRun != null)    btnRun.setEnabled(false);
        if (btnStage1 != null) btnStage1.setEnabled(false);
        if (btnStage23 != null) btnStage23.setEnabled(false);
    }

    private void applyEasyAdvancedMode() {
        boolean adv = !cbEasyMode.isSelected();  // easy=true → hide advanced
        for (JButton b : advNavBtns) {
            b.setVisible(adv);
        }
        revalidate(); repaint();
    }

    // ════════════════════════════════════════════════════════════════════════
    //  MODE 1 — Misalignment Analysis Tab
    // ════════════════════════════════════════════════════════════════════════

    private JPanel buildMode1Tab() {
        // Consistent layout: sidebar on left, results panel on right (same as CAPE tabs)
        JPanel root = new JPanel(new BorderLayout());

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,
                m1_buildSidebar(), m1_buildInlineResultsPanel());
        split.setDividerLocation(175);
        split.setDividerSize(4);
        split.setResizeWeight(0.0);

        root.add(split,              BorderLayout.CENTER);
        root.add(m1_buildLogPanel(), BorderLayout.SOUTH);
        return root;
    }

    /**
     * Right panel for the PCA Misalignment tab.
     *
     * Tab 0  — "Instance Map"  : shows the label-map slice viewer (default view).
     * Tabs 1+ — result types   : populated after running, selected on click.
     *
     * The user sees the instance map by default.  Clicking any result tab
     * replaces the view with that result.  Clicking "Instance Map" returns
     * to the preview.
     */
    private JPanel m1_buildInlineResultsPanel() {
        JTabbedPane tabs = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.WRAP_TAB_LAYOUT);
        tabs.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 10));  // compact font so all 17 tabs fit in 2 rows

        // ── Tab 0: Instance Map preview (default) ──────────────────────────
        tabs.addTab("Instance Map", m1_buildPreviewPanel());

        // ── Centerline misalignment result tabs ─────────────────────────────
        tabs.addTab("Histogram",   m1_buildImgPanel("hist_cl"));
        tabs.addTab("CDF",         m1_buildImgPanel("cdf_cl"));
        tabs.addTab("Thresh.Bar",  m1_buildImgPanel("bar_cl"));
        tabs.addTab("Straight.",   m1_buildImgPanel("hist_straightness"));
        tabs.addTab("Waviness",    m1_buildImgPanel("hist_waviness"));
        tabs.addTab("Spatial",     m1_buildImgPanel("spatial_map"));
        tabs.addTab("3D Map",      m1_build3DFiberPanel());
        // ── Orientation result tabs ─────────────────────────────────────────
        tabs.addTab("Azimuthal",   m1_buildImgPanel("hist_azimuthal"));
        tabs.addTab("Polar",       m1_buildImgPanel("hist_polar"));
        tabs.addTab("Elevation",   m1_buildImgPanel("hist_elev"));
        tabs.addTab("Coherence",   m1_buildImgPanel("hist_coherence"));
        tabs.addTab("Rose",        m1_buildImgPanel("rose_plot"));
        tabs.addTab("Tensor",      m1_buildImgPanel("orient_tensor"));
        // ── Table / summary tabs ────────────────────────────────────────────
        tabs.addTab("Data",        m1_buildDataTablePanel());
        tabs.addTab("Stats",       m1_buildStatsPanel());
        tabs.addTab("Summary",     m1_buildOrientSummaryPanel());

        // "Instance Map" tab is visually distinct
        tabs.setBackgroundAt(0, C_HDR_BG);
        tabs.setForegroundAt(0, Color.WHITE);
        tabs.setToolTipTextAt(0, "Shows the loaded label-map slice preview.");

        tabs.addChangeListener(e -> {
            colorSubTabs(tabs);
            tabs.setBackgroundAt(0, C_SUB_ACT); tabs.setForegroundAt(0, Color.WHITE);
            // Rescale the newly visible tab's image (dimensions were 0 when initially loaded)
            SwingUtilities.invokeLater(() -> new java.util.ArrayList<>(m1_rawImages.keySet()).forEach(this::m1_rescalePlot));
        });

        // Default: show the instance map
        tabs.setSelectedIndex(0);

        JPanel root = new JPanel(new BorderLayout());
        root.add(tabs, BorderLayout.CENTER);
        return root;
    }

    private JPanel m1_buildSidebar() {
        JPanel p = new JPanel(new BorderLayout());
        p.setBackground(C_SIDE_BG);
        p.setPreferredSize(new Dimension(175, 0));

        JLabel title = new JLabel("  Centerline", SwingConstants.LEFT);
        title.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
        title.setForeground(Color.WHITE);
        title.setBackground(Color.BLACK);
        title.setOpaque(true);
        title.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));

        JPanel nav = new JPanel();
        nav.setLayout(new BoxLayout(nav, BoxLayout.Y_AXIS));
        nav.setBackground(C_SIDE_BG);
        nav.setBorder(BorderFactory.createEmptyBorder(10, 8, 8, 8));

        // Easy/Advanced toggle
        cbEasyMode = new JCheckBox("Easy Mode");
        cbEasyMode.setSelected(true);
        cbEasyMode.setOpaque(false);
        cbEasyMode.setForeground(C_LBL);
        cbEasyMode.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 10));
        cbEasyMode.setAlignmentX(Component.LEFT_ALIGNMENT);
        cbEasyMode.setToolTipText("Uncheck to show advanced reliability & reference settings.");
        cbEasyMode.addActionListener(e -> applyEasyAdvancedMode());
        JPanel modeRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        modeRow.setOpaque(false); modeRow.add(cbEasyMode); nav.add(modeRow);
        nav.add(Box.createVerticalStrut(6));
        nav.add(new JSeparator()); nav.add(Box.createVerticalStrut(6));

        nav.add(navBtn("Input Files",                      () -> m1_showInputDialog()));
        nav.add(Box.createVerticalStrut(8));
        nav.add(navBtn("Image Parameters\n& Voxel Size",  () -> m1_showImageParamsDialog()));
        nav.add(Box.createVerticalStrut(8));
        nav.add(navBtn("Filtering",                        () -> m1_showFilteringDialog()));
        nav.add(Box.createVerticalStrut(8));
        nav.add(navBtn("Classification\nThreshold (deg)", () -> m1_showThresholdDialog()));

        // Run/Stop buttons in sidebar — same pattern as CAPE tabs
        nav.add(Box.createVerticalStrut(16));
        nav.add(new JSeparator()); nav.add(Box.createVerticalStrut(8));
        JButton sideRun  = new JButton("  Run  ");
        JButton sideStop = new JButton("Stop");
        sideRun.setBackground(C_BTN_RUN); sideRun.setForeground(Color.WHITE);
        sideRun.setOpaque(true); sideRun.setFocusPainted(false);
        sideRun.setFont(sideRun.getFont().deriveFont(Font.BOLD, 11f));
        sideStop.setEnabled(false);
        sideRun.setMaximumSize(new Dimension(Integer.MAX_VALUE, 32));
        sideStop.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
        sideRun.setAlignmentX(Component.CENTER_ALIGNMENT);
        sideStop.setAlignmentX(Component.CENTER_ALIGNMENT);
        sideRun.addActionListener(e -> m1_runFullPipeline());
        sideStop.addActionListener(e -> m1_onStop());
        // Link side buttons to existing bottom-bar state
        sideRun.addPropertyChangeListener("enabled", evt ->
            sideStop.setEnabled(!sideRun.isEnabled()));
        nav.add(sideRun); nav.add(Box.createVerticalStrut(4)); nav.add(sideStop);

        m1_progressLabel = new JLabel("  Ready.", SwingConstants.LEFT);
        m1_progressLabel.setForeground(C_LBL);
        m1_progressLabel.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));
        m1_progressLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        nav.add(Box.createVerticalStrut(6)); nav.add(m1_progressLabel);

        // ── Slice Navigation ──────────────────────────────────────────────────
        nav.add(Box.createVerticalStrut(8));
        nav.add(new JSeparator()); nav.add(Box.createVerticalStrut(4));
        JLabel m1SliceHdr = new JLabel("  Slice Navigation", SwingConstants.LEFT);
        m1SliceHdr.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 9));
        m1SliceHdr.setForeground(C_LBL); m1SliceHdr.setAlignmentX(Component.LEFT_ALIGNMENT);
        m1_sideSliceLabel.setForeground(C_LBL);
        m1_sideSliceLabel.setFont(new Font(Font.MONOSPACED, Font.BOLD, 9));
        m1_sideSliceLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        m1_sideSliceSlider.setBackground(C_SIDE_BG);
        m1_sideSliceSlider.setPaintTicks(false); m1_sideSliceSlider.setPaintLabels(false);
        m1_sideSliceSlider.setMaximumSize(new Dimension(Integer.MAX_VALUE, 16));
        m1_sideSliceSlider.setAlignmentX(Component.LEFT_ALIGNMENT);
        nav.add(m1SliceHdr); nav.add(m1_sideSliceLabel);
        nav.add(Box.createVerticalStrut(2)); nav.add(m1_sideSliceSlider);
        m1_sideSliceSlider.addChangeListener(e -> {
            if (m1_sliderSync) return;
            m1_sliderSync = true;
            int v = m1_sideSliceSlider.getValue();
            m1_sideSliceLabel.setText("  " + v + " / " + m1_sideSliceSlider.getMaximum() + "  ");
            m1_sliceSlider.setValue(v);
            m1_sliderSync = false;
        });

        p.add(title, BorderLayout.NORTH);
        p.add(nav,   BorderLayout.CENTER);
        return p;
    }

    private JPanel m1_buildPreviewPanel() {
        m1_imgPreview = new JLabel(
                "<html><center>Select an image via<br><b>Input Files</b><br>"
                + "to preview the label map here.</center></html>",
                SwingConstants.CENTER);
        m1_imgPreview.setForeground(C_HDR_SUB);
        m1_imgPreview.setBackground(C_PREV_BG);
        m1_imgPreview.setOpaque(true);

        // m1_sliceSlider and m1_sliceLabel created in initFields() so sidebar can reference them
        m1_sliceSlider.setBackground(C_PROG_BG);
        m1_sliceSlider.setPaintTicks(false);
        m1_sliceSlider.setPaintLabels(false);
        m1_sliceSlider.setSnapToTicks(true);
        m1_sliceSlider.addChangeListener(e -> m1_updatePreview());

        m1_sliceLabel.setForeground(Color.WHITE);
        m1_sliceLabel.setFont(new Font(Font.MONOSPACED, Font.BOLD, 11));

        JPanel sliderRow = new JPanel(new BorderLayout(6, 0));
        sliderRow.setBackground(C_PROG_BG);
        sliderRow.setBorder(BorderFactory.createEmptyBorder(2, 8, 4, 8));
        sliderRow.add(m1_sliceLabel,  BorderLayout.WEST);
        sliderRow.add(m1_sliceSlider, BorderLayout.CENTER);

        // m1_progressLabel is initialised in m1_buildSidebar() which runs first.
        // Here we just apply additional style for the preview panel's bottom bar.
        if (m1_progressLabel == null) {
            m1_progressLabel = new JLabel("  Ready.", SwingConstants.LEFT);
            m1_progressLabel.setForeground(C_LBL);
        }
        m1_progressLabel.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        m1_progressLabel.setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 8));

        JScrollPane scroll = new JScrollPane(m1_imgPreview,
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(null);
        scroll.getViewport().setBackground(C_PREV_BG);
        scroll.getViewport().addComponentListener(new java.awt.event.ComponentAdapter() {
            public void componentResized(java.awt.event.ComponentEvent e) { m1_updatePreview(); }
        });

        JPanel bottom = new JPanel(new GridLayout(2, 1));
        bottom.setBackground(C_PROG_BG);
        bottom.add(sliderRow);
        bottom.add(m1_progressLabel);

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(C_PREV_BG);
        root.add(scroll, BorderLayout.CENTER);
        root.add(bottom, BorderLayout.SOUTH);
        return root;
    }

    private JPanel m1_buildLogPanel() {
        m1_runningLog = new JTextArea();
        m1_runningLog.setEditable(false);
        m1_runningLog.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        m1_runningLog.setBackground(C_LOG_BG);
        m1_runningLog.setForeground(C_LOG_FG);
        m1_runningLog.setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 10));
        m1_runningLog.setText("Pipeline output will appear here when running...\n");
        return buildLogPanel(m1_runningLog);
    }

    // ── Mode 1 settings dialogs ───────────────────────────────────────────────

    /**
     * Shows a popup menu listing every currently open Fiji image.
     * Appears directly below the trigger button.
     * When the user picks one, its on-disk path is sent to onPath.
     * Also updates the image-info text area and voxel spinners.
     */
    private void useSelectedPopup(JButton trigger, JDialog parent,
                                  java.util.function.Consumer<String> onPath) {
        String[] titles = WindowManager.getImageTitles();
        if (titles == null || titles.length == 0) {
            JOptionPane.showMessageDialog(parent,
                "No images are currently open in Fiji.\n"
                + "Open your image in Fiji first, then click this button.",
                "No Open Images", JOptionPane.WARNING_MESSAGE);
            return;
        }
        JPopupMenu popup = new JPopupMenu("Select open image");
        for (String title : titles) {
            JMenuItem item = new JMenuItem(title);
            item.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
            item.addActionListener(e -> {
                ImagePlus imp = WindowManager.getImage(title);
                if (imp == null) return;
                FileInfo fi = imp.getOriginalFileInfo();
                if (fi == null || fi.fileName == null) {
                    JOptionPane.showMessageDialog(parent,
                        "'" + title + "' has no file path on disk.\n"
                        + "Save it first (File > Save As), then try again.",
                        "No File Path", JOptionPane.WARNING_MESSAGE);
                    return;
                }
                onPath.accept(fi.directory + fi.fileName);
                // Show image info and auto-fill calibration
                m1_taImageInfo.setText(buildImageInfoText(imp));
                importCalibrationIntoSpinners(imp);
            });
            popup.add(item);
        }
        // Show popup directly below the button that was clicked
        popup.show(trigger, 0, trigger.getHeight());
    }

    private void m1_showInputDialog() {
        JDialog d = popupDialog("Input Files — Centerline Misalignment");
        JPanel p = formPanel();

        // ── Tip banner ────────────────────────────────────────────────────────
        JTextArea tip = new JTextArea(
            "Tip: Click [Use Selected ▼] to pick from all currently open Fiji images.\n"
            + "Only the instance label map is required — no probability map needed.");
        tip.setEditable(false);
        tip.setFont(new Font(Font.SANS_SERIF, Font.ITALIC, 11));
        tip.setBackground(new Color(0xFF, 0xF5, 0xE6));
        tip.setForeground(new Color(0x6B, 0x4C, 0x2A));
        tip.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(C_SEC_BOR),
            BorderFactory.createEmptyBorder(5, 8, 5, 8)));
        tip.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.add(tip); p.add(Box.createVerticalStrut(8)); sep(p);
        p.add(Box.createVerticalStrut(8));

        // ── Image info area ───────────────────────────────────────────────────
        JScrollPane infoSc = new JScrollPane(m1_taImageInfo);
        infoSc.setPreferredSize(new Dimension(580, 55));
        infoSc.setBorder(BorderFactory.createLineBorder(C_SEC_BOR));

        // ══ MANDATORY — Instance Label Map ════════════════════════════════════
        JLabel secLbl = sectionLabel("MANDATORY — Instance Label Map  (uint16 ZYX TIFF)");
        secLbl.setForeground(new Color(0xB71C1C));
        p.add(secLbl); p.add(Box.createVerticalStrut(4));
        p.add(new JLabel("Instance Label Map:"));
        JLabel pathDisp = pathLabel(m1_inputMapPath.isEmpty()
            ? "not selected" : m1_inputMapPath);
        JButton btnBrowseLbl = blueBtn("Browse...");
        JButton btnUseLbl    = blueBtn("Use Selected ▼");
        JButton btnClrLbl    = new JButton("Clear");
        btnBrowseLbl.addActionListener(e -> {
            JFileChooser fc = tiffFC(d, m1_inputMapPath); if (fc == null) return;
            m1_inputMapPath = fc.getSelectedFile().getAbsolutePath();
            pathDisp.setText(fc.getSelectedFile().getName());
            m1_loadImageFromFile(m1_inputMapPath);
        });
        btnUseLbl.addActionListener(e -> useSelectedPopup(btnUseLbl, d, path -> {
            m1_inputMapPath = path;
            pathDisp.setText(new File(path).getName());
            ImagePlus imp = null;
            for (String t : WindowManager.getImageTitles()) {
                ImagePlus im2 = WindowManager.getImage(t);
                if (im2 != null) {
                    FileInfo fi2 = im2.getOriginalFileInfo();
                    if (fi2 != null && fi2.fileName != null
                            && (fi2.directory + fi2.fileName).equals(path)) {
                        imp = im2; break;
                    }
                }
            }
            if (imp != null) m1_populateFrom(imp);
        }));
        btnClrLbl.addActionListener(e -> {
            m1_inputMapPath = "";
            pathDisp.setText("not selected");
            m1_currentImp = null;
            m1_taImageInfo.setText("No label map selected.");
        });
        JPanel lblRow = hrow();
        lblRow.add(btnBrowseLbl); lblRow.add(Box.createHorizontalStrut(4));
        lblRow.add(btnUseLbl);    lblRow.add(Box.createHorizontalStrut(4));
        lblRow.add(btnClrLbl);    lblRow.add(Box.createHorizontalStrut(10));
        lblRow.add(pathDisp);
        p.add(lblRow);
        p.add(Box.createVerticalStrut(6));
        p.add(infoSc);
        p.add(Box.createVerticalStrut(10)); sep(p); p.add(Box.createVerticalStrut(8));

        // ── Python executable ─────────────────────────────────────────────────
        p.add(sectionLabel("Python Executable"));
        p.add(Box.createVerticalStrut(4));
        p.add(pyExeRow(d));
        p.add(Box.createVerticalStrut(12));
        JButton ok = blueBtn("OK"); ok.addActionListener(e -> d.dispose());
        JPanel btnRow = hrow(); btnRow.add(ok); p.add(btnRow);

        d.add(new JScrollPane(p)); d.pack();
        d.setSize(Math.max(d.getWidth(), 580), Math.min(d.getHeight(), 500));
        d.setLocationRelativeTo(this); d.setVisible(true);
    }

    /**
     * Open a TIFF file chooser starting at the given path.
     * Returns null if the user cancels.
     */
    private JFileChooser tiffFC(JDialog parent, String startPath) {
        File start = (startPath == null || startPath.isEmpty())
            ? new File(System.getProperty("user.home"))
            : new File(startPath).getParentFile();
        JFileChooser fc = new JFileChooser(start);
        fc.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter(
            "TIFF files (*.tif, *.tiff)", "tif", "tiff"));
        return (fc.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION) ? fc : null;
    }

    /**
     * Get the on-disk path of the image currently selected in the open-images
     * dropdown.  Shows an error dialog and returns null if nothing is selected
     * or if the image has no associated file.
     */
    private String pathFromDropdown(JDialog parent) {
        String title = (String) m1_cbOpenImages.getSelectedItem();
        if (title == null || title.startsWith("--")) {
            JOptionPane.showMessageDialog(parent,
                "Select an open image from the dropdown above first.",
                "No Image Selected", JOptionPane.WARNING_MESSAGE);
            return null;
        }
        ImagePlus imp = WindowManager.getImage(title);
        if (imp == null) {
            JOptionPane.showMessageDialog(parent,
                "Image not found: " + title, "Error", JOptionPane.ERROR_MESSAGE);
            return null;
        }
        FileInfo fi = imp.getOriginalFileInfo();
        if (fi == null || fi.fileName == null) {
            JOptionPane.showMessageDialog(parent,
                "The selected image has no file path.\nSave it to disk first, then try again.",
                "No File Path", JOptionPane.WARNING_MESSAGE);
            return null;
        }
        return fi.directory + fi.fileName;
    }

    private void m1_showAlgorithmDialog() {
        JDialog d = popupDialog("Algorithm Selection");
        JPanel p = formPanel();

        p.add(sectionLabel("Analysis Algorithm"));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Run algorithm:", m1_cbAlgorithm));
        p.add(Box.createVerticalStrut(4));
        JTextArea hint = new JTextArea(
                "PCA        — covariance eigendecomposition, fast, good for straight fibers\n" +
                "Centerline — slice centroid + B-spline, best for wavy fibers\n" +
                "BOTH       — run both and generate comparison plot (recommended)");
        hint.setEditable(false);
        hint.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));
        hint.setBackground(new Color(0xFF, 0xF5, 0xE6));
        hint.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(C_SEC_BOR, 1),
                BorderFactory.createEmptyBorder(6, 8, 6, 8)));
        hint.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.add(hint); p.add(Box.createVerticalStrut(12)); sep(p); p.add(Box.createVerticalStrut(8));
        p.add(sectionLabel("Centerline Parameters  (Algorithm B)"));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Spline degree (1–5):",       m1_spSplineDegree));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Straightness cutoff (0–1):", m1_spStraightnessCutoff));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Outlier sigma:",             m1_spOutlierSigma));
        p.add(Box.createVerticalStrut(14));
        JButton ok = blueBtn("OK"); ok.addActionListener(e -> d.dispose());
        JPanel br = hrow(); br.add(ok); p.add(br);

        d.add(new JScrollPane(p)); d.pack();
        d.setSize(Math.max(d.getWidth(), 420), d.getHeight());
        d.setLocationRelativeTo(this); d.setVisible(true);
    }

    private void m1_showImageParamsDialog() {
        JDialog d = popupDialog("Image Parameters & Voxel Size");
        JPanel p = formPanel();

        if (m1_currentImp != null) {
            Calibration cal = m1_currentImp.getCalibration();
            JPanel banner = infoBanner(
                    m1_currentImp.getTitle() + "  |  " + m1_currentImp.getWidth() + "×"
                    + m1_currentImp.getHeight() + "×" + m1_currentImp.getNSlices() + " slices  ("
                    + m1_currentImp.getBitDepth() + "-bit)"
                    + (cal != null ? String.format("  |  %.4f × %.4f × %.4f %s",
                            cal.pixelWidth, cal.pixelHeight, cal.pixelDepth, cal.getUnit()) : ""));
            p.add(sectionLabel("Detected from loaded image"));
            p.add(Box.createVerticalStrut(4)); p.add(banner);
            JButton re = blueBtn("↺  Re-import voxel size from image");
            re.addActionListener(e -> importCalibrationIntoSpinners(m1_currentImp));
            JPanel rr = hrow(); rr.add(re); p.add(Box.createVerticalStrut(4)); p.add(rr);
            p.add(Box.createVerticalStrut(10)); sep(p); p.add(Box.createVerticalStrut(8));
        }

        p.add(sectionLabel("Voxel Spacing  (µm / pixel)"));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Voxel X (µm/px):", spVoxelX));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Voxel Y (µm/px):", spVoxelY));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Voxel Z (µm/px):", spVoxelZ));
        p.add(Box.createVerticalStrut(10)); sep(p); p.add(Box.createVerticalStrut(8));
        p.add(sectionLabel("Plot Settings"));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Histogram bins:", m1_spHistBins));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Plot DPI:",       m1_spPlotDpi));
        p.add(Box.createVerticalStrut(14));
        JButton ok = blueBtn("OK"); ok.addActionListener(e -> d.dispose());
        JPanel br = hrow(); br.add(ok); p.add(br);

        d.add(new JScrollPane(p)); d.pack();
        d.setSize(Math.max(d.getWidth(), 460), d.getHeight());
        d.setLocationRelativeTo(this); d.setVisible(true);
    }

    private void m1_showFilteringDialog() {
        JDialog d = popupDialog("Filtering Parameters");
        JPanel p = formPanel();

        p.add(sectionLabel("Fiber Size Filters"));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Min voxels per fiber:", m1_spMinVoxels));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Min Z-span (slices):",  m1_spMinZSpan));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Min px per Z-slice:",   m1_spMinPxPerSlice));
        p.add(Box.createVerticalStrut(10)); sep(p); p.add(Box.createVerticalStrut(8));
        p.add(sectionLabel("Anisotropy Filter  (PCA only)"));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Min anisotropy L1/L2:", m1_spMinAniso));
        p.add(Box.createVerticalStrut(6));
        JPanel disRow = hrow(); disRow.add(m1_cbDisableAniso); p.add(disRow);
        p.add(Box.createVerticalStrut(10)); sep(p); p.add(Box.createVerticalStrut(8));
        p.add(sectionLabel("Rogue Fraction Weight"));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Weight mode:", m1_cbWeightMode));
        p.add(Box.createVerticalStrut(12));
        JButton ok = blueBtn("OK"); ok.addActionListener(e -> d.dispose());
        JPanel br = hrow(); br.add(ok); p.add(br);

        d.add(new JScrollPane(p)); d.pack();
        d.setSize(Math.max(d.getWidth(), 380), d.getHeight());
        d.setLocationRelativeTo(this); d.setVisible(true);
    }

    private void m1_showReliabilityDialog() {
        JDialog d = popupDialog("Probability Thresholds & Stage 1 Reliability");
        JPanel p = formPanel();

        p.add(sectionLabel("Probability Map Thresholds"));
        p.add(Box.createVerticalStrut(4));
        JTextArea hint1 = new JTextArea(
                "If a probability map was selected in Input Files:\n" +
                "  M_core = P_f > core threshold  (high-confidence fiber seeds)\n" +
                "  M_env  = P_f > env  threshold  (admissible fiber domain)");
        hint1.setEditable(false); hint1.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));
        hint1.setBackground(new Color(0xFF, 0xF5, 0xE6));
        hint1.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(C_SEC_BOR), BorderFactory.createEmptyBorder(4,6,4,6)));
        hint1.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.add(hint1); p.add(Box.createVerticalStrut(6));
        p.add(formRow("Core threshold (M_core):",     m1_spProbCoreThr));
        p.add(Box.createVerticalStrut(4));
        p.add(formRow("Envelope threshold (M_env):",  m1_spProbEnvThr));
        p.add(Box.createVerticalStrut(8)); sep(p); p.add(Box.createVerticalStrut(6));

        // Fiber channel selector
        p.add(sectionLabel("Fiber Channel Selection (Multi-class Weka maps)"));
        p.add(Box.createVerticalStrut(4));
        JTextArea chHint = new JTextArea(
            "If your Weka map has multiple channels (fibers / matrix / pores),\n"
            + "set which channel contains the fiber probability.\n"
            + "  -1 = Auto-detect  (uses anisotropy algorithm — recommended)\n"
            + "   0, 1, 2 ... = Fixed channel index (use when auto-detect is wrong)");
        chHint.setEditable(false); chHint.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));
        chHint.setBackground(new Color(0xFF, 0xF5, 0xE6));
        chHint.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(C_SEC_BOR),
                BorderFactory.createEmptyBorder(4, 6, 4, 6)));
        chHint.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.add(chHint); p.add(Box.createVerticalStrut(6));
        p.add(formRow("Fiber channel  (-1 = auto-detect):", m1_spFiberChannel));
        p.add(Box.createVerticalStrut(10)); sep(p); p.add(Box.createVerticalStrut(8));

        p.add(sectionLabel("Stage 1 — Multi-Map Reliability Screening"));
        p.add(Box.createVerticalStrut(4));
        JTextArea hint2 = new JTextArea(
                "Each candidate fiber label must pass ALL active criteria to be\n" +
                "accepted. Seed/boundary flags do not reject — they flag for review.");
        hint2.setEditable(false); hint2.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));
        hint2.setBackground(new Color(0xE8F5E9));
        hint2.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(0x43A047)),
                BorderFactory.createEmptyBorder(4,6,4,6)));
        hint2.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.add(hint2); p.add(Box.createVerticalStrut(6));
        p.add(formRow("Min envelope support η_env:", m1_spMinEnvSupport));
        p.add(Box.createVerticalStrut(4));
        p.add(formRow("Min core support η_core:",    m1_spMinCoreSupport));
        p.add(Box.createVerticalStrut(4));
        p.add(formRow("Min abs. core voxels N_core_min:", m1_spNCoreMin));
        p.add(Box.createVerticalStrut(4));
        p.add(formRow("Min mean probability P_min:", m1_spMinMeanProb));
        p.add(Box.createVerticalStrut(4));
        p.add(formRow("Boundary flag distance D_min (flag only):", m1_spMinBoundary));
        p.add(Box.createVerticalStrut(4));
        p.add(formRow("Max skeleton junctions J_max:", m1_spMaxJunctions));
        p.add(Box.createVerticalStrut(6));
        JPanel cbRow = hrow(); cbRow.add(m1_cbIncludeFlagged); p.add(cbRow);
        p.add(Box.createVerticalStrut(12));
        JButton ok = blueBtn("OK"); ok.addActionListener(e -> d.dispose());
        JPanel br = hrow(); br.add(ok); p.add(br);

        d.add(new JScrollPane(p)); d.pack();
        d.setSize(Math.max(d.getWidth(), 440), d.getHeight());
        d.setLocationRelativeTo(this); d.setVisible(true);
    }

    private void m1_showReferenceDialog() {
        JDialog d = popupDialog("Reference Direction & Classification (Stage 3)");
        JPanel p = formPanel();

        p.add(sectionLabel("Global Reference Direction"));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Reference mode:", m1_cbReferenceMode));
        p.add(Box.createVerticalStrut(4));
        JTextArea hint = new JTextArea(
                "data_driven  — computed from the population (recommended)\n" +
                "known        — use the direction you specify below\n" +
                "both         — compute both and include both columns in CSV");
        hint.setEditable(false); hint.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));
        hint.setBackground(new Color(0xFF, 0xF5, 0xE6));
        hint.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(C_SEC_BOR), BorderFactory.createEmptyBorder(4,6,4,6)));
        hint.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.add(hint); p.add(Box.createVerticalStrut(8));
        p.add(sectionLabel("Known Reference Direction  (unit vector, ZYX order)"));
        p.add(Box.createVerticalStrut(4));
        JPanel presetRow = hrow();
        presetRow.add(new JLabel("Preset: "));
        JComboBox<String> cbPreset = new JComboBox<>(
            new String[]{"Custom","Z-axis (0,0,1)","Y-axis (0,1,0)","X-axis (1,0,0)"});
        cbPreset.addActionListener(e -> {
            String s = (String) cbPreset.getSelectedItem();
            if (s == null) return;
            if (s.startsWith("Z")) { m1_spKnownVrefZ.setValue(1.0); m1_spKnownVrefY.setValue(0.0); m1_spKnownVrefX.setValue(0.0); }
            else if (s.startsWith("Y")) { m1_spKnownVrefZ.setValue(0.0); m1_spKnownVrefY.setValue(1.0); m1_spKnownVrefX.setValue(0.0); }
            else if (s.startsWith("X")) { m1_spKnownVrefZ.setValue(0.0); m1_spKnownVrefY.setValue(0.0); m1_spKnownVrefX.setValue(1.0); }
        });
        presetRow.add(cbPreset);
        p.add(presetRow); p.add(Box.createVerticalStrut(4));
        p.add(formRow("v_ref  Z:", m1_spKnownVrefZ));
        p.add(Box.createVerticalStrut(4));
        p.add(formRow("v_ref  Y:", m1_spKnownVrefY));
        p.add(Box.createVerticalStrut(4));
        p.add(formRow("v_ref  X:", m1_spKnownVrefX));
        p.add(Box.createVerticalStrut(10)); sep(p); p.add(Box.createVerticalStrut(8));
        p.add(sectionLabel("Rogue Classification Output"));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Primary threshold (deg) for TIFF rogue maps:", m1_spPrimaryThreshold));
        p.add(Box.createVerticalStrut(4));
        p.add(formRow("Algorithm disagreement flag threshold (deg):", m1_spAlgoDisagreeThr));
        p.add(Box.createVerticalStrut(4));
        JTextArea hint2 = new JTextArea(
                "|theta_A - theta_B| > disagreement threshold -> high_disagreement_flag = True\n" +
                "Primary threshold -> rogue_labels_pca_Xdeg.tif / rogue_labels_centerline_Xdeg.tif");
        hint2.setEditable(false); hint2.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));
        hint2.setBackground(new Color(0xFFF8E1));
        hint2.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(0xFFA000)),
                BorderFactory.createEmptyBorder(4,6,4,6)));
        hint2.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.add(hint2); p.add(Box.createVerticalStrut(12));
        JButton ok = blueBtn("OK"); ok.addActionListener(e -> d.dispose());
        JPanel br = hrow(); br.add(ok); p.add(br);

        d.add(new JScrollPane(p)); d.pack();
        d.setSize(Math.max(d.getWidth(), 460), d.getHeight());
        d.setLocationRelativeTo(this); d.setVisible(true);
    }

    private void m1_showThresholdDialog() {
        JDialog d = popupDialog("Classification Thresholds (deg)");
        JPanel p = formPanel();

        JList<String> thrList = new JList<>(m1_thresholdModel);
        thrList.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        thrList.setVisibleRowCount(5);
        JScrollPane sc = new JScrollPane(thrList);
        sc.setPreferredSize(new Dimension(200, 100));

        JPanel addRow = hrow();
        addRow.add(new JLabel("Add value: ")); addRow.add(m1_tfAddThresh);
        JButton add = blueBtn("+ Add");
        JButton rem = new JButton("Remove");
        add.addActionListener(e -> {
            String t = m1_tfAddThresh.getText().trim(); if (t.isEmpty()) return;
            try { Double.parseDouble(t); m1_thresholdModel.addElement(t + " deg"); m1_tfAddThresh.setText(""); }
            catch (NumberFormatException ex) { JOptionPane.showMessageDialog(d, "Enter a valid number."); }
        });
        rem.addActionListener(e -> { int i = thrList.getSelectedIndex(); if (i >= 0) m1_thresholdModel.remove(i); });
        addRow.add(add); addRow.add(rem);
        JButton ok = blueBtn("OK"); ok.addActionListener(e -> d.dispose());
        JPanel br = hrow(); br.add(ok);

        p.add(sc); p.add(Box.createVerticalStrut(6)); p.add(addRow);
        p.add(Box.createVerticalStrut(12)); p.add(br);

        d.add(p); d.pack();
        d.setLocationRelativeTo(this); d.setVisible(true);
    }

    // ── Mode 1 image loading & preview ────────────────────────────────────────

    private void m1_loadImageFromFile(String path) {
        setStatus("Loading: " + new File(path).getName() + " ...");
        new SwingWorker<ImagePlus, Void>() {
            protected ImagePlus doInBackground() { return IJ.openImage(path); }
            protected void done() {
                try {
                    ImagePlus imp = get();
                    if (imp != null) SwingUtilities.invokeLater(() -> {
                        m1_currentImp = imp; m1_populateFrom(imp);
                        setStatus("Loaded: " + imp.getTitle());
                        m1_progressLabel.setText("  Image loaded — ready to run.");
                    });
                    else setStatus("Failed to load: " + new File(path).getName());
                } catch (Exception ex) { setStatus("Error: " + ex.getMessage()); }
            }
        }.execute();
    }

    /** Returns the ImagePlus currently selected in the open-images dropdown. */
    private ImagePlus getSelectedOpenImage() {
        String title = (String) m1_cbOpenImages.getSelectedItem();
        if (title == null || title.startsWith("--")) {
            JOptionPane.showMessageDialog(this,
                "Please select an open image from the dropdown first.",
                "No Image Selected", JOptionPane.WARNING_MESSAGE);
            return null;
        }
        ImagePlus imp = WindowManager.getImage(title);
        if (imp == null) {
            JOptionPane.showMessageDialog(this,
                "Could not find image: " + title,
                "Image Not Found", JOptionPane.WARNING_MESSAGE);
        }
        return imp;
    }

    /** Build the image-info summary string shown in the info text area. */
    private String buildImageInfoText(ImagePlus imp) {
        if (imp == null) return "No image selected.";
        Calibration cal = imp.getCalibration();
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("Title : %s%n", imp.getTitle()));
        sb.append(String.format("Dims  : %d x %d x %d (W x H x Z)%n",
                imp.getWidth(), imp.getHeight(), imp.getNSlices()));
        sb.append(String.format("Depth : %d-bit%n", imp.getBitDepth()));
        if (cal != null)
            sb.append(String.format("Cal   : %.4f x %.4f x %.4f %s%n",
                    cal.pixelWidth, cal.pixelHeight, cal.pixelDepth, cal.getUnit()));
        FileInfo fi = imp.getOriginalFileInfo();
        if (fi != null && fi.fileName != null)
            sb.append(String.format("File  : %s%s", fi.directory, fi.fileName));
        return sb.toString();
    }

    private void m1_refreshDropdown() {
        String sel = (String) m1_cbOpenImages.getSelectedItem();
        m1_cbOpenImages.removeAllItems();
        m1_cbOpenImages.addItem("-- select open image --");
        for (String t : WindowManager.getImageTitles()) m1_cbOpenImages.addItem(t);
        if (sel != null) m1_cbOpenImages.setSelectedItem(sel);
    }

    private void m1_autoFill() {
        ImagePlus imp = WindowManager.getCurrentImage();
        if (imp == null) return;
        m1_cbOpenImages.setSelectedItem(imp.getTitle());
        m1_populateFrom(imp);
    }

    private void m1_onImageSelected() {
        String title = (String) m1_cbOpenImages.getSelectedItem();
        if (title == null || title.startsWith("--")) return;
        ImagePlus imp = WindowManager.getImage(title);
        if (imp != null) {
            m1_taImageInfo.setText(buildImageInfoText(imp));
            importCalibrationIntoSpinners(imp);
        }
    }

    private void m1_populateFrom(ImagePlus imp) {
        m1_currentImp = imp;
        FileInfo fi = imp.getOriginalFileInfo();
        if (fi != null && fi.fileName != null) m1_inputMapPath = fi.directory + fi.fileName;
        importCalibrationIntoSpinners(imp);

        Calibration cal = imp.getCalibration();
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("Title : %s%n", imp.getTitle()));
        sb.append(String.format("Dims  : %d x %d x %d (W x H x Z)%n", imp.getWidth(), imp.getHeight(), imp.getNSlices()));
        sb.append(String.format("Depth : %d-bit%n", imp.getBitDepth()));
        if (cal != null)
            sb.append(String.format("Cal   : %.4f x %.4f x %.4f %s%n",
                    cal.pixelWidth, cal.pixelHeight, cal.pixelDepth, cal.getUnit()));
        if (fi != null && fi.fileName != null)
            sb.append(String.format("File  : %s%s", fi.directory, fi.fileName));
        m1_taImageInfo.setText(sb.toString());

        int nz = Math.max(1, imp.getNSlices());
        m1_sliceSlider.setMinimum(1); m1_sliceSlider.setMaximum(nz);
        m1_sliceSlider.setValue(Math.min(imp.getZ(), nz));
        m1_sideSliceSlider.setMinimum(1); m1_sideSliceSlider.setMaximum(nz);
        m1_sideSliceSlider.setValue(m1_sliceSlider.getValue());
        m1_sideSliceLabel.setText("  " + m1_sliceSlider.getValue() + " / " + nz + "  ");
        m1_updatePreview();
    }

    private void m1_updatePreview() {
        if (m1_currentImp == null) return;
        int z = m1_sliceSlider.getValue();
        m1_sliceLabel.setText(String.format("  Slice: %d / %d  ", z, m1_currentImp.getNSlices()));
        if (!m1_sliderSync) {
            m1_sliderSync = true;
            m1_sideSliceSlider.setValue(z);
            m1_sideSliceLabel.setText("  " + z + " / " + m1_currentImp.getNSlices() + "  ");
            m1_sliderSync = false;
        }
        m1_currentImp.setZ(z);
        ij.process.ImageProcessor ip = m1_currentImp.getProcessor();
        if (ip == null) return;
        BufferedImage raw = renderGlasbey(ip);
        int pw = m1_imgPreview.getParent() != null ? m1_imgPreview.getParent().getWidth() : raw.getWidth();
        if (pw <= 0) pw = raw.getWidth();
        Image scaled = raw.getScaledInstance(pw, (int)(raw.getHeight() * ((double)pw / raw.getWidth())), Image.SCALE_FAST);
        m1_imgPreview.setIcon(new ImageIcon(scaled));
        m1_imgPreview.setText(null);
    }

    // ── Mode 1 run ────────────────────────────────────────────────────────────

    // ── Run method helpers ────────────────────────────────────────────────────

    /** Shared output-dir setup + pre-run checks. Returns false to abort. */
    private boolean m1_prepareRun(boolean needsNewOutputDir) {
        if (!m1_validateInputs()) return false;
        savePrefs();
        if (needsNewOutputDir || m1_outputDir.isEmpty()) {
            String ts = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
            m1_outputDir = System.getProperty("java.io.tmpdir")
                           + File.separator + "rogue_fiber_" + ts;
            new File(m1_outputDir).mkdirs();
        }
        // Estimated runtime from label map file size
        File lblFile = new File(m1_inputMapPath);
        if (lblFile.exists()) {
            long sizeMB = lblFile.length() / (1024 * 1024);
            if (sizeMB > 500) {
                String est = sizeMB < 1000 ? "~5-15 minutes" : "~15-60+ minutes";
                int res = JOptionPane.showConfirmDialog(this,
                    "Label map is " + sizeMB + " MB.\n"
                    + "Estimated runtime: " + est + "\n\nContinue?",
                    "Estimated Runtime", JOptionPane.YES_NO_OPTION,
                    JOptionPane.INFORMATION_MESSAGE);
                if (res != JOptionPane.YES_OPTION) return false;
            }
        }
        m1_runningLog.setText("[RFC] Output: " + m1_outputDir + "\n\n");
        m1_clearResultsUI();
        btnRun.setEnabled(false); btnStage1.setEnabled(false);
        btnStage23.setEnabled(false); btnStop.setEnabled(true); btnSave.setEnabled(false);
        return true;
    }

    private PythonRunner m1_buildRunner(String runMode,
            Consumer<String> lineCb, Consumer<Boolean> doneCb) {
        String refMode = (String) m1_cbReferenceMode.getSelectedItem();
        if (refMode == null) refMode = "data_driven";
        return new PythonRunner(
                tfPythonExe.getText().trim(),
                m1_inputMapPath,
                m1_outputDir,
                (double)spVoxelX.getValue(), (double)spVoxelY.getValue(), (double)spVoxelZ.getValue(),
                "CENTERLINE", runMode,   // Centroid-Centerline algorithm
                ((Number)m1_spMinVoxels.getValue()).intValue(),
                ((Number)m1_spMinZSpan.getValue()).intValue(),
                m1_cbDisableAniso.isSelected() ? null : (double)m1_spMinAniso.getValue(),
                ((Number)m1_spMinPxPerSlice.getValue()).intValue(),
                (double)m1_spMaxCentroidJump.getValue(),
                ((Number)m1_spSplineDegree.getValue()).intValue(),
                (double)m1_spStraightnessCutoff.getValue(),
                (double)m1_spOutlierSigma.getValue(),
                (String)m1_cbWeightMode.getSelectedItem(), m1_getThresholds(),
                ((Number)m1_spPrimaryThreshold.getValue()).intValue(),
                refMode,
                (double)m1_spKnownVrefZ.getValue(),
                (double)m1_spKnownVrefY.getValue(),
                (double)m1_spKnownVrefX.getValue(),
                (double)m1_spAlgoDisagreeThr.getValue(),
                ((Number)m1_spHistBins.getValue()).intValue(),
                ((Number)m1_spPlotDpi.getValue()).intValue(),
                lineCb, doneCb);
    }

    private Consumer<String>  m1_makeLineCb() {
        return line -> SwingUtilities.invokeLater(() -> {
            m1_runningLog.append(line + "\n");
            m1_runningLog.setCaretPosition(m1_runningLog.getDocument().getLength());
        });
    }

    // ── #5 Staged execution: Stage 1 Only ────────────────────────────────────
    private void m1_runStage1Only() {
        if (!m1_prepareRun(true)) return;
        setStatus("Running Stage 1 — Reliability Screening ...");
        m1_progressLabel.setText("  Stage 1 running ...");

        Consumer<Boolean> doneCb = ok -> SwingUtilities.invokeLater(() -> {
            btnRun.setEnabled(true); btnStage1.setEnabled(true);
            btnStop.setEnabled(false); m1_activeRunner = null;
            if (ok) {
                stage1Done = true;
                btnStage23.setEnabled(true);   // enable Continue button
                setStatus("Stage 1 complete — review metrics, then click 'Continue Stage 2+3'.");
                m1_progressLabel.setText("  Stage 1 done. Click 'Continue Stage 2+3' to proceed.");
                btnSave.setEnabled(true);
                m1_loadResultsIntoUI();         // load stage1 reliability metrics
                // Results shown inline in the Misalignment tab — no tab switch needed
                JOptionPane.showMessageDialog(this,
                    "Stage 1 complete!\n\n"
                    + "Review the Stage 1 Reliability table in the Results tab.\n"
                    + "Tune thresholds via 'Probability & Reliability' if needed,\n"
                    + "then click 'Continue Stage 2+3' to run orientation analysis.",
                    "Stage 1 Complete", JOptionPane.INFORMATION_MESSAGE);
            } else {
                setStatus("Stage 1 failed — see Pipeline Log.");
                m1_progressLabel.setText("  Stage 1 failed.");
            }
        });

        m1_activeRunner = m1_buildRunner("stage1_only", m1_makeLineCb(), doneCb);
        m1_activeRunner.execute();
    }

    // ── #5 Staged execution: Full Pipeline ────────────────────────────────────
    private void m1_runFullPipeline() {
        if (!m1_prepareRun(true)) return;
        setStatus("Running Centerline pipeline ...");
        m1_progressLabel.setText("  Centerline pipeline running ...");

        Consumer<Boolean> doneCb = ok -> SwingUtilities.invokeLater(() -> {
            btnRun.setEnabled(true); btnStage1.setEnabled(true);
            btnStop.setEnabled(false); m1_activeRunner = null;
            if (ok) {
                stage1Done = true;
                btnStage23.setEnabled(true);
                setStatus("Done! See Results tab.");
                m1_progressLabel.setText("  Pipeline completed successfully.");
                btnSave.setEnabled(true);
                m1_loadResultsIntoUI();
                // Auto-fill Comparative Analysis Misalignment folder
                m4_misalignDir = m1_outputDir;
                m4_lbMisalign.setText(m1_outputDir.length() > 45
                    ? "..." + m1_outputDir.substring(m1_outputDir.length()-42) : m1_outputDir);
                m4_lbMisalign.setForeground(new Color(0x1B5E20));
            } else {
                setStatus("Pipeline failed — see Pipeline Log.");
                m1_progressLabel.setText("  Failed. Check the log above.");
            }
        });

        m1_activeRunner = m1_buildRunner("full", m1_makeLineCb(), doneCb);
        m1_activeRunner.execute();
    }

    // ── #5 Staged execution: Stage 2+3 Only ──────────────────────────────────
    private void m1_runStage23Only() {
        if (m1_outputDir.isEmpty() || !stage1Done) {
            err("Please run 'Preview Stage 1' first to generate L_reliable.tif."); return; }
        if (!m1_validateInputs()) return;
        savePrefs();
        setStatus("Running Stage 2+3 — Orientation + Classification ...");
        m1_progressLabel.setText("  Stage 2+3 running ...");
        btnRun.setEnabled(false); btnStage1.setEnabled(false);
        btnStage23.setEnabled(false); btnStop.setEnabled(true); btnSave.setEnabled(false);
        m1_runningLog.append("\n[RFC] Continuing with Stage 2+3 (loading L_reliable.tif)...\n");

        Consumer<Boolean> doneCb = ok -> SwingUtilities.invokeLater(() -> {
            btnRun.setEnabled(true); btnStage1.setEnabled(true);
            btnStage23.setEnabled(true);
            btnStop.setEnabled(false); m1_activeRunner = null;
            if (ok) {
                setStatus("Stage 2+3 complete! See Results tab.");
                m1_progressLabel.setText("  Stage 2+3 done.");
                btnSave.setEnabled(true);
                m1_loadResultsIntoUI();
                // Results appear inline in Misalignment tab — no tab switch needed
            } else {
                setStatus("Stage 2+3 failed — see Pipeline Log.");
                m1_progressLabel.setText("  Failed. Check the log above.");
            }
        });

        m1_activeRunner = m1_buildRunner("stage23_only", m1_makeLineCb(), doneCb);
        m1_activeRunner.execute();
    }

    // Legacy dispatcher for onRun() called from top-level
    private void m1_onRun() { m1_runFullPipeline(); }

    private void m1_onStop() {
        if (m1_activeRunner != null) { m1_activeRunner.stopProcess(); m1_activeRunner = null; }
        btnRun.setEnabled(true); btnStage1.setEnabled(true);
        btnStop.setEnabled(false);
        setStatus("Stopped."); m1_progressLabel.setText("  Stopped by user.");
        m1_runningLog.append("\n[RFC] Pipeline stopped by user.\n");
    }

    private boolean m1_validateInputs() {
        if (tfPythonExe.getText().trim().isEmpty()) {
            err("Python executable path is required.\nClick 'Input Files' to set it."); return false; }
        // Instance label map is MANDATORY
        if (m1_inputMapPath.isEmpty() || !new File(m1_inputMapPath).exists()) {
            err("Instance label map is required.\n\n"
                + "Click 'Input Files' and select your segmentation label map (.tif)."); return false;
        }
        String lc = m1_inputMapPath.toLowerCase();
        if (!lc.endsWith(".tif") && !lc.endsWith(".tiff")) {
            err("Instance label map must be a .tif / .tiff file."); return false;
        }
        if ((double)spVoxelX.getValue()<=0||(double)spVoxelY.getValue()<=0||(double)spVoxelZ.getValue()<=0) {
            err("Voxel sizes must be > 0."); return false; }
        if (m1_thresholdModel.isEmpty()) {
            err("Add at least one threshold angle.\nClick 'Classification Threshold'."); return false; }
        // Warn if known reference mode selected but vector is zero
        String refMode = (String) m1_cbReferenceMode.getSelectedItem();
        if ("known".equals(refMode) || "both".equals(refMode)) {
            double vz = (double)m1_spKnownVrefZ.getValue();
            double vy = (double)m1_spKnownVrefY.getValue();
            double vx = (double)m1_spKnownVrefX.getValue();
            if (Math.abs(vz)+Math.abs(vy)+Math.abs(vx) < 1e-6) {
                err("Known reference direction is (0,0,0).\nPlease set a non-zero vector in 'Reference Direction'."); return false; }
        }
        return true;
    }

    private List<Double> m1_getThresholds() {
        List<Double> l = new ArrayList<>();
        for (int i = 0; i < m1_thresholdModel.size(); i++) {
            try { l.add(Double.parseDouble(m1_thresholdModel.get(i).replace("deg","").trim())); }
            catch (NumberFormatException ignored) {}
        }
        return l;
    }

    // ════════════════════════════════════════════════════════════════════════
    //  RESULTS TAB — Misalignment + Orientation sub-tabs
    // ════════════════════════════════════════════════════════════════════════

    // ════════════════════════════════════════════════════════════════════════
    //  SHARED PREVIEW HELPERS (used by Mode 2, Mode 3, Mode 4)
    // ════════════════════════════════════════════════════════════════════════

    /**
     * Build a slice-viewer preview panel for a CAPE tab.
     * The preview label, slider and slice-label are passed in so each
     * mode keeps its own independent state.
     */
    private JPanel buildCapePreviewPanel(JLabel imgPrev, JSlider slider, JLabel sliceLbl,
                                         String placeholder) {
        imgPrev.setText(placeholder); imgPrev.setHorizontalAlignment(SwingConstants.CENTER);
        imgPrev.setForeground(C_HDR_SUB); imgPrev.setBackground(C_PREV_BG); imgPrev.setOpaque(true);

        slider.setBackground(C_PROG_BG); slider.setPaintTicks(false); slider.setPaintLabels(false);
        sliceLbl.setForeground(Color.WHITE); sliceLbl.setFont(new Font(Font.MONOSPACED, Font.BOLD, 11));

        JPanel sliderRow = new JPanel(new BorderLayout(6, 0));
        sliderRow.setBackground(C_PROG_BG); sliderRow.setBorder(BorderFactory.createEmptyBorder(2,8,4,8));
        sliderRow.add(sliceLbl, BorderLayout.WEST); sliderRow.add(slider, BorderLayout.CENTER);

        JScrollPane scroll = new JScrollPane(imgPrev,
            JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(null); scroll.getViewport().setBackground(C_PREV_BG);
        scroll.getViewport().addComponentListener(new java.awt.event.ComponentAdapter() {
            public void componentResized(java.awt.event.ComponentEvent e) {
                updateCapePreview(imgPrev, slider);
            }
        });

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(C_PREV_BG);
        root.add(scroll, BorderLayout.CENTER);
        root.add(sliderRow, BorderLayout.SOUTH);
        return root;
    }

    /** Render the current slice of imp into imgPrev. */
    private void updateCapePreview(JLabel imgPrev, JSlider slider) {
        // find which ImagePlus this preview belongs to
        ImagePlus imp = null;
        if (imgPrev == m2_imgPreview)  imp = m2_currentImp;
        else if (imgPrev == m3_imgPreview) imp = m3_currentImp;
        if (imp == null) return;
        int z = slider.getValue();
        imp.setZ(z);
        ij.process.ImageProcessor ip = imp.getProcessor(); if (ip == null) return;
        BufferedImage raw = renderGlasbey(ip);
        int pw = imgPrev.getParent() != null ? imgPrev.getParent().getWidth() : raw.getWidth();
        if (pw <= 0) pw = raw.getWidth();
        int w = pw, h = (int)(raw.getHeight() * ((double)pw / raw.getWidth()));
        Image scaled = raw.getScaledInstance(w, h, Image.SCALE_FAST);
        imgPrev.setIcon(new ImageIcon(scaled)); imgPrev.setText(null);
    }

    /** Load imp into a CAPE preview panel and reset its slider. */
    private void populateCapePreview(ImagePlus imp, JLabel imgPrev,
                                     JSlider slider, JLabel sliceLbl) {
        int nz = Math.max(1, imp.getNSlices());
        slider.removeChangeListener(slider.getChangeListeners().length > 0
            ? slider.getChangeListeners()[0] : null);   // remove old listener first
        slider.setMinimum(1); slider.setMaximum(nz);
        slider.setValue(Math.min(imp.getZ(), nz));

        // Determine which sidebar slider to sync
        final JSlider side = (slider == m2_sliceSlider2) ? m2_sideSliceSlider
                           : (slider == m3_sliceSlider3) ? m3_sideSliceSlider : null;
        final JLabel  sideLbl = (slider == m2_sliceSlider2) ? m2_sideSliceLabel
                              : (slider == m3_sliceSlider3) ? m3_sideSliceLabel : null;

        // Configure sidebar slider range
        if (side != null) {
            side.setMinimum(1); side.setMaximum(nz);
            side.setValue(slider.getValue());
            if (sideLbl != null) sideLbl.setText("  " + slider.getValue() + " / " + nz + "  ");
        }

        slider.addChangeListener(e -> {
            int z = slider.getValue();
            sliceLbl.setText(String.format("  Slice: %d / %d  ", z, nz));
            updateCapePreview(imgPrev, slider);
            // Sync sidebar slider
            if (side != null) {
                boolean[] flag = (slider == m2_sliceSlider2)
                    ? new boolean[]{m2_sliderSync} : new boolean[]{m3_sliderSync};
                if (!flag[0]) {
                    if (slider == m2_sliceSlider2) m2_sliderSync = true;
                    else m3_sliderSync = true;
                    side.setValue(z);
                    if (sideLbl != null) sideLbl.setText("  " + z + " / " + nz + "  ");
                    if (slider == m2_sliceSlider2) m2_sliderSync = false;
                    else m3_sliderSync = false;
                }
            }
        });
        sliceLbl.setText(String.format("  Slice: %d / %d  ", slider.getValue(), nz));
        updateCapePreview(imgPrev, slider);
    }

    // ════════════════════════════════════════════════════════════════════════
    //  MODE 2 — CAPE-RFQ Tab
    // ════════════════════════════════════════════════════════════════════════

    private JPanel buildMode2Tab() {
        JPanel root = new JPanel(new BorderLayout());

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,
                m2_buildSidebar(), m2_buildResultsPanel());
        split.setDividerLocation(175);
        split.setDividerSize(4);
        split.setResizeWeight(0.0);

        root.add(split,              BorderLayout.CENTER);
        root.add(m2_buildLogPanel(), BorderLayout.SOUTH);
        return root;
    }

    private JPanel m2_buildSidebar() {
        JPanel p = new JPanel(new BorderLayout());
        p.setBackground(C_SIDE_BG);
        p.setPreferredSize(new Dimension(175, 0));

        JLabel title = new JLabel("  Known-Ref CAPE", SwingConstants.LEFT);
        title.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
        title.setForeground(Color.WHITE);
        title.setBackground(Color.BLACK);
        title.setOpaque(true);
        title.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));

        JPanel nav = new JPanel();
        nav.setLayout(new BoxLayout(nav, BoxLayout.Y_AXIS));
        nav.setBackground(C_SIDE_BG);
        nav.setBorder(BorderFactory.createEmptyBorder(10, 8, 8, 8));

        nav.add(navBtn("Input Files",               () -> m2_showInputDialog()));
        nav.add(Box.createVerticalStrut(8));
        nav.add(navBtn("Reference\nDirection",      () -> m2_showReferenceDialog()));
        nav.add(Box.createVerticalStrut(8));
        nav.add(navBtn("CAPE\nParameters",          () -> m2_showParamsDialog()));
        nav.add(Box.createVerticalStrut(8));
        nav.add(navBtn("Plot Settings",             () -> m2_showPlotDialog()));

        // ── Slice Navigation ──────────────────────────────────────────────────
        nav.add(Box.createVerticalStrut(12));
        nav.add(new JSeparator()); nav.add(Box.createVerticalStrut(4));
        JLabel m2SliceHdr = new JLabel("  Slice Navigation", SwingConstants.LEFT);
        m2SliceHdr.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 9));
        m2SliceHdr.setForeground(C_LBL); m2SliceHdr.setAlignmentX(Component.LEFT_ALIGNMENT);
        m2_sideSliceLabel.setForeground(C_LBL);
        m2_sideSliceLabel.setFont(new Font(Font.MONOSPACED, Font.BOLD, 9));
        m2_sideSliceLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        m2_sideSliceSlider.setBackground(C_SIDE_BG);
        m2_sideSliceSlider.setPaintTicks(false); m2_sideSliceSlider.setPaintLabels(false);
        m2_sideSliceSlider.setMaximumSize(new Dimension(Integer.MAX_VALUE, 16));
        m2_sideSliceSlider.setAlignmentX(Component.LEFT_ALIGNMENT);
        nav.add(m2SliceHdr); nav.add(m2_sideSliceLabel);
        nav.add(Box.createVerticalStrut(2)); nav.add(m2_sideSliceSlider);
        m2_sideSliceSlider.addChangeListener(e -> {
            if (m2_sliderSync) return;
            m2_sliderSync = true;
            int v = m2_sideSliceSlider.getValue();
            m2_sideSliceLabel.setText("  " + v + " / " + m2_sideSliceSlider.getMaximum() + "  ");
            m2_sliceSlider2.setValue(v);
            m2_sliderSync = false;
        });

        JButton btnRun2  = new JButton("  Run CAPE-RFQ  ");
        JButton btnStop2 = new JButton("Stop");
        btnRun2.setBackground(C_BTN_RUN); btnRun2.setForeground(Color.WHITE);
        btnRun2.setOpaque(true); btnRun2.setFocusPainted(false);
        btnRun2.setFont(btnRun2.getFont().deriveFont(Font.BOLD, 11f));
        btnStop2.setEnabled(false);

        m2_btnRun  = btnRun2;
        m2_btnStop = btnStop2;

        m2_progressLabel = new JLabel("  Ready.", SwingConstants.LEFT);
        m2_progressLabel.setForeground(C_LBL);
        m2_progressLabel.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));

        btnRun2.addActionListener(e  -> m2_onRun());
        btnStop2.addActionListener(e -> {
            if (m2_activeRunner != null) {
                m2_activeRunner.stopProcess(); m2_activeRunner = null;
            }
            m2_btnRun.setEnabled(true); m2_btnStop.setEnabled(false);
            m2_progressLabel.setText("  Stopped.");
        });

        // Run/Stop stacked vertically full-width — matches Centerline sidebar layout
        nav.add(Box.createVerticalStrut(16));
        nav.add(new JSeparator()); nav.add(Box.createVerticalStrut(8));
        btnRun2.setMaximumSize(new Dimension(Integer.MAX_VALUE, 32));
        btnStop2.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
        btnRun2.setAlignmentX(Component.CENTER_ALIGNMENT);
        btnStop2.setAlignmentX(Component.CENTER_ALIGNMENT);
        nav.add(btnRun2); nav.add(Box.createVerticalStrut(4)); nav.add(btnStop2);
        m2_progressLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        nav.add(Box.createVerticalStrut(6)); nav.add(m2_progressLabel);

        p.add(title, BorderLayout.NORTH);
        p.add(nav,   BorderLayout.CENTER);
        return p;
    }

    private JPanel m2_buildResultsPanel() {
        JTabbedPane tabs = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.WRAP_TAB_LAYOUT);
        tabs.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 10));

        // Tab 0: Instance Map preview (default)
        tabs.addTab("Instance Map",
            buildCapePreviewPanel(m2_imgPreview, m2_sliceSlider2, m2_sliceLabel2,
                "<html><center><br><b>Known-Ref CAPE-RFQ</b><br><br>"
                + "Select an image via <b>Input Files</b><br>to preview it here.</center></html>"));

        // Result tabs (populated after running)
        for (String[] e : new String[][]{
                {"cape_hist",        "Histogram"},
                {"cape_cdf",         "CDF"},
                {"cape_bar",         "Thresh.Bar"},
                {"cape_scatter_len", "Len vs θ"},
                {"cape_scatter_vol", "Vol vs θ"},
                {"cape_3d",          "3D Severity"},
        }) tabs.addTab(e[1], m2_buildImgPanel(e[0]));

        // Reliable Fibers — nested sub-tab panel
        tabs.addTab("Reliable Fibers", m2_buildReliablePanel());

        // Style Instance Map tab distinctly
        tabs.setBackgroundAt(0, C_SUB_ACT); tabs.setForegroundAt(0, Color.WHITE);
        tabs.setToolTipTextAt(0, "Shows the loaded label-map slice preview.");
        // Style Reliable Fibers tab distinctly (purple)
        int relIdx = tabs.getTabCount() - 1;
        tabs.setBackgroundAt(relIdx, new Color(0x6A, 0x1B, 0x9A));
        tabs.setForegroundAt(relIdx, Color.WHITE);
        tabs.setToolTipTextAt(relIdx, "Plots computed on integrity-audit reliable fibers only.");
        tabs.addChangeListener(e -> {
            colorSubTabs(tabs);
            tabs.setBackgroundAt(0, C_SUB_ACT); tabs.setForegroundAt(0, Color.WHITE);
            tabs.setBackgroundAt(tabs.getTabCount()-1, new Color(0x6A, 0x1B, 0x9A));
            tabs.setForegroundAt(tabs.getTabCount()-1, Color.WHITE);
            SwingUtilities.invokeLater(() -> new java.util.ArrayList<>(m2_rawImages.keySet()).forEach(this::m2_rescalePlot));
        });
        tabs.setSelectedIndex(0);

        JPanel root = new JPanel(new BorderLayout());
        root.add(tabs, BorderLayout.CENTER);
        return root;
    }

    private JPanel m2_buildImgPanel(String key) {
        // Null-layout panel: draws image via paintComponent; dummy label gives us a getParent() handle
        JLabel dummy = new JLabel(); dummy.setBounds(0,0,1,1);
        m2_imgLabels.put(key, dummy);
        JPanel panel = new JPanel(null) {
            @Override protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                BufferedImage raw = m2_rawImages.get(key);
                if (raw != null) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    double s = Math.min((double)getWidth()/raw.getWidth(), (double)getHeight()/raw.getHeight());
                    int w = Math.max(1,(int)(raw.getWidth()*s)), h = Math.max(1,(int)(raw.getHeight()*s));
                    g2.drawImage(raw,(getWidth()-w)/2,(getHeight()-h)/2,w,h,null);
                    g2.dispose();
                } else {
                    g.setColor(Color.GRAY); g.setFont(new Font(Font.SANS_SERIF,Font.ITALIC,13));
                    FontMetrics fm = g.getFontMetrics(); String t = "Run CAPE-RFQ to see this plot.";
                    g.drawString(t,(getWidth()-fm.stringWidth(t))/2, getHeight()/2);
                }
            }
        };
        panel.setBackground(Color.WHITE); panel.add(dummy);
        return panel;
    }

    private void m2_rescalePlot(String key) {
        JLabel lbl = m2_imgLabels.get(key);
        if (lbl != null && lbl.getParent() != null) lbl.getParent().repaint();
    }

    /** Nested tab panel showing reliable-fiber-only plots. */
    private JPanel m2_buildReliablePanel() {
        JTabbedPane inner = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.WRAP_TAB_LAYOUT);
        inner.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 10));
        for (String[] e : new String[][]{
                {"cape_rel_hist", "Histogram"},
                {"cape_rel_cdf",  "CDF"},
                {"cape_rel_bar",  "Rogue %"},
        }) inner.addTab(e[1], m2_buildImgPanel(e[0]));
        colorSubTabs(inner);

        JPanel wrap = new JPanel(new BorderLayout());
        JLabel banner = new JLabel(
            "  Reliable Fibers Only — labels flagged by the Instance Integrity Audit are excluded",
            SwingConstants.LEFT);
        banner.setFont(new Font(Font.SANS_SERIF, Font.ITALIC, 11));
        banner.setForeground(Color.WHITE);
        banner.setBackground(new Color(0x6A, 0x1B, 0x9A));
        banner.setOpaque(true);
        banner.setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 10));
        wrap.add(banner, BorderLayout.NORTH);
        wrap.add(inner,  BorderLayout.CENTER);
        return wrap;
    }

    private JPanel m2_buildLogPanel() {
        m2_runningLog = new JTextArea();
        m2_runningLog.setEditable(false);
        m2_runningLog.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        m2_runningLog.setBackground(C_LOG_BG);
        m2_runningLog.setForeground(C_LOG_FG);
        m2_runningLog.setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 10));
        m2_runningLog.setText("CAPE-RFQ output will appear here...\n");
        return buildLogPanel(m2_runningLog);
    }

    // ── Mode 2 settings dialogs ───────────────────────────────────────────────

    private void m2_showInputDialog() {
        JDialog d = popupDialog("CAPE-RFQ — Input Files");
        JPanel p  = formPanel();

        // ── Open Fiji image selector ──────────────────────────────────────────
        p.add(sectionLabel("Select from Open Fiji Images"));
        p.add(Box.createVerticalStrut(4));

        // Info text area shows calibration of the selected image
        JTextArea m2_imgInfo = new JTextArea(3, 0);
        m2_imgInfo.setEditable(false);
        m2_imgInfo.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));
        m2_imgInfo.setBackground(new Color(0xF5, 0xF5, 0xF5));
        m2_imgInfo.setBorder(BorderFactory.createEmptyBorder(3, 6, 3, 6));
        m2_imgInfo.setText("Select an open image to see its info here.");
        JScrollPane infoSc = new JScrollPane(m2_imgInfo);
        infoSc.setPreferredSize(new Dimension(500, 60));
        infoSc.setBorder(BorderFactory.createLineBorder(C_SEC_BOR));

        // Dropdown of open images
        JComboBox<String> cbOpen = new JComboBox<>();
        cbOpen.addItem("-- select open image --");
        for (String t : WindowManager.getImageTitles()) cbOpen.addItem(t);
        cbOpen.setMaximumSize(new Dimension(320, 26));

        // Refresh button
        JButton btnRefresh = blueBtn("Refresh");
        btnRefresh.addActionListener(e -> {
            String sel = (String) cbOpen.getSelectedItem();
            cbOpen.removeAllItems();
            cbOpen.addItem("-- select open image --");
            for (String t : WindowManager.getImageTitles()) cbOpen.addItem(t);
            if (sel != null) cbOpen.setSelectedItem(sel);
        });

        // When image is selected in dropdown → show info
        cbOpen.addActionListener(e -> {
            String title = (String) cbOpen.getSelectedItem();
            if (title == null || title.startsWith("--")) return;
            ImagePlus imp = WindowManager.getImage(title);
            if (imp == null) return;
            Calibration cal = imp.getCalibration();
            m2_imgInfo.setText(String.format(
                "Title : %s%n" +
                "Dims  : %d x %d x %d (W x H x Z)%n" +
                "Depth : %d-bit%n" +
                "Cal   : %.4f x %.4f x %.4f %s",
                imp.getTitle(),
                imp.getWidth(), imp.getHeight(), imp.getNSlices(),
                imp.getBitDepth(),
                cal != null ? cal.pixelWidth  : 1.0,
                cal != null ? cal.pixelHeight : 1.0,
                cal != null ? cal.pixelDepth  : 1.0,
                cal != null ? cal.getUnit()   : "px"));
        });

        // "Use Selected" button — assigns selected image + auto-reads voxel spacing
        JButton btnUse = blueBtn("Use Selected ▼");
        btnUse.setToolTipText("Assign the selected open image as the instance label map\n"
            + "and auto-read its voxel spacing.");
        btnUse.addActionListener(e -> {
            String title = (String) cbOpen.getSelectedItem();
            if (title == null || title.startsWith("--")) {
                JOptionPane.showMessageDialog(d,
                    "Please select an image from the dropdown first.",
                    "No Selection", JOptionPane.WARNING_MESSAGE); return;
            }
            ImagePlus imp = WindowManager.getImage(title);
            if (imp == null) { JOptionPane.showMessageDialog(d, "Image not found.", "Error", JOptionPane.ERROR_MESSAGE); return; }
            FileInfo fi = imp.getOriginalFileInfo();
            if (fi != null && fi.fileName != null) {
                m2_inputMapPath = fi.directory + fi.fileName;
            } else {
                // No file path — warn but allow (user can still browse)
                JOptionPane.showMessageDialog(d,
                    "This image has no file path on disk.\n"
                    + "Save it (File > Save As) and then try again,\n"
                    + "or use Browse to select the file.",
                    "No File Path", JOptionPane.WARNING_MESSAGE); return;
            }
            m2_lbInputMap.setText(new File(m2_inputMapPath).getName());
            m2_lbInputMap.setForeground(new Color(0x1B5E20));

            // Auto-read voxel spacing from calibration
            importCalibrationIntoSpinners(imp, m2_spVoxelX, m2_spVoxelY, m2_spVoxelZ);

            // Update the Instance Map preview in the tab
            m2_currentImp = imp;
            populateCapePreview(imp, m2_imgPreview, m2_sliceSlider2, m2_sliceLabel2);

            // Auto-fill output dir
            if (m2_outputDir.isEmpty()) {
                m2_outputDir = new File(m2_inputMapPath).getParent()
                    + File.separator + "CAPE_results_"
                    + new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
                m2_lbOutputDir.setText(m2_outputDir.length() > 50
                    ? "..." + m2_outputDir.substring(m2_outputDir.length()-47) : m2_outputDir);
            }
        });

        JPanel selRow = hrow();
        selRow.add(new JLabel("Open images: "));
        selRow.add(cbOpen);
        selRow.add(Box.createHorizontalStrut(4));
        selRow.add(btnRefresh);
        selRow.add(Box.createHorizontalStrut(6));
        selRow.add(btnUse);

        p.add(selRow);
        p.add(Box.createVerticalStrut(4));
        p.add(infoSc);
        p.add(Box.createVerticalStrut(10)); sep(p); p.add(Box.createVerticalStrut(8));

        // ── OR browse from file system ────────────────────────────────────────
        p.add(sectionLabel("MANDATORY — Instance Label Map  (ZYX TIFF)"));
        p.add(Box.createVerticalStrut(4));
        JButton btnBrowse = blueBtn("Browse Label Map...");
        btnBrowse.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(m2_inputMapPath.isEmpty()
                ? System.getProperty("user.home")
                : new File(m2_inputMapPath).getParent());
            fc.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter(
                "TIFF files", "tif", "tiff"));
            if (fc.showOpenDialog(d) != JFileChooser.APPROVE_OPTION) return;
            m2_inputMapPath = fc.getSelectedFile().getAbsolutePath();
            m2_lbInputMap.setText(new File(m2_inputMapPath).getName());
            m2_lbInputMap.setForeground(new Color(0x1B5E20));
            // Load into preview tab
            ImagePlus browsedImp = IJ.openImage(m2_inputMapPath);
            if (browsedImp != null) {
                m2_currentImp = browsedImp;
                populateCapePreview(browsedImp, m2_imgPreview, m2_sliceSlider2, m2_sliceLabel2);
            }
            if (m2_outputDir.isEmpty()) {
                m2_outputDir = fc.getSelectedFile().getParent()
                    + File.separator + "CAPE_results_"
                    + new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
                m2_lbOutputDir.setText(m2_outputDir.length() > 50
                    ? "..." + m2_outputDir.substring(m2_outputDir.length()-47) : m2_outputDir);
            }
            // Auto-read calibration from any currently open image with same dims
            ImagePlus imp = WindowManager.getCurrentImage();
            if (imp != null) importCalibrationIntoSpinners(imp, m2_spVoxelX, m2_spVoxelY, m2_spVoxelZ);
        });
        JPanel row1 = hrow();
        row1.add(btnBrowse); row1.add(Box.createHorizontalStrut(8)); row1.add(m2_lbInputMap);
        p.add(row1); p.add(Box.createVerticalStrut(10)); sep(p); p.add(Box.createVerticalStrut(8));

        // ── Output directory ──────────────────────────────────────────────────
        p.add(sectionLabel("Output Directory"));
        p.add(Box.createVerticalStrut(4));
        JButton btnOut = blueBtn("Browse Output Folder...");
        btnOut.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(m2_outputDir.isEmpty()
                ? System.getProperty("user.home") : m2_outputDir);
            fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            if (fc.showOpenDialog(d) == JFileChooser.APPROVE_OPTION) {
                m2_outputDir = fc.getSelectedFile().getAbsolutePath();
                m2_lbOutputDir.setText(m2_outputDir.length() > 50
                    ? "..." + m2_outputDir.substring(m2_outputDir.length()-47) : m2_outputDir);
            }
        });
        JPanel row2 = hrow();
        row2.add(btnOut); row2.add(Box.createHorizontalStrut(8)); row2.add(m2_lbOutputDir);
        p.add(row2); p.add(Box.createVerticalStrut(10)); sep(p); p.add(Box.createVerticalStrut(8));

        // ── Voxel spacing ─────────────────────────────────────────────────────
        p.add(sectionLabel("Voxel Spacing  (µm / pixel)  — auto-filled when using 'Use Selected'"));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Voxel X (µm):", m2_spVoxelX));
        p.add(Box.createVerticalStrut(4));
        p.add(formRow("Voxel Y (µm):", m2_spVoxelY));
        p.add(Box.createVerticalStrut(4));
        p.add(formRow("Voxel Z (µm):", m2_spVoxelZ));
        p.add(Box.createVerticalStrut(12));
        JButton ok = blueBtn("OK"); ok.addActionListener(e -> d.dispose());
        JPanel br = hrow(); br.add(ok); p.add(br);
        d.add(new JScrollPane(p)); d.pack();
        d.setSize(Math.max(d.getWidth(), 560), Math.min(d.getHeight(), 700));
        d.setLocationRelativeTo(this); d.setVisible(true);
    }

    private void m2_showReferenceDialog() {
        JDialog d = popupDialog("CAPE-RFQ — Reference Direction");
        JPanel p  = formPanel();

        p.add(sectionLabel("Reference Reinforcement Direction  e_ref"));
        p.add(Box.createVerticalStrut(6));
        JTextArea hint = new JTextArea(
            "The direction fibers are expected to be aligned with.\n"
            + "Select a preset or enter a custom unit vector (will be normalised).\n"
            + "Example: Z-axis = [1,0,0]  |  X-axis = [0,0,1]");
        hint.setEditable(false); hint.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));
        hint.setBackground(new Color(0xFF, 0xF5, 0xE6));
        hint.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(C_SEC_BOR),
                BorderFactory.createEmptyBorder(4, 6, 4, 6)));
        hint.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.add(hint); p.add(Box.createVerticalStrut(8));
        p.add(formRow("Preset direction:", m2_cbRefPreset));
        p.add(Box.createVerticalStrut(8));
        p.add(sectionLabel("Custom vector  (Z, Y, X)  — used when preset = Custom"));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Component Z:", m2_spRefZ));
        p.add(Box.createVerticalStrut(4));
        p.add(formRow("Component Y:", m2_spRefY));
        p.add(Box.createVerticalStrut(4));
        p.add(formRow("Component X:", m2_spRefX));
        p.add(Box.createVerticalStrut(12));
        JButton ok = blueBtn("OK"); ok.addActionListener(e -> d.dispose());
        JPanel br = hrow(); br.add(ok); p.add(br);
        d.add(new JScrollPane(p)); d.pack();
        d.setSize(Math.max(d.getWidth(), 440), d.getHeight());
        d.setLocationRelativeTo(this); d.setVisible(true);
    }

    private void m2_showParamsDialog() {
        JDialog d = popupDialog("CAPE-RFQ — Parameters");
        JPanel p  = formPanel();

        p.add(sectionLabel("Fiber Acceptance Filters"));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Min voxels per fiber:", m2_spMinVoxels));
        p.add(Box.createVerticalStrut(4));
        p.add(formRow("Min projected length (µm):", m2_spMinProjLen));
        p.add(Box.createVerticalStrut(10)); sep(p); p.add(Box.createVerticalStrut(8));

        p.add(sectionLabel("Rogue Classification Thresholds"));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Fixed thresholds (deg, comma-separated):", m2_tfThresholds));
        p.add(Box.createVerticalStrut(8));
        JPanel cbRow = hrow(); cbRow.add(m2_cbAdaptive); p.add(cbRow);
        p.add(Box.createVerticalStrut(4));
        p.add(formRow("Adaptive k  (threshold = median + k × MAD):", m2_spAdaptiveK));
        p.add(Box.createVerticalStrut(12));
        JButton ok = blueBtn("OK"); ok.addActionListener(e -> d.dispose());
        JPanel br = hrow(); br.add(ok); p.add(br);
        d.add(new JScrollPane(p)); d.pack();
        d.setSize(Math.max(d.getWidth(), 420), d.getHeight());
        d.setLocationRelativeTo(this); d.setVisible(true);
    }

    private void m2_showPlotDialog() {
        JDialog d = popupDialog("CAPE-RFQ — Plot Settings");
        JPanel p  = formPanel();
        p.add(formRow("Histogram bins:", m2_spHistBins));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Plot DPI:",       m2_spPlotDpi));
        p.add(Box.createVerticalStrut(12));
        JButton ok = blueBtn("OK"); ok.addActionListener(e -> d.dispose());
        JPanel br = hrow(); br.add(ok); p.add(br);
        d.add(p); d.pack();
        d.setLocationRelativeTo(this); d.setVisible(true);
    }

    // ── Mode 2 run ────────────────────────────────────────────────────────────

    private void m2_onRun() {
        if (!m2_validateInputs()) return;

        // Auto-generate timestamped output folder named after the input file
        String m2_baseName = new File(m2_inputMapPath).getName().replaceFirst("\\.[^.]+$", "");
        String m2_ts = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
        m2_outputDir = new File(m2_inputMapPath).getParent() + File.separator + m2_baseName + "_run_" + m2_ts;
        m2_lbOutputDir.setText(m2_outputDir.length() > 50 ? "..." + m2_outputDir.substring(m2_outputDir.length()-47) : m2_outputDir);
        new File(m2_outputDir).mkdirs();

        m2_runningLog.setText("[CAPE] Starting CAPE-RFQ...\n[CAPE] Output: " + m2_outputDir + "\n");
        m2_progressLabel.setText("  Running...");
        m2_btnRun.setEnabled(false); m2_btnStop.setEnabled(true);

        // Determine reference direction
        double rz = (double) m2_spRefZ.getValue();
        double ry = (double) m2_spRefY.getValue();
        double rx = (double) m2_spRefX.getValue();

        // Parse thresholds
        List<Double> thrs = new ArrayList<>();
        for (String s : m2_tfThresholds.getText().split("[,;\\s]+")) {
            try { thrs.add(Double.parseDouble(s.trim())); }
            catch (NumberFormatException ignored) {}
        }
        if (thrs.isEmpty()) thrs.add(15.0);

        Consumer<String> lineCb = line -> SwingUtilities.invokeLater(() -> {
            m2_runningLog.append(line + "\n");
            m2_runningLog.setCaretPosition(m2_runningLog.getDocument().getLength());
        });
        Consumer<Boolean> doneCb = ok -> SwingUtilities.invokeLater(() -> {
            m2_btnRun.setEnabled(true); m2_btnStop.setEnabled(false);
            m2_activeRunner = null;
            if (ok) {
                m2_progressLabel.setText("  Known-Ref CAPE-RFQ complete!");
                setStatus("Known-Ref done! Results in: " + m2_outputDir);
                m2_loadResults();
                // Auto-fill compare tab Known-Ref folder
                m4_knownRefDir = m2_outputDir;
                m4_lbKnownRef.setText(m2_outputDir.length() > 45
                    ? "..." + m2_outputDir.substring(m2_outputDir.length()-42) : m2_outputDir);
                m4_lbKnownRef.setForeground(new Color(0x1B5E20));
            } else {
                m2_progressLabel.setText("  Failed. See log above.");
            }
        });

        m2_activeRunner = new CapeRunner(
            tfPythonExe.getText().trim(),
            m2_inputMapPath,
            m2_outputDir,
            (double) m2_spVoxelX.getValue(),
            (double) m2_spVoxelY.getValue(),
            (double) m2_spVoxelZ.getValue(),
            "known",           // algorithmMode
            rz, ry, rx,        // reference direction (used in known mode)
            300, 5, 0.5,       // nSphereCandidates, maxIter, convTol (not used in known mode)
            10, 5, "median",   // nSlabs, minVoxPerSlab, robustMethod
            ((Number) m2_spMinVoxels.getValue()).intValue(),
            (double) m2_spMinProjLen.getValue(),
            thrs,
            m2_cbAdaptive.isSelected(),
            (double) m2_spAdaptiveK.getValue(),
            1e-9,
            ((Number) m2_spHistBins.getValue()).intValue(),
            ((Number) m2_spPlotDpi.getValue()).intValue(),
            // Stage 2/3 audit — sensible defaults (future: expose in UI)
            "filter",   // auditMode
            0.25, 3, 3, // underegFracThr, underegMinSlabs, underegGapVoxels
            0.4, 0.3,   // overegMaxLenRatio, overegMaxVoxRatio
            50.0, 20.0, 0.5, // overegEndpointGapUm, overegAngleDeg, overegRadiusRatio
            lineCb, doneCb);
        m2_activeRunner.execute();
    }

    private boolean m2_validateInputs() {
        if (tfPythonExe.getText().trim().isEmpty()) {
            err("Python executable required.\nSet it in Input Files → Python Executable."); return false;
        }
        if (m2_inputMapPath.isEmpty() || !new File(m2_inputMapPath).exists()) {
            err("Instance label map is required.\nClick 'Input Files' to browse."); return false;
        }
        double rz = (double) m2_spRefZ.getValue();
        double ry = (double) m2_spRefY.getValue();
        double rx = (double) m2_spRefX.getValue();
        if (Math.abs(rz) + Math.abs(ry) + Math.abs(rx) < 1e-6) {
            err("Reference direction vector is zero.\nSet a non-zero direction in 'Reference Direction'."); return false;
        }
        return true;
    }

    /** Load CAPE-RFQ plots into the m2 image panels. */
    private void m2_loadResults() {
        String plots    = m2_outputDir + File.separator + "plots";
        String relPlots = plots + File.separator + "reliable_fibers";

        String[][] mapping = {
            {"cape_histogram.png",          "cape_hist"},
            {"cape_cdf.png",                "cape_cdf"},
            {"cape_threshold_summary.png",  "cape_bar"},
            {"scatter_length_vs_theta.png", "cape_scatter_len"},
            {"scatter_volume_vs_theta.png", "cape_scatter_vol"},
            {"cape_3d_severity.png",        "cape_3d"},
        };
        for (String[] entry : mapping) {
            File f = new File(plots, entry[0]);
            if (!f.exists()) f = new File(m2_outputDir, entry[0]);
            if (!f.exists()) continue;
            try { BufferedImage img = ImageIO.read(f); if (img != null) { m2_rawImages.put(entry[1], img); m2_rescalePlot(entry[1]); } }
            catch (IOException ignored) {}
        }

        // Reliable-fibers subfolder
        String[][] relMapping = {
            {"cape_histogram_reliable_fibers.png",      "cape_rel_hist"},
            {"cape_cdf_reliable_fibers.png",            "cape_rel_cdf"},
            {"cape_rogue_fractions_reliable_fibers.png","cape_rel_bar"},
        };
        for (String[] entry : relMapping) {
            File f = new File(relPlots, entry[0]);
            if (!f.exists()) continue;
            try { BufferedImage img = ImageIO.read(f); if (img != null) { m2_rawImages.put(entry[1], img); m2_rescalePlot(entry[1]); } }
            catch (IOException ignored) {}
        }
    }

    /** Import calibration into mode-2 voxel spinners. */
    private void importCalibrationIntoSpinners(ij.ImagePlus imp,
            JSpinner spX, JSpinner spY, JSpinner spZ) {
        if (imp == null) return;
        ij.measure.Calibration cal = imp.getCalibration();
        if (cal == null) return;
        double sc = unitScale(cal.getUnit());
        if (cal.pixelWidth  > 0) setSpinner(spX, cal.pixelWidth  * sc);
        if (cal.pixelHeight > 0) setSpinner(spY, cal.pixelHeight * sc);
        if (cal.pixelDepth  > 0) setSpinner(spZ, cal.pixelDepth  * sc);
    }

    private JLabel shorten2(String path) {
        JLabel l = new JLabel(path.length() <= 50 ? path : "..." + path.substring(path.length() - 47));
        l.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));
        l.setForeground(new Color(0x444444));
        return l;
    }

    // ════════════════════════════════════════════════════════════════════════
    //  MODE 3 — SELF-REFERENCED CAPE-RFQ TAB
    // ════════════════════════════════════════════════════════════════════════

    private JPanel buildSelfRefTab() {
        JPanel root = new JPanel(new BorderLayout());
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,
                m3_buildSidebar(), m3_buildResultsPanel());
        split.setDividerLocation(175); split.setDividerSize(4); split.setResizeWeight(0.0);
        root.add(split, BorderLayout.CENTER);
        root.add(m3_buildLogPanel(), BorderLayout.SOUTH);
        return root;
    }

    private JPanel m3_buildSidebar() {
        JPanel p = new JPanel(new BorderLayout());
        p.setBackground(C_SIDE_BG); p.setPreferredSize(new Dimension(175, 0));
        JLabel title = new JLabel("  Self-Ref CAPE", SwingConstants.LEFT);
        title.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
        title.setForeground(Color.WHITE); title.setBackground(Color.BLACK);
        title.setOpaque(true); title.setBorder(BorderFactory.createEmptyBorder(4,8,4,8));
        JPanel nav = new JPanel(); nav.setLayout(new BoxLayout(nav, BoxLayout.Y_AXIS));
        nav.setBackground(C_SIDE_BG); nav.setBorder(BorderFactory.createEmptyBorder(10,8,8,8));
        nav.add(navBtn("Input Files",           () -> m3_showInputDialog()));
        nav.add(Box.createVerticalStrut(8));
        nav.add(navBtn("Self-Ref\nParameters",  () -> m3_showSelfRefParamsDialog()));
        nav.add(Box.createVerticalStrut(8));
        nav.add(navBtn("CAPE\nParameters",      () -> m3_showCapeParamsDialog()));
        nav.add(Box.createVerticalStrut(8));
        nav.add(navBtn("Plot Settings",         () -> m3_showPlotDialog()));

        // ── Slice Navigation ──────────────────────────────────────────────────
        nav.add(Box.createVerticalStrut(12));
        nav.add(new JSeparator()); nav.add(Box.createVerticalStrut(4));
        JLabel m3SliceHdr = new JLabel("  Slice Navigation", SwingConstants.LEFT);
        m3SliceHdr.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 9));
        m3SliceHdr.setForeground(C_LBL); m3SliceHdr.setAlignmentX(Component.LEFT_ALIGNMENT);
        m3_sideSliceLabel.setForeground(C_LBL);
        m3_sideSliceLabel.setFont(new Font(Font.MONOSPACED, Font.BOLD, 9));
        m3_sideSliceLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        m3_sideSliceSlider.setBackground(C_SIDE_BG);
        m3_sideSliceSlider.setPaintTicks(false); m3_sideSliceSlider.setPaintLabels(false);
        m3_sideSliceSlider.setMaximumSize(new Dimension(Integer.MAX_VALUE, 16));
        m3_sideSliceSlider.setAlignmentX(Component.LEFT_ALIGNMENT);
        nav.add(m3SliceHdr); nav.add(m3_sideSliceLabel);
        nav.add(Box.createVerticalStrut(2)); nav.add(m3_sideSliceSlider);
        m3_sideSliceSlider.addChangeListener(e -> {
            if (m3_sliderSync) return;
            m3_sliderSync = true;
            int v = m3_sideSliceSlider.getValue();
            m3_sideSliceLabel.setText("  " + v + " / " + m3_sideSliceSlider.getMaximum() + "  ");
            m3_sliceSlider3.setValue(v);
            m3_sliderSync = false;
        });

        JButton btnRun3  = new JButton("  Run Self-Ref  ");
        JButton btnStop3 = new JButton("Stop");
        btnRun3.setBackground(C_BTN_RUN); btnRun3.setForeground(Color.WHITE);
        btnRun3.setOpaque(true); btnRun3.setFocusPainted(false);
        btnRun3.setFont(btnRun3.getFont().deriveFont(Font.BOLD, 11f));
        btnStop3.setEnabled(false);
        m3_btnRun = btnRun3; m3_btnStop = btnStop3;
        m3_progressLabel = new JLabel("  Ready.", SwingConstants.LEFT);
        m3_progressLabel.setForeground(C_LBL);
        m3_progressLabel.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));
        btnRun3.addActionListener(e -> m3_onRun());
        btnStop3.addActionListener(e -> {
            if (m3_activeRunner != null) { m3_activeRunner.stopProcess(); m3_activeRunner = null; }
            m3_btnRun.setEnabled(true); m3_btnStop.setEnabled(false);
            m3_progressLabel.setText("  Stopped.");
        });
        // Run/Stop stacked vertically full-width — matches Centerline sidebar layout
        nav.add(Box.createVerticalStrut(16));
        nav.add(new JSeparator()); nav.add(Box.createVerticalStrut(8));
        btnRun3.setMaximumSize(new Dimension(Integer.MAX_VALUE, 32));
        btnStop3.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
        btnRun3.setAlignmentX(Component.CENTER_ALIGNMENT);
        btnStop3.setAlignmentX(Component.CENTER_ALIGNMENT);
        nav.add(btnRun3); nav.add(Box.createVerticalStrut(4)); nav.add(btnStop3);
        m3_progressLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        nav.add(Box.createVerticalStrut(6)); nav.add(m3_progressLabel);

        p.add(title, BorderLayout.NORTH);
        p.add(nav,   BorderLayout.CENTER);
        return p;
    }

    private JPanel m3_buildResultsPanel() {
        JTabbedPane tabs = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.WRAP_TAB_LAYOUT);
        tabs.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 10));

        // Tab 0: Instance Map preview (default)
        tabs.addTab("Instance Map",
            buildCapePreviewPanel(m3_imgPreview, m3_sliceSlider3, m3_sliceLabel3,
                "<html><center><br><b>Self-Ref CAPE-RFQ</b><br><br>"
                + "Select an image via <b>Input Files</b><br>to preview it here.</center></html>"));

        // Result tabs (populated after running)
        for (String[] e : new String[][]{
                {"m3_hist","Histogram"}, {"m3_cdf","CDF"}, {"m3_bar","Thresh.Bar"},
                {"m3_slen","Len vs θ"}, {"m3_svol","Vol vs θ"}, {"m3_3d","3D Severity"}})
            tabs.addTab(e[1], m3_buildImgPanel(e[0]));

        // Reliable Fibers — nested sub-tab panel
        tabs.addTab("Reliable Fibers", m3_buildReliablePanel());

        // Style Instance Map tab distinctly
        tabs.setBackgroundAt(0, C_SUB_ACT); tabs.setForegroundAt(0, Color.WHITE);
        tabs.setToolTipTextAt(0, "Shows the loaded label-map slice preview.");
        // Style Reliable Fibers tab (purple)
        int relIdx3 = tabs.getTabCount() - 1;
        tabs.setBackgroundAt(relIdx3, new Color(0x6A, 0x1B, 0x9A));
        tabs.setForegroundAt(relIdx3, Color.WHITE);
        tabs.setToolTipTextAt(relIdx3, "Plots computed on integrity-audit reliable fibers only.");
        tabs.addChangeListener(e -> {
            colorSubTabs(tabs);
            tabs.setBackgroundAt(0, C_SUB_ACT); tabs.setForegroundAt(0, Color.WHITE);
            tabs.setBackgroundAt(tabs.getTabCount()-1, new Color(0x6A, 0x1B, 0x9A));
            tabs.setForegroundAt(tabs.getTabCount()-1, Color.WHITE);
            SwingUtilities.invokeLater(() -> new java.util.ArrayList<>(m3_rawImages.keySet()).forEach(this::m3_rescalePlot));
        });
        tabs.setSelectedIndex(0);

        JPanel root = new JPanel(new BorderLayout()); root.add(tabs, BorderLayout.CENTER); return root;
    }

    private JPanel m3_buildImgPanel(String key) {
        JLabel dummy = new JLabel(); dummy.setBounds(0,0,1,1);
        m3_imgLabels.put(key, dummy);
        JPanel panel = new JPanel(null) {
            @Override protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                BufferedImage raw = m3_rawImages.get(key);
                if (raw != null) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    double s = Math.min((double)getWidth()/raw.getWidth(), (double)getHeight()/raw.getHeight());
                    int w = Math.max(1,(int)(raw.getWidth()*s)), h = Math.max(1,(int)(raw.getHeight()*s));
                    g2.drawImage(raw,(getWidth()-w)/2,(getHeight()-h)/2,w,h,null); g2.dispose();
                } else {
                    g.setColor(Color.GRAY); g.setFont(new Font(Font.SANS_SERIF,Font.ITALIC,13));
                    FontMetrics fm = g.getFontMetrics(); String t = "Run Self-Ref CAPE-RFQ to see this plot.";
                    g.drawString(t,(getWidth()-fm.stringWidth(t))/2, getHeight()/2);
                }
            }
        };
        panel.setBackground(Color.WHITE); panel.add(dummy);
        return panel;
    }

    private void m3_rescalePlot(String key) {
        JLabel lbl = m3_imgLabels.get(key);
        if (lbl != null && lbl.getParent() != null) lbl.getParent().repaint();
    }

    /** Nested tab panel showing reliable-fiber-only plots (Self-Ref). */
    private JPanel m3_buildReliablePanel() {
        JTabbedPane inner = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.WRAP_TAB_LAYOUT);
        inner.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 10));
        for (String[] e : new String[][]{
                {"m3_rel_hist", "Histogram"},
                {"m3_rel_cdf",  "CDF"},
                {"m3_rel_bar",  "Rogue %"},
        }) inner.addTab(e[1], m3_buildImgPanel(e[0]));
        colorSubTabs(inner);

        JPanel wrap = new JPanel(new BorderLayout());
        JLabel banner = new JLabel(
            "  Reliable Fibers Only — labels flagged by the Instance Integrity Audit are excluded",
            SwingConstants.LEFT);
        banner.setFont(new Font(Font.SANS_SERIF, Font.ITALIC, 11));
        banner.setForeground(Color.WHITE);
        banner.setBackground(new Color(0x6A, 0x1B, 0x9A));
        banner.setOpaque(true);
        banner.setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 10));
        wrap.add(banner, BorderLayout.NORTH);
        wrap.add(inner,  BorderLayout.CENTER);
        return wrap;
    }

    private JPanel m3_buildLogPanel() {
        m3_runningLog = new JTextArea();
        m3_runningLog.setEditable(false); m3_runningLog.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        m3_runningLog.setBackground(C_LOG_BG); m3_runningLog.setForeground(C_LOG_FG);
        m3_runningLog.setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 10));
        m3_runningLog.setText("Self-Ref CAPE-RFQ output will appear here...\n");
        return buildLogPanel(m3_runningLog);
    }

    // ── Mode 3 setting dialogs ────────────────────────────────────────────────

    private void m3_showInputDialog() {
        JDialog d = popupDialog("Self-Ref CAPE-RFQ — Input Files");
        JPanel p  = formPanel();
        // Same structure as Mode 2 but for m3_ fields
        p.add(sectionLabel("Open Fiji Image"));  p.add(Box.createVerticalStrut(4));
        JComboBox<String> cbOpen = new JComboBox<>(); cbOpen.addItem("-- select --");
        for (String t : WindowManager.getImageTitles()) cbOpen.addItem(t);
        cbOpen.setMaximumSize(new Dimension(300, 26));
        JButton btnRef = blueBtn("Refresh"); btnRef.addActionListener(e -> { String sel=(String)cbOpen.getSelectedItem(); cbOpen.removeAllItems(); cbOpen.addItem("-- select --"); for (String t:WindowManager.getImageTitles()) cbOpen.addItem(t); if(sel!=null) cbOpen.setSelectedItem(sel); });
        JButton btnUse = blueBtn("Use Selected ▼");
        btnUse.addActionListener(e -> {
            String title=(String)cbOpen.getSelectedItem(); if(title==null||title.startsWith("--")) { JOptionPane.showMessageDialog(d,"Select an image first.","No Selection",JOptionPane.WARNING_MESSAGE); return; }
            ImagePlus imp=WindowManager.getImage(title); if(imp==null) return;
            FileInfo fi=imp.getOriginalFileInfo();
            if(fi==null||fi.fileName==null) { JOptionPane.showMessageDialog(d,"No file path. Save first.","No Path",JOptionPane.WARNING_MESSAGE); return; }
            m3_inputMapPath=fi.directory+fi.fileName; m3_lbInputMap.setText(new File(m3_inputMapPath).getName()); m3_lbInputMap.setForeground(new Color(0x1B5E20));
            importCalibrationIntoSpinners(imp, m3_spVoxelX, m3_spVoxelY, m3_spVoxelZ);
            // Update Instance Map preview
            m3_currentImp = imp;
            populateCapePreview(imp, m3_imgPreview, m3_sliceSlider3, m3_sliceLabel3);
            if (m3_outputDir.isEmpty()) { m3_outputDir=new File(m3_inputMapPath).getParent()+File.separator+"CAPE_SelfRef_"+new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date()); m3_lbOutputDir.setText(m3_outputDir.length()>45?"..."+m3_outputDir.substring(m3_outputDir.length()-42):m3_outputDir); }
        });
        JPanel selRow=hrow(); selRow.add(new JLabel("Open images: ")); selRow.add(cbOpen); selRow.add(Box.createHorizontalStrut(4)); selRow.add(btnRef); selRow.add(Box.createHorizontalStrut(4)); selRow.add(btnUse);
        p.add(selRow); p.add(Box.createVerticalStrut(10)); sep(p); p.add(Box.createVerticalStrut(8));
        p.add(sectionLabel("MANDATORY — Instance Label Map")); p.add(Box.createVerticalStrut(4));
        JButton btnBrowse=blueBtn("Browse Label Map...");
        btnBrowse.addActionListener(e -> {
            JFileChooser fc=new JFileChooser(m3_inputMapPath.isEmpty()?System.getProperty("user.home"):new File(m3_inputMapPath).getParent());
            fc.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("TIFF files","tif","tiff"));
            if(fc.showOpenDialog(d)!=JFileChooser.APPROVE_OPTION) return;
            m3_inputMapPath=fc.getSelectedFile().getAbsolutePath();
            m3_lbInputMap.setText(fc.getSelectedFile().getName()); m3_lbInputMap.setForeground(new Color(0x1B5E20));
            // Load into preview tab
            ImagePlus browsedImp3 = IJ.openImage(m3_inputMapPath);
            if (browsedImp3 != null) { m3_currentImp=browsedImp3; populateCapePreview(browsedImp3, m3_imgPreview, m3_sliceSlider3, m3_sliceLabel3); }
            if(m3_outputDir.isEmpty()){m3_outputDir=fc.getSelectedFile().getParent()+File.separator+"CAPE_SelfRef_"+new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date()); m3_lbOutputDir.setText(m3_outputDir.length()>45?"..."+m3_outputDir.substring(m3_outputDir.length()-42):m3_outputDir);}
        });
        JPanel row1=hrow(); row1.add(btnBrowse); row1.add(Box.createHorizontalStrut(8)); row1.add(m3_lbInputMap); p.add(row1); p.add(Box.createVerticalStrut(10)); sep(p); p.add(Box.createVerticalStrut(8));
        p.add(sectionLabel("Output Directory")); p.add(Box.createVerticalStrut(4));
        JButton btnOut=blueBtn("Browse Output Folder..."); btnOut.addActionListener(e -> { JFileChooser fc=new JFileChooser(m3_outputDir.isEmpty()?System.getProperty("user.home"):m3_outputDir); fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY); if(fc.showOpenDialog(d)==JFileChooser.APPROVE_OPTION){m3_outputDir=fc.getSelectedFile().getAbsolutePath(); m3_lbOutputDir.setText(m3_outputDir.length()>45?"..."+m3_outputDir.substring(m3_outputDir.length()-42):m3_outputDir);} });
        JPanel row2=hrow(); row2.add(btnOut); row2.add(Box.createHorizontalStrut(8)); row2.add(m3_lbOutputDir); p.add(row2); p.add(Box.createVerticalStrut(10)); sep(p); p.add(Box.createVerticalStrut(8));
        p.add(sectionLabel("Voxel Spacing  (µm)")); p.add(Box.createVerticalStrut(6));
        p.add(formRow("X:", m3_spVoxelX)); p.add(Box.createVerticalStrut(4)); p.add(formRow("Y:", m3_spVoxelY)); p.add(Box.createVerticalStrut(4)); p.add(formRow("Z:", m3_spVoxelZ));
        p.add(Box.createVerticalStrut(12)); JButton ok=blueBtn("OK"); ok.addActionListener(e->d.dispose()); JPanel br=hrow(); br.add(ok); p.add(br);
        d.add(new JScrollPane(p)); d.pack(); d.setSize(Math.max(d.getWidth(),540),Math.min(d.getHeight(),700)); d.setLocationRelativeTo(this); d.setVisible(true);
    }

    private void m3_showSelfRefParamsDialog() {
        JDialog d = popupDialog("Self-Ref CAPE-RFQ — Self-Reference Parameters");
        JPanel p  = formPanel();
        p.add(sectionLabel("Sphere Sampling")); p.add(Box.createVerticalStrut(6));
        p.add(formRow("Candidate directions:", m3_spNCandidates));
        p.add(Box.createVerticalStrut(4));
        JTextArea hint=new JTextArea("Uniformly sampled unit directions on the upper hemisphere.\nMore candidates = better coverage, slower runtime.");
        hint.setEditable(false); hint.setFont(new Font(Font.MONOSPACED,Font.PLAIN,10)); hint.setBackground(new Color(0xFF,0xF5,0xE6)); hint.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(C_SEC_BOR),BorderFactory.createEmptyBorder(4,6,4,6))); hint.setAlignmentX(Component.LEFT_ALIGNMENT); p.add(hint); p.add(Box.createVerticalStrut(10)); sep(p); p.add(Box.createVerticalStrut(8));
        p.add(sectionLabel("Iterative Refinement")); p.add(Box.createVerticalStrut(6));
        p.add(formRow("Max iterations:", m3_spMaxIter)); p.add(Box.createVerticalStrut(4));
        p.add(formRow("Convergence tolerance (deg):", m3_spConvTol));
        p.add(Box.createVerticalStrut(10)); sep(p); p.add(Box.createVerticalStrut(8));
        p.add(sectionLabel("Cross-Section Correction  B_i")); p.add(Box.createVerticalStrut(6));
        p.add(formRow("Number of axial slabs:", m3_spNSlabs)); p.add(Box.createVerticalStrut(4));
        p.add(formRow("Min voxels per slab:", m3_spMinVoxPerSlab)); p.add(Box.createVerticalStrut(4));
        p.add(formRow("Robust aggregate method:", m3_cbRobustMethod));
        p.add(Box.createVerticalStrut(12)); JButton ok=blueBtn("OK"); ok.addActionListener(e->d.dispose()); JPanel br=hrow(); br.add(ok); p.add(br);
        d.add(new JScrollPane(p)); d.pack(); d.setSize(Math.max(d.getWidth(),440),d.getHeight()); d.setLocationRelativeTo(this); d.setVisible(true);
    }

    private void m3_showCapeParamsDialog() {
        JDialog d = popupDialog("Self-Ref CAPE-RFQ — CAPE Parameters");
        JPanel p  = formPanel();
        p.add(sectionLabel("Fiber Acceptance Filters")); p.add(Box.createVerticalStrut(6));
        p.add(formRow("Min voxels per fiber:", m3_spMinVoxels)); p.add(Box.createVerticalStrut(4));
        p.add(formRow("Min projected length (µm):", m3_spMinProjLen));
        p.add(Box.createVerticalStrut(10)); sep(p); p.add(Box.createVerticalStrut(8));
        p.add(sectionLabel("Rogue Classification")); p.add(Box.createVerticalStrut(6));
        p.add(formRow("Fixed thresholds (deg):", m3_tfThresholds)); p.add(Box.createVerticalStrut(8));
        JPanel cbRow=hrow(); cbRow.add(m3_cbAdaptive); p.add(cbRow); p.add(Box.createVerticalStrut(4));
        p.add(formRow("Adaptive k:", m3_spAdaptiveK));
        p.add(Box.createVerticalStrut(12)); JButton ok=blueBtn("OK"); ok.addActionListener(e->d.dispose()); JPanel br=hrow(); br.add(ok); p.add(br);
        d.add(new JScrollPane(p)); d.pack(); d.setSize(Math.max(d.getWidth(),420),d.getHeight()); d.setLocationRelativeTo(this); d.setVisible(true);
    }

    private void m3_showPlotDialog() {
        JDialog d=popupDialog("Self-Ref CAPE-RFQ — Plot Settings"); JPanel p=formPanel();
        p.add(formRow("Histogram bins:", m3_spHistBins)); p.add(Box.createVerticalStrut(6));
        p.add(formRow("Plot DPI:", m3_spPlotDpi)); p.add(Box.createVerticalStrut(12));
        JButton ok=blueBtn("OK"); ok.addActionListener(e->d.dispose()); JPanel br=hrow(); br.add(ok); p.add(br);
        d.add(p); d.pack(); d.setLocationRelativeTo(this); d.setVisible(true);
    }

    private void m3_onRun() {
        if (tfPythonExe.getText().trim().isEmpty()) { err("Python executable required."); return; }
        if (m3_inputMapPath.isEmpty() || !new File(m3_inputMapPath).exists()) { err("Instance label map required.\nClick 'Input Files'."); return; }

        // Auto-generate timestamped output folder named after the input file
        String m3_baseName = new File(m3_inputMapPath).getName().replaceFirst("\\.[^.]+$", "");
        String m3_ts = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
        m3_outputDir = new File(m3_inputMapPath).getParent() + File.separator + m3_baseName + "_run_" + m3_ts;
        m3_lbOutputDir.setText(m3_outputDir.length() > 45 ? "..." + m3_outputDir.substring(m3_outputDir.length()-42) : m3_outputDir);
        new File(m3_outputDir).mkdirs();

        m3_runningLog.setText("[CAPE] Self-Ref starting...\n[CAPE] Output: " + m3_outputDir + "\n");
        m3_progressLabel.setText("  Running...");
        m3_btnRun.setEnabled(false); m3_btnStop.setEnabled(true);

        List<Double> thrs = new ArrayList<>();
        for (String s : m3_tfThresholds.getText().split("[,;\\s]+")) { try { thrs.add(Double.parseDouble(s.trim())); } catch (NumberFormatException ignored) {} }
        if (thrs.isEmpty()) thrs.add(15.0);

        Consumer<String>  lineCb = line -> SwingUtilities.invokeLater(() -> { m3_runningLog.append(line+"\n"); m3_runningLog.setCaretPosition(m3_runningLog.getDocument().getLength()); });
        Consumer<Boolean> doneCb = ok  -> SwingUtilities.invokeLater(() -> {
            m3_btnRun.setEnabled(true); m3_btnStop.setEnabled(false); m3_activeRunner = null;
            if (ok) {
                m3_progressLabel.setText("  Self-Ref CAPE-RFQ complete!");
                setStatus("Self-Ref done! Results in: " + m3_outputDir);
                m3_loadResults();
                // Auto-fill compare tab Self-Ref folder
                m4_selfRefDir = m3_outputDir;
                m4_lbSelfRef.setText(m3_outputDir.length()>45?"..."+m3_outputDir.substring(m3_outputDir.length()-42):m3_outputDir);
                m4_lbSelfRef.setForeground(new Color(0x1B5E20));
            } else { m3_progressLabel.setText("  Failed. See log above."); }
        });

        m3_activeRunner = new CapeRunner(
            tfPythonExe.getText().trim(),
            m3_inputMapPath, m3_outputDir,
            (double)m3_spVoxelX.getValue(), (double)m3_spVoxelY.getValue(), (double)m3_spVoxelZ.getValue(),
            "self",           // algorithmMode
            0.0, 0.0, 1.0,    // ref direction unused in self mode
            ((Number)m3_spNCandidates.getValue()).intValue(),
            ((Number)m3_spMaxIter.getValue()).intValue(),
            (double)m3_spConvTol.getValue(),
            ((Number)m3_spNSlabs.getValue()).intValue(),
            ((Number)m3_spMinVoxPerSlab.getValue()).intValue(),
            (String)m3_cbRobustMethod.getSelectedItem(),
            ((Number)m3_spMinVoxels.getValue()).intValue(),
            (double)m3_spMinProjLen.getValue(),
            thrs,
            m3_cbAdaptive.isSelected(), (double)m3_spAdaptiveK.getValue(),
            1e-9,
            ((Number)m3_spHistBins.getValue()).intValue(),
            ((Number)m3_spPlotDpi.getValue()).intValue(),
            // Stage 2/3 audit — sensible defaults
            "filter",
            0.25, 3, 3,
            0.4, 0.3,
            50.0, 20.0, 0.5,
            lineCb, doneCb);
        m3_activeRunner.execute();
    }

    private void m3_loadResults() {
        String plots    = m3_outputDir + File.separator + "plots";
        String relPlots = plots + File.separator + "reliable_fibers";

        String[][] mapping = {
            {"cape_histogram.png","m3_hist"}, {"cape_cdf.png","m3_cdf"},
            {"cape_threshold_summary.png","m3_bar"},
            {"scatter_length_vs_theta.png","m3_slen"}, {"scatter_volume_vs_theta.png","m3_svol"},
            {"cape_3d_severity.png","m3_3d"}
        };
        for (String[] e : mapping) {
            File f = new File(plots, e[0]); if (!f.exists()) f = new File(m3_outputDir, e[0]); if (!f.exists()) continue;
            try { BufferedImage img = ImageIO.read(f); if (img==null) continue; m3_rawImages.put(e[1],img); m3_rescalePlot(e[1]); } catch (IOException ignored) {}
        }

        // Reliable-fibers subfolder
        String[][] relMapping = {
            {"cape_histogram_reliable_fibers.png",      "m3_rel_hist"},
            {"cape_cdf_reliable_fibers.png",            "m3_rel_cdf"},
            {"cape_rogue_fractions_reliable_fibers.png","m3_rel_bar"},
        };
        for (String[] e : relMapping) {
            File f = new File(relPlots, e[0]); if (!f.exists()) continue;
            try { BufferedImage img = ImageIO.read(f); if (img==null) continue; m3_rawImages.put(e[1],img); m3_rescalePlot(e[1]); } catch (IOException ignored) {}
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    //  MODE 4 — COMPARATIVE ANALYSIS TAB
    // ════════════════════════════════════════════════════════════════════════

    private JPanel buildCompareTab() {
        JPanel root = new JPanel(new BorderLayout());
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,
                m4_buildSidebar(), m4_buildResultsPanel());
        split.setDividerLocation(175); split.setDividerSize(4); split.setResizeWeight(0.0);
        root.add(split, BorderLayout.CENTER);
        root.add(m4_buildLogPanel(), BorderLayout.SOUTH);
        return root;
    }

    private JPanel m4_buildSidebar() {
        JPanel p = new JPanel(new BorderLayout()); p.setBackground(C_SIDE_BG); p.setPreferredSize(new Dimension(175,0));
        JLabel title = new JLabel("  Compare", SwingConstants.LEFT);
        title.setFont(new Font(Font.SANS_SERIF,Font.BOLD,11)); title.setForeground(Color.WHITE);
        title.setBackground(Color.BLACK); title.setOpaque(true); title.setBorder(BorderFactory.createEmptyBorder(4,8,4,8));
        JPanel nav = new JPanel(); nav.setLayout(new BoxLayout(nav, BoxLayout.Y_AXIS));
        nav.setBackground(C_SIDE_BG); nav.setBorder(BorderFactory.createEmptyBorder(10,8,8,8));
        nav.add(navBtn("Input Folders",     () -> m4_showInputDialog()));
        nav.add(Box.createVerticalStrut(8));
        nav.add(navBtn("Plot Settings",     () -> m4_showPlotDialog()));
        JButton btnRun4  = new JButton("  Run Compare  ");
        JButton btnStop4 = new JButton("Stop");
        btnRun4.setBackground(C_BTN_RUN); btnRun4.setForeground(Color.WHITE);
        btnRun4.setOpaque(true); btnRun4.setFocusPainted(false);
        btnRun4.setFont(btnRun4.getFont().deriveFont(Font.BOLD,11f)); btnStop4.setEnabled(false);
        m4_btnRun = btnRun4; m4_btnStop = btnStop4;
        JLabel m4_prog = new JLabel("  Ready.",SwingConstants.LEFT);
        m4_prog.setForeground(C_HDR_SUB); m4_prog.setFont(new Font(Font.MONOSPACED,Font.PLAIN,10));
        btnRun4.addActionListener(e -> m4_onRun());
        btnStop4.addActionListener(e -> { if(m4_activeRunner!=null){m4_activeRunner.stopProcess();m4_activeRunner=null;} btnRun4.setEnabled(true); btnStop4.setEnabled(false); m4_prog.setText("  Stopped."); });
        JPanel btnRow=new JPanel(new FlowLayout(FlowLayout.CENTER,4,4)); btnRow.setBackground(C_SIDE_BG); btnRow.add(btnRun4); btnRow.add(btnStop4);
        JPanel infoBox = new JPanel(); infoBox.setLayout(new BoxLayout(infoBox, BoxLayout.Y_AXIS)); infoBox.setBackground(C_SIDE_BG); infoBox.setBorder(BorderFactory.createEmptyBorder(6,6,6,6));
        JLabel info = new JLabel("<html><font color='#F0D8A8' size='2'>Run Known-Ref and Self-Ref<br>first to auto-fill folders.</font></html>"); infoBox.add(info);
        JPanel bottom=new JPanel(new BorderLayout()); bottom.setBackground(C_SIDE_BG);
        bottom.add(infoBox, BorderLayout.NORTH); bottom.add(btnRow, BorderLayout.CENTER); bottom.add(m4_prog, BorderLayout.SOUTH);
        p.add(title, BorderLayout.NORTH); p.add(nav, BorderLayout.CENTER); p.add(bottom, BorderLayout.SOUTH);
        return p;
    }

    private JPanel m4_buildResultsPanel() {
        JTabbedPane tabs = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.WRAP_TAB_LAYOUT);
        tabs.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 10));

        // Tab 0: Instructions / status (default — no single image to preview here)
        JPanel welcomePanel = new JPanel(new BorderLayout());
        welcomePanel.setBackground(C_PREV_BG);
        JTextArea txt = new JTextArea(
            "\n  Comparative Analysis\n"
            + "  ──────────────────────────────────────────────\n\n"
            + "  Step 1  Run  Known-Ref CAPE-RFQ  (Tab 1)\n"
            + "  Step 2  Run  Self-Ref CAPE-RFQ   (Tab 2)\n"
            + "  Step 3  Run  PCA Misalignment     (Tab 3)   [optional]\n\n"
            + "  The output folders are auto-filled after each run.\n\n"
            + "  Then click  [Run Compare]  in the sidebar →\n\n"
            + "  Result tabs will appear on the right once the\n"
            + "  comparative analysis completes.\n");
        txt.setEditable(false);
        txt.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));
        txt.setBackground(C_PREV_BG);
        txt.setForeground(C_HDR_SUB);
        txt.setBorder(BorderFactory.createEmptyBorder(20, 20, 20, 20));
        welcomePanel.add(txt, BorderLayout.CENTER);
        tabs.addTab("Overview", welcomePanel);

        // Result tabs (populated after running)
        for (String[] e : new String[][]{
                {"m4_hist",    "Histogram"},
                {"m4_cdf",     "CDF"},
                {"m4_violin",  "Violin"},
                {"m4_bar",     "Rogue Fractions"},
                {"m4_scatter", "CAPE Scatter"},
                {"m4_stats",   "Statistics"}})
            tabs.addTab(e[1], m4_buildImgPanel(e[0]));

        // Style Overview tab distinctly
        tabs.setBackgroundAt(0, C_SUB_ACT); tabs.setForegroundAt(0, Color.WHITE);
        tabs.addChangeListener(e -> {
            colorSubTabs(tabs);
            tabs.setBackgroundAt(0, C_SUB_ACT); tabs.setForegroundAt(0, Color.WHITE);
            SwingUtilities.invokeLater(() -> new java.util.ArrayList<>(m4_rawImages.keySet()).forEach(this::m4_rescalePlot));
        });
        tabs.setSelectedIndex(0);

        JPanel root=new JPanel(new BorderLayout()); root.add(tabs, BorderLayout.CENTER); return root;
    }

    private JPanel m4_buildImgPanel(String key) {
        JLabel dummy=new JLabel(); dummy.setBounds(0,0,1,1);
        m4_imgLabels.put(key,dummy);
        JPanel panel=new JPanel(null) {
            @Override protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                BufferedImage raw=m4_rawImages.get(key);
                if(raw!=null) {
                    Graphics2D g2=(Graphics2D)g.create();
                    g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    double s=Math.min((double)getWidth()/raw.getWidth(),(double)getHeight()/raw.getHeight());
                    int w=Math.max(1,(int)(raw.getWidth()*s)),h=Math.max(1,(int)(raw.getHeight()*s));
                    g2.drawImage(raw,(getWidth()-w)/2,(getHeight()-h)/2,w,h,null); g2.dispose();
                } else {
                    g.setColor(Color.GRAY); g.setFont(new Font(Font.SANS_SERIF,Font.ITALIC,13));
                    FontMetrics fm=g.getFontMetrics(); String t="Run Comparative Analysis to see this plot.";
                    g.drawString(t,(getWidth()-fm.stringWidth(t))/2, getHeight()/2);
                }
            }
        };
        panel.setBackground(Color.WHITE); panel.add(dummy);
        return panel;
    }

    private void m4_rescalePlot(String key) {
        JLabel lbl=m4_imgLabels.get(key);
        if(lbl!=null&&lbl.getParent()!=null) lbl.getParent().repaint();
    }

    private JPanel m4_buildLogPanel() {
        m4_runningLog=new JTextArea(); m4_runningLog.setEditable(false);
        m4_runningLog.setFont(new Font(Font.MONOSPACED,Font.PLAIN,11));
        m4_runningLog.setBackground(C_LOG_BG); m4_runningLog.setForeground(C_LOG_FG);
        m4_runningLog.setBorder(BorderFactory.createEmptyBorder(4,10,4,10));
        m4_runningLog.setText("Comparative Analysis output will appear here...\n");
        return buildLogPanel(m4_runningLog);
    }

    private void m4_showInputDialog() {
        JDialog d=popupDialog("Comparative Analysis — Input Folders"); JPanel p=formPanel();
        p.add(sectionLabel("Folders are auto-filled after running each algorithm tab.")); p.add(Box.createVerticalStrut(8));

        p.add(sectionLabel("Known-Reference CAPE-RFQ Output Folder")); p.add(Box.createVerticalStrut(4));
        JButton b1=blueBtn("Browse..."); b1.addActionListener(e->{JFileChooser fc=new JFileChooser(m4_knownRefDir.isEmpty()?System.getProperty("user.home"):m4_knownRefDir); fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY); if(fc.showOpenDialog(d)==JFileChooser.APPROVE_OPTION){m4_knownRefDir=fc.getSelectedFile().getAbsolutePath(); m4_lbKnownRef.setText(m4_knownRefDir.length()>45?"..."+m4_knownRefDir.substring(m4_knownRefDir.length()-42):m4_knownRefDir); m4_lbKnownRef.setForeground(new Color(0x1B5E20));}});
        JPanel r1=hrow(); r1.add(b1); r1.add(Box.createHorizontalStrut(8)); r1.add(m4_lbKnownRef); p.add(r1); p.add(Box.createVerticalStrut(10)); sep(p); p.add(Box.createVerticalStrut(8));

        p.add(sectionLabel("Self-Referenced CAPE-RFQ Output Folder")); p.add(Box.createVerticalStrut(4));
        JButton b2=blueBtn("Browse..."); b2.addActionListener(e->{JFileChooser fc=new JFileChooser(m4_selfRefDir.isEmpty()?System.getProperty("user.home"):m4_selfRefDir); fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY); if(fc.showOpenDialog(d)==JFileChooser.APPROVE_OPTION){m4_selfRefDir=fc.getSelectedFile().getAbsolutePath(); m4_lbSelfRef.setText(m4_selfRefDir.length()>45?"..."+m4_selfRefDir.substring(m4_selfRefDir.length()-42):m4_selfRefDir); m4_lbSelfRef.setForeground(new Color(0x1B5E20));}});
        JPanel r2=hrow(); r2.add(b2); r2.add(Box.createHorizontalStrut(8)); r2.add(m4_lbSelfRef); p.add(r2); p.add(Box.createVerticalStrut(10)); sep(p); p.add(Box.createVerticalStrut(8));

        p.add(sectionLabel("Misalignment (PCA/Centerline) Output Folder  (optional)")); p.add(Box.createVerticalStrut(4));
        JButton bMis=blueBtn("Browse..."); JButton bClrMis=new JButton("Clear");
        bMis.addActionListener(e->{JFileChooser fc=new JFileChooser(m4_misalignDir.isEmpty()?System.getProperty("user.home"):m4_misalignDir); fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY); if(fc.showOpenDialog(d)==JFileChooser.APPROVE_OPTION){m4_misalignDir=fc.getSelectedFile().getAbsolutePath(); m4_lbMisalign.setText(m4_misalignDir.length()>45?"..."+m4_misalignDir.substring(m4_misalignDir.length()-42):m4_misalignDir); m4_lbMisalign.setForeground(new Color(0x1B5E20));}});
        bClrMis.addActionListener(e->{m4_misalignDir=""; m4_lbMisalign.setText("not set (optional)"); m4_lbMisalign.setForeground(new Color(0x555555));});
        JPanel rMis=hrow(); rMis.add(bMis); rMis.add(Box.createHorizontalStrut(4)); rMis.add(bClrMis); rMis.add(Box.createHorizontalStrut(8)); rMis.add(m4_lbMisalign); p.add(rMis); p.add(Box.createVerticalStrut(10)); sep(p); p.add(Box.createVerticalStrut(8));

        p.add(sectionLabel("Comparison Output Folder")); p.add(Box.createVerticalStrut(4));
        JButton b3=blueBtn("Browse..."); b3.addActionListener(e->{JFileChooser fc=new JFileChooser(m4_outputDir.isEmpty()?System.getProperty("user.home"):m4_outputDir); fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY); if(fc.showOpenDialog(d)==JFileChooser.APPROVE_OPTION){m4_outputDir=fc.getSelectedFile().getAbsolutePath(); m4_lbOutputDir.setText(m4_outputDir.length()>45?"..."+m4_outputDir.substring(m4_outputDir.length()-42):m4_outputDir);}});
        JPanel r3=hrow(); r3.add(b3); r3.add(Box.createHorizontalStrut(8)); r3.add(m4_lbOutputDir); p.add(r3);

        p.add(Box.createVerticalStrut(12)); JButton ok=blueBtn("OK"); ok.addActionListener(e->d.dispose()); JPanel br=hrow(); br.add(ok); p.add(br);
        d.add(new JScrollPane(p)); d.pack(); d.setSize(Math.max(d.getWidth(),580),Math.min(d.getHeight(),700)); d.setLocationRelativeTo(this); d.setVisible(true);
    }

    private void m4_showPlotDialog() {
        JDialog d=popupDialog("Comparative Analysis — Plot Settings"); JPanel p=formPanel();
        p.add(formRow("Histogram bins:", m4_spHistBins)); p.add(Box.createVerticalStrut(6));
        p.add(formRow("Plot DPI:", m4_spPlotDpi)); p.add(Box.createVerticalStrut(12));
        JButton ok=blueBtn("OK"); ok.addActionListener(e->d.dispose()); JPanel br=hrow(); br.add(ok); p.add(br);
        d.add(p); d.pack(); d.setLocationRelativeTo(this); d.setVisible(true);
    }

    private void m4_onRun() {
        if (tfPythonExe.getText().trim().isEmpty()) { err("Python executable required."); return; }
        if (m4_knownRefDir.isEmpty()||!new File(m4_knownRefDir).exists()) { err("Known-Ref output folder not found.\nRun Known-Reference CAPE-RFQ first."); return; }
        if (m4_selfRefDir.isEmpty()||!new File(m4_selfRefDir).exists()) { err("Self-Ref output folder not found.\nRun Self-Referenced CAPE-RFQ first."); return; }
        if (m4_outputDir.isEmpty()) {
            m4_outputDir = m4_knownRefDir + File.separator + ".." + File.separator + "CAPE_Compare_" + new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
        }
        new File(m4_outputDir).mkdirs();
        m4_runningLog.setText("[COMPARE] Starting...\n[COMPARE] Known-Ref: "+m4_knownRefDir+"\n[COMPARE] Self-Ref : "+m4_selfRefDir+"\n[COMPARE] Output   : "+m4_outputDir+"\n");
        m4_btnRun.setEnabled(false); m4_btnStop.setEnabled(true);

        List<Double> thrs=new ArrayList<>(); for(String s:m4_tfThresholds.getText().split("[,;\\s]+")){try{thrs.add(Double.parseDouble(s.trim()));}catch(NumberFormatException ig){}} if(thrs.isEmpty()) thrs.add(15.0);

        Consumer<String>  lineCb = line->SwingUtilities.invokeLater(()->{m4_runningLog.append(line+"\n");m4_runningLog.setCaretPosition(m4_runningLog.getDocument().getLength());});
        Consumer<Boolean> doneCb = ok->SwingUtilities.invokeLater(()->{
            m4_btnRun.setEnabled(true); m4_btnStop.setEnabled(false); m4_activeRunner=null;
            if(ok){setStatus("Comparative Analysis complete! Results in: "+m4_outputDir); m4_loadResults();}
        });

        m4_activeRunner = new CapeCompareRunner(
            tfPythonExe.getText().trim(),
            m4_knownRefDir, m4_selfRefDir, m4_misalignDir, m4_outputDir,
            thrs,
            ((Number)m4_spHistBins.getValue()).intValue(),
            ((Number)m4_spPlotDpi.getValue()).intValue(),
            lineCb, doneCb);
        m4_activeRunner.execute();
    }

    private void m4_loadResults() {
        String plots = m4_outputDir + File.separator + "plots";
        String[][] mapping = {
            {"compare_histogram.png",                           "m4_hist"},
            {"compare_cdf.png",                                 "m4_cdf"},
            {"compare_violin.png",                              "m4_violin"},
            {"compare_rogue_fractions.png",                     "m4_bar"},
            {"compare_scatter.png",                             "m4_scatter"},
            {"compare_statistics.png",                          "m4_stats"},
        };
        for (String[] e : mapping) {
            File f=new File(plots,e[0]); if(!f.exists()) f=new File(m4_outputDir,e[0]); if(!f.exists()) continue;
            try{BufferedImage img=ImageIO.read(f); if(img==null) continue; m4_rawImages.put(e[1],img); m4_rescalePlot(e[1]);}catch(IOException ig){}
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    //  RESULTS TAB (legacy — no longer shown in main tabs, kept for compatibility)
    // ════════════════════════════════════════════════════════════════════════

    private JPanel buildResultsTab() {
        JTabbedPane tabs = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.WRAP_TAB_LAYOUT);
        tabs.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 10));

        // ── Algorithm A: Misalignment ──────────────────────────────────────
        tabs.addTab("A: Histogram",    m1_buildImgPanel("hist_pca"));
        tabs.addTab("A: CDF",          m1_buildImgPanel("cdf_pca"));
        tabs.addTab("A: Bar",          m1_buildImgPanel("bar_pca"));
        // ── Algorithm B: Misalignment ──────────────────────────────────────
        tabs.addTab("B: Histogram",    m1_buildImgPanel("hist_cl"));
        tabs.addTab("B: CDF",          m1_buildImgPanel("cdf_cl"));
        tabs.addTab("B: Bar",          m1_buildImgPanel("bar_cl"));
        tabs.addTab("B: Straightness", m1_buildImgPanel("straightness"));
        tabs.addTab("B: Waviness",     m1_buildImgPanel("waviness"));      // NEW
        // ── Combined summary plots (spec-named) ───────────────────────────
        tabs.addTab("Thr. Summary",    m1_buildImgPanel("thr_summary"));   // threshold_rogue_summary.png
        tabs.addTab("A vs B Scatter",  m1_buildImgPanel("algo_comp"));
        tabs.addTab("Δθ Histogram",    m1_buildImgPanel("delta_theta"));
        tabs.addTab("Spatial Map",     m1_buildImgPanel("spatial_map"));   // spatial_rogue_map.png
        // ── 3D Fiber Map (static + interactive) ───────────────────────────
        tabs.addTab("3D Fiber Map",    m1_build3DFiberPanel());
        // ── Orientation analysis ───────────────────────────────────────────
        tabs.addTab("Azimuthal",       m1_buildImgPanel("hist_azimuthal"));
        tabs.addTab("Polar",           m1_buildImgPanel("hist_polar"));
        tabs.addTab("Elevation",       m1_buildImgPanel("hist_elev"));
        tabs.addTab("Coherence",       m1_buildImgPanel("hist_coherence"));
        tabs.addTab("Rose Plot",       m1_buildImgPanel("rose_plot"));
        tabs.addTab("Orient. Tensor",  m1_buildImgPanel("orient_tensor"));
        // ── Tables ────────────────────────────────────────────────────────
        tabs.addTab("Stage 1 Reliability", m1_buildStage1ReliabilityPanel()); // #12
        tabs.addTab("Data Table",          m1_buildDataTablePanel());
        tabs.addTab("Statistics",          m1_buildStatsPanel());
        tabs.addTab("Orient. Summary",     m1_buildOrientSummaryPanel());

        colorSubTabs(tabs); tabs.addChangeListener(e -> colorSubTabs(tabs));

        JPanel root = new JPanel(new BorderLayout());
        root.add(tabs, BorderLayout.CENTER);
        return root;
    }

    // Mode 1 result panels
    private JPanel m1_buildImgPanel(String key) {
        JLabel dummy = new JLabel(); dummy.setBounds(0,0,1,1);
        m1_imgLabels.put(key, dummy);
        JPanel panel = new JPanel(null) {
            @Override protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                BufferedImage raw = m1_rawImages.get(key);
                if (raw != null) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    double s = Math.min((double)getWidth()/raw.getWidth(), (double)getHeight()/raw.getHeight());
                    int w = Math.max(1,(int)(raw.getWidth()*s)), h = Math.max(1,(int)(raw.getHeight()*s));
                    g2.drawImage(raw,(getWidth()-w)/2,(getHeight()-h)/2,w,h,null); g2.dispose();
                } else {
                    g.setColor(Color.GRAY); g.setFont(new Font(Font.SANS_SERIF,Font.ITALIC,13));
                    FontMetrics fm = g.getFontMetrics(); String t = "Run the pipeline to see this plot.";
                    g.drawString(t,(getWidth()-fm.stringWidth(t))/2, getHeight()/2);
                }
            }
        };
        panel.setBackground(Color.WHITE); panel.add(dummy);
        return panel;
    }

    /** 3D Fiber Map panel: static PNG + "Open Interactive 3D" button. */
    private JPanel m1_build3DFiberPanel() {
        // Image panel (same mechanism as other plots)
        JLabel imgLbl = new JLabel(
            "<html><center><br><br>"
            + "<b style='font-size:14px;color:#AAAACC'>3D Fiber Map</b><br><br>"
            + "<span style='color:gray'>Run the pipeline to generate this plot.</span><br><br>"
            + "<span style='color:#888'>Fibers drawn as axis line segments<br>"
            + "colored by misalignment angle (green=aligned, red=rogue)</span>"
            + "</center></html>",
            SwingConstants.CENTER);
        m1_imgLabels.put("fiber_3d", imgLbl);

        JPanel sc = new JPanel(new BorderLayout());
        sc.setBackground(new Color(0x0A, 0x0A, 0x1E));
        sc.add(imgLbl, BorderLayout.CENTER);
        sc.addComponentListener(new java.awt.event.ComponentAdapter() {
            public void componentResized(java.awt.event.ComponentEvent e) {
                m1_rescalePlot("fiber_3d");
            }
        });

        // Interactive button
        JButton btnInteractive = new JButton("Open Interactive 3D in Browser");
        btnInteractive.setBackground(new Color(0x8B, 0x63, 0x40));
        btnInteractive.setForeground(Color.WHITE);
        btnInteractive.setOpaque(true);
        btnInteractive.setFocusPainted(false);
        btnInteractive.setFont(btnInteractive.getFont().deriveFont(Font.BOLD, 12f));
        btnInteractive.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        btnInteractive.setToolTipText(
            "Opens fiber_3d_interactive.html in your default browser.\n"
            + "Requires plotly (pip install plotly). Rotate, zoom, hover for fiber details.");
        btnInteractive.addActionListener(e -> {
            File html = new File(m1_outputDir
                + File.separator + "plots"
                + File.separator + "fiber_3d_interactive.html");
            if (!html.exists()) {
                JOptionPane.showMessageDialog(this,
                    "<html><b>Interactive 3D file not found.</b><br><br>"
                    + "This feature requires the <b>plotly</b> library:<br>"
                    + "<tt>  pip install plotly</tt><br><br>"
                    + "After installing plotly, re-run the pipeline.<br>"
                    + "The static 4-view PNG above is always generated.</html>",
                    "plotly not installed",
                    JOptionPane.WARNING_MESSAGE);
                return;
            }
            try {
                Desktop.getDesktop().browse(html.toURI());
                setStatus("Opened interactive 3D fiber map in browser.");
            } catch (Exception ex) {
                JOptionPane.showMessageDialog(this,
                    "Could not open browser:\n" + ex.getMessage(),
                    "Error", JOptionPane.ERROR_MESSAGE);
            }
        });

        // Info bar at bottom
        JPanel infoBar = new JPanel(new FlowLayout(FlowLayout.CENTER, 14, 6));
        infoBar.setBackground(new Color(0x12, 0x12, 0x32));
        infoBar.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0,
            new Color(0x2A, 0x2A, 0x55)));

        JLabel info = new JLabel(
            "<html><font color='#AAAACC'>"
            + "Static 4-view PNG (above) always saved | "
            + "Interactive version requires:  <b>pip install plotly</b>"
            + "</font></html>");
        info.setFont(new Font(Font.SANS_SERIF, Font.ITALIC, 11));
        infoBar.add(info);
        infoBar.add(btnInteractive);

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(new Color(0x0A, 0x0A, 0x1E));
        root.add(sc,      BorderLayout.CENTER);
        root.add(infoBar, BorderLayout.SOUTH);
        return root;
    }

    private void m1_rescalePlot(String key) {
        JLabel lbl = m1_imgLabels.get(key);
        if (lbl != null && lbl.getParent() != null) lbl.getParent().repaint();
    }

    // #12 Stage 1 Reliability panel (shows confidence_score per label)
    private JPanel m1_buildStage1ReliabilityPanel() {
        m1_stage1Table = makeTable(
            "label_id","n_voxels","z_span",
            "envelope_support","core_support","mean_prob",
            "p10_prob","p50_prob","p90_prob",
            "n_seed_overlap","anisotropy","n_junctions","n_branches",
            "boundary_d_mean","boundary_d_p10",
            "confidence_score","reliability_status","rejection_reason");
        JPanel root = new JPanel(new BorderLayout(0, 4));
        JLabel hdr = new JLabel(
            "  Stage 1 Reliability Screening  |  "
            + "confidence_score = composite reliability score (0=poor, 1=perfect)");
        hdr.setFont(new Font(Font.SANS_SERIF, Font.ITALIC, 11));
        hdr.setForeground(new Color(0x6B, 0x4C, 0x2A));
        root.add(hdr, BorderLayout.NORTH);
        root.add(wrapTable(m1_stage1Table,
            "Run pipeline to populate this table."), BorderLayout.CENTER);
        return root;
    }

    private JPanel m1_buildDataTablePanel() {
        // Centerline orientation metrics
        m1_dataTable   = makeTable("label","n_voxels","arc_length_um","end_to_end_length_um",
                                   "straightness_index","waviness_index",
                                   "axis_z","axis_y","axis_x","misalignment_deg",
                                   "polar_angle_deg","azimuthal_angle_deg",
                                   "local_orientation_coherence");
        m1_dataTableCL = makeTable("label");  // kept as field to avoid NPE
        JPanel root = new JPanel(new BorderLayout());
        root.add(new JScrollPane(m1_dataTable), BorderLayout.CENTER);
        JLabel hint = new JLabel("   Centerline orientation metrics  |  Click column headers to sort.");
        hint.setFont(new Font(Font.SANS_SERIF, Font.ITALIC, 11)); hint.setForeground(Color.GRAY);
        root.add(hint, BorderLayout.SOUTH); return root;
    }

    private JScrollPane m1_buildStatsPanel() {
        m1_statsArea = new JTextArea();
        m1_statsArea.setEditable(false); m1_statsArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        m1_statsArea.setBackground(new Color(0xF5F5F5)); m1_statsArea.setForeground(C_LBL);
        m1_statsArea.setBorder(BorderFactory.createEmptyBorder(12, 16, 12, 16));
        m1_statsArea.setText("Summary statistics will appear here after the pipeline runs.");
        return new JScrollPane(m1_statsArea);
    }

    private JPanel m1_buildOrientSummaryPanel() {
        m1_orientSummaryTable = makeTable("Parameter", "Value", "Description");
        // Pre-populate rows with known keys so the table isn't empty before first run
        DefaultTableModel model = (DefaultTableModel) m1_orientSummaryTable.getModel();
        for (Map.Entry<String, String[]> e : ORIENT_META.entrySet())
            model.addRow(new Object[]{e.getValue()[0], "—", e.getValue()[1]});
        JPanel root = new JPanel(new BorderLayout());
        root.add(new JScrollPane(m1_orientSummaryTable), BorderLayout.CENTER);
        JLabel hint = new JLabel("   Populated after the pipeline runs (orientation_summary.csv).");
        hint.setFont(new Font(Font.SANS_SERIF, Font.ITALIC, 11)); hint.setForeground(Color.GRAY);
        root.add(hint, BorderLayout.SOUTH); return root;
    }

    private void m1_loadOrientSummaryCsv(String filename) {
        File f = new File(m1_outputDir, filename);
        if (f.exists()) m1_loadOrientSummaryCsvFile(f);
    }

    private void m1_loadOrientSummaryCsvFile(File f) {
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            String header = br.readLine(); if (header == null) return;
            String[] keys = header.split(",", -1);
            String valLine = br.readLine(); if (valLine == null) return;
            String[] vals = valLine.split(",", -1);
            java.util.Map<String,String> csvMap = new java.util.LinkedHashMap<>();
            for (int i = 0; i < Math.min(keys.length, vals.length); i++)
                csvMap.put(keys[i].trim(), vals[i].trim());
            DefaultTableModel model = (DefaultTableModel) m1_orientSummaryTable.getModel();
            model.setRowCount(0);
            for (Map.Entry<String, String[]> e : ORIENT_META.entrySet()) {
                String csvKey = e.getKey();
                String[] meta = e.getValue();
                String val = csvMap.getOrDefault(csvKey, "—");
                model.addRow(new Object[]{meta[0], val, meta[1]});
            }
        } catch (IOException ignored) {}
    }

    // ════════════════════════════════════════════════════════════════════════
    //  Results loading
    // ════════════════════════════════════════════════════════════════════════

    private void m1_loadResultsIntoUI() {
        // Centerline results
        String plots  = m1_outputDir + File.separator + "plots";
        String orient = m1_outputDir + File.separator + "orientation";

        // Centerline misalignment plots
        m1_loadPlotFrom(plots, "misalignment_histogram_centerline.png", "hist_cl");
        m1_loadPlotFrom(plots, "cdf_centerline.png",                    "cdf_cl");
        m1_loadPlotFrom(plots, "threshold_rogue_summary_centerline.png","bar_cl");
        m1_loadPlotFrom(plots, "straightness_histogram.png",            "hist_straightness");
        m1_loadPlotFrom(plots, "waviness_histogram.png",                "hist_waviness");
        m1_loadPlotFrom(plots, "spatial_rogue_map.png",                 "spatial_map");
        m1_loadPlotFrom(plots, "fiber_3d_overview.png",                 "fiber_3d");

        // Orientation analysis plots
        m1_loadPlotFrom(plots, "hist_azimuthal_angle.png",       "hist_azimuthal");
        m1_loadPlotFrom(plots, "hist_polar_angle.png",           "hist_polar");
        m1_loadPlotFrom(plots, "hist_out_of_plane.png",          "hist_elev");
        m1_loadPlotFrom(plots, "hist_local_coherence.png",       "hist_coherence");
        m1_loadPlotFrom(plots, "polar_orientation_rose.png",     "rose_plot");
        m1_loadPlotFrom(plots, "orientation_tensor_heatmap.png", "orient_tensor");

        // Fallback for flat output dir
        if (m1_rawImages.isEmpty()) {
            m1_loadPlot("misalignment_histogram_centerline.png", "hist_cl");
            m1_loadPlot("cdf_centerline.png",                    "cdf_cl");
            m1_loadPlot("threshold_rogue_summary_centerline.png","bar_cl");
            m1_loadPlot("straightness_histogram.png",            "hist_straightness");
            m1_loadPlot("waviness_histogram.png",                "hist_waviness");
            m1_loadPlot("spatial_rogue_map.png",                 "spatial_map");
            m1_loadPlot("hist_azimuthal_angle.png",              "hist_azimuthal");
            m1_loadPlot("hist_polar_angle.png",                  "hist_polar");
            m1_loadPlot("hist_out_of_plane.png",                 "hist_elev");
            m1_loadPlot("hist_local_coherence.png",              "hist_coherence");
            m1_loadPlot("polar_orientation_rose.png",            "rose_plot");
            m1_loadPlot("orientation_tensor_heatmap.png",        "orient_tensor");
        }

        // Table — Centerline
        if (!loadCsvOrFallback(orient, "centerline_orientation_metrics.csv",
                               m1_outputDir, "centerline_orientation_metrics.csv", m1_dataTable))
            loadCsv(m1_outputDir, "centerline_orientation_metrics.csv", m1_dataTable);

        // Summary stats
        if (!m1_loadSummaryStatsFrom(m1_outputDir, "summary_rogue_metrics.csv"))
            m1_loadSummaryStats("summary_metrics.csv");
        m1_loadOrientSummaryCsvFrom(plots, "orientation_summary.csv");

        setStatus("Centerline complete — click any result tab to view results.");
    }

    /** Load plot from a specific folder; falls back to flat output dir. */
    private void m1_loadPlotFrom(String folder, String filename, String key) {
        File f = new File(folder, filename);
        if (!f.exists()) f = new File(m1_outputDir, filename); // legacy flat
        if (!f.exists()) return;
        try { BufferedImage img = ImageIO.read(f); if (img == null) return;
            m1_rawImages.put(key, img); m1_rescalePlot(key); }
        catch (IOException ignored) {}
    }

    private void m1_loadPlot(String filename, String key) {
        File f = new File(m1_outputDir, filename); if (!f.exists()) return;
        try { BufferedImage img = ImageIO.read(f); if (img == null) return; m1_rawImages.put(key, img); m1_rescalePlot(key); }
        catch (IOException ignored) {}
    }

    private boolean loadCsvOrFallback(String dir1, String file1,
                                      String dir2, String file2, JTable table) {
        File f = new File(dir1, file1);
        if (f.exists()) { loadCsv(dir1, file1, table); return true; }
        return false;
    }

    private boolean m1_loadSummaryStatsFrom(String dir, String filename) {
        File f = new File(dir, filename);
        if (!f.exists()) return false;
        m1_loadSummaryStats(f); return true;
    }

    private void m1_loadOrientSummaryCsvFrom(String dir, String filename) {
        File f = new File(dir, filename);
        if (!f.exists()) f = new File(m1_outputDir, filename);
        if (f.exists()) m1_loadOrientSummaryCsvFile(f);
    }

    private void m1_loadSummaryStats(String filename) {
        File f = new File(m1_outputDir, filename); if (!f.exists()) return;
        m1_loadSummaryStats(f);
    }

    private void m1_loadSummaryStats(File f) {
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            String headerLine = br.readLine();
            if (headerLine == null) return;
            String[] keys = headerLine.split(",", -1);

            StringBuilder sb = new StringBuilder();
            sb.append("  Alignment Summary — All Thresholds\n");
            sb.append("  ====================================\n\n");

            String line;
            boolean first = true;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) continue;
                String[] vals = line.split(",", -1);

                // Determine threshold label for section header
                String thrLabel = (vals.length > 0 && !vals[0].isEmpty())
                        ? vals[0] + "°" : (first ? "Row 1" : "Next row");
                sb.append(String.format("  ── Threshold: %-6s ─────────────────%n", thrLabel));

                for (int i = 0; i < Math.min(keys.length, vals.length); i++) {
                    String key = keys[i].trim();
                    String val = vals[i].trim();
                    if (key.isEmpty()) continue;
                    // Skip the threshold column itself — already shown in header
                    if (key.equalsIgnoreCase("threshold_deg")) continue;
                    sb.append(String.format("  %-40s %s%n", key, val));
                }
                sb.append("\n");
                first = false;
            }

            if (first) {
                // No data rows were found
                sb.append("  (no data rows in summary_metrics.csv)\n");
            }

            m1_statsArea.setText(sb.toString());
        } catch (IOException ignored) {}
    }

    private void m1_clearResultsUI() {
        m1_rawImages.clear();
        for (JLabel lbl : m1_imgLabels.values()) { lbl.setIcon(null); lbl.setText("Waiting for pipeline..."); }
        if (m1_dataTable        != null) ((DefaultTableModel)m1_dataTable.getModel()).setRowCount(0);
        if (m1_dataTableCL      != null) ((DefaultTableModel)m1_dataTableCL.getModel()).setRowCount(0);
        if (m1_statsArea        != null) m1_statsArea.setText("Waiting for pipeline...");
        if (m1_orientSummaryTable != null) ((DefaultTableModel)m1_orientSummaryTable.getModel()).setRowCount(0);
    }

    // ════════════════════════════════════════════════════════════════════════
    //  Bottom bar
    // ════════════════════════════════════════════════════════════════════════
    //  Toolbar  (#6 presets  #8 methods export  #13 load previous)
    // ════════════════════════════════════════════════════════════════════════

    private JPanel buildToolbar() {
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 3));
        bar.setBackground(new Color(0xFF, 0xF5, 0xE6));
        bar.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0,
                new Color(0xC8, 0xA0, 0x60)));

        JButton bSave  = toolbarBtn("Save Preset",        this::m1_savePreset);
        JButton bLoad  = toolbarBtn("Load Preset",        this::m1_loadPreset);
        JButton bExp   = toolbarBtn("Export for Methods", this::m1_exportMethods);
        JButton bPrev  = toolbarBtn("Load Previous Run",  this::m1_loadPreviousRun);
        bar.add(bSave); bar.add(bLoad);
        bar.add(new JSeparator(JSeparator.VERTICAL));
        bar.add(bExp);
        bar.add(new JSeparator(JSeparator.VERTICAL));
        bar.add(bPrev);

        JLabel hint = new JLabel(
            "  Tip: select an algorithm tab, configure inputs via the sidebar, then click Run.");
        hint.setFont(new Font(Font.SANS_SERIF, Font.ITALIC, 10));
        hint.setForeground(new Color(0x6B, 0x4C, 0x2A));
        bar.add(hint);
        return bar;
    }

    private JButton toolbarBtn(String text, Runnable action) {
        JButton b = new JButton(text);
        b.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
        b.setFocusPainted(false);
        b.addActionListener(e -> action.run());
        return b;
    }

    // ── #6 Preset save / load (FiberArchDialog) ───────────────────────────────

    private void m1_savePreset() {
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle("Save Parameter Preset");
        fc.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter(
            "Properties files (*.properties)", "properties"));
        fc.setSelectedFile(new File("sarfq_preset_"
            + new SimpleDateFormat("yyyyMMdd").format(new Date()) + ".properties"));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File f = fc.getSelectedFile();
        if (!f.getName().endsWith(".properties"))
            f = new File(f.getAbsolutePath() + ".properties");
        java.util.Properties p = new java.util.Properties();
        p.setProperty("probMap",          m1_probMapPath);
        p.setProperty("inputMap",         m1_inputMapPath);
        p.setProperty("envelopePath",     m1_envelopePath);
        p.setProperty("coreMaskPath",     m1_coreMaskPath);
        p.setProperty("markersPath",      m1_markersPath);
        p.setProperty("voxelX",           "" + spVoxelX.getValue());
        p.setProperty("voxelY",           "" + spVoxelY.getValue());
        p.setProperty("voxelZ",           "" + spVoxelZ.getValue());
        p.setProperty("algorithm",        "PCA");  // PCA only
        p.setProperty("probCoreThr",      "" + m1_spProbCoreThr.getValue());
        p.setProperty("probEnvThr",       "" + m1_spProbEnvThr.getValue());
        p.setProperty("minVoxels",        "" + m1_spMinVoxels.getValue());
        p.setProperty("minZSpan",         "" + m1_spMinZSpan.getValue());
        p.setProperty("minEnvSupport",    "" + m1_spMinEnvSupport.getValue());
        p.setProperty("minCoreSupport",   "" + m1_spMinCoreSupport.getValue());
        p.setProperty("nCoreMin",         "" + m1_spNCoreMin.getValue());
        p.setProperty("minMeanProb",      "" + m1_spMinMeanProb.getValue());
        p.setProperty("minBoundary",      "" + m1_spMinBoundary.getValue());
        p.setProperty("maxJunctions",     "" + m1_spMaxJunctions.getValue());
        p.setProperty("minAniso",         "" + m1_spMinAniso.getValue());
        p.setProperty("disableAniso",     "" + m1_cbDisableAniso.isSelected());
        p.setProperty("includeFlagged",   "" + m1_cbIncludeFlagged.isSelected());
        p.setProperty("minPxPerSlice",    "" + m1_spMinPxPerSlice.getValue());
        p.setProperty("maxCentroidJump",  "" + m1_spMaxCentroidJump.getValue());
        p.setProperty("splineDegree",     "" + m1_spSplineDegree.getValue());
        p.setProperty("straightness",     "" + m1_spStraightnessCutoff.getValue());
        p.setProperty("outlierSigma",     "" + m1_spOutlierSigma.getValue());
        p.setProperty("weightMode",       (String)m1_cbWeightMode.getSelectedItem());
        p.setProperty("primaryThreshold", "" + m1_spPrimaryThreshold.getValue());
        p.setProperty("referenceMode",    (String)m1_cbReferenceMode.getSelectedItem());
        p.setProperty("knownVrefZ",       "" + m1_spKnownVrefZ.getValue());
        p.setProperty("knownVrefY",       "" + m1_spKnownVrefY.getValue());
        p.setProperty("knownVrefX",       "" + m1_spKnownVrefX.getValue());
        p.setProperty("algoDisagreeThr",  "" + m1_spAlgoDisagreeThr.getValue());
        p.setProperty("histBins",         "" + m1_spHistBins.getValue());
        p.setProperty("plotDpi",          "" + m1_spPlotDpi.getValue());
        p.setProperty("pythonExe",        tfPythonExe.getText());
        p.setProperty("easyMode",         "" + cbEasyMode.isSelected());
        // Thresholds
        StringBuilder ts = new StringBuilder();
        for (int i = 0; i < m1_thresholdModel.size(); i++) {
            if (i > 0) ts.append(",");
            ts.append(m1_thresholdModel.get(i).replace("deg","").trim());
        }
        p.setProperty("thresholds", ts.toString());
        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(f)) {
            p.store(fos, "SA-RFQ Fiber Architecture Plugin Preset");
            JOptionPane.showMessageDialog(this,
                "Preset saved to:\n" + f.getAbsolutePath(),
                "Preset Saved", JOptionPane.INFORMATION_MESSAGE);
        } catch (java.io.IOException ex) {
            JOptionPane.showMessageDialog(this,
                "Could not save preset: " + ex.getMessage(),
                "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void m1_loadPreset() {
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle("Load Parameter Preset");
        fc.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter(
            "Properties files (*.properties)", "properties"));
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        java.util.Properties p = new java.util.Properties();
        try (java.io.FileInputStream fis = new java.io.FileInputStream(fc.getSelectedFile())) {
            p.load(fis);
        } catch (java.io.IOException ex) {
            JOptionPane.showMessageDialog(this,
                "Could not load preset: " + ex.getMessage(),
                "Error", JOptionPane.ERROR_MESSAGE); return;
        }
        m1_probMapPath  = p.getProperty("probMap",      "");
        m1_inputMapPath = p.getProperty("inputMap",     "");
        m1_envelopePath = p.getProperty("envelopePath", "");
        m1_coreMaskPath = p.getProperty("coreMaskPath", "");
        m1_markersPath  = p.getProperty("markersPath",  "");
        if (!m1_probMapPath.isEmpty())  { m1_lbProbMap.setText(new File(m1_probMapPath).getName());   m1_lbProbMap.setForeground(new Color(0x1B5E20)); }
        if (!m1_envelopePath.isEmpty()) { m1_lbEnvMask.setText(new File(m1_envelopePath).getName());  m1_lbEnvMask.setForeground(new Color(0x1B5E20)); }
        if (!m1_coreMaskPath.isEmpty()) { m1_lbCoreMask.setText(new File(m1_coreMaskPath).getName()); m1_lbCoreMask.setForeground(new Color(0x1B5E20)); }
        if (!m1_markersPath.isEmpty())  { m1_lbMarkers.setText(new File(m1_markersPath).getName());   m1_lbMarkers.setForeground(new Color(0x1B5E20)); }
        tfPythonExe.setText(p.getProperty("pythonExe", "python"));
        setSpinner(spVoxelX, dblProp(p, "voxelX", 1.895));
        setSpinner(spVoxelY, dblProp(p, "voxelY", 1.895));
        setSpinner(spVoxelZ, dblProp(p, "voxelZ", 1.895));
        m1_cbAlgorithm.setSelectedItem(p.getProperty("algorithm", "BOTH"));
        setSpinner(m1_spProbCoreThr,    dblProp(p, "probCoreThr",    0.80));
        setSpinner(m1_spProbEnvThr,     dblProp(p, "probEnvThr",     0.35));
        setSpinner(m1_spMinVoxels,      intProp(p, "minVoxels",      200));
        setSpinner(m1_spMinZSpan,       intProp(p, "minZSpan",        10));
        setSpinner(m1_spMinEnvSupport,  dblProp(p, "minEnvSupport",  0.95));
        setSpinner(m1_spMinCoreSupport, dblProp(p, "minCoreSupport", 0.10));
        setSpinner(m1_spNCoreMin,       intProp(p, "nCoreMin",         10));
        setSpinner(m1_spMinMeanProb,    dblProp(p, "minMeanProb",    0.50));
        setSpinner(m1_spMinBoundary,    dblProp(p, "minBoundary",    2.0));
        setSpinner(m1_spMaxJunctions,   intProp(p, "maxJunctions",     1));
        setSpinner(m1_spMinAniso,       dblProp(p, "minAniso",       2.0));
        m1_cbDisableAniso.setSelected(  Boolean.parseBoolean(p.getProperty("disableAniso","false")));
        m1_cbIncludeFlagged.setSelected(Boolean.parseBoolean(p.getProperty("includeFlagged","true")));
        setSpinner(m1_spMinPxPerSlice,  intProp(p, "minPxPerSlice",    5));
        setSpinner(m1_spMaxCentroidJump,dblProp(p, "maxCentroidJump", 0.0));
        setSpinner(m1_spSplineDegree,   intProp(p, "splineDegree",     3));
        setSpinner(m1_spStraightnessCutoff, dblProp(p, "straightness", 0.95));
        setSpinner(m1_spOutlierSigma,   dblProp(p, "outlierSigma",   3.0));
        m1_cbWeightMode.setSelectedItem(p.getProperty("weightMode","length"));
        setSpinner(m1_spPrimaryThreshold, intProp(p, "primaryThreshold", 15));
        m1_cbReferenceMode.setSelectedItem(p.getProperty("referenceMode","data_driven"));
        setSpinner(m1_spKnownVrefZ, dblProp(p, "knownVrefZ", 0.0));
        setSpinner(m1_spKnownVrefY, dblProp(p, "knownVrefY", 0.0));
        setSpinner(m1_spKnownVrefX, dblProp(p, "knownVrefX", 1.0));
        setSpinner(m1_spAlgoDisagreeThr, dblProp(p, "algoDisagreeThr", 10.0));
        setSpinner(m1_spHistBins, intProp(p, "histBins", 60));
        setSpinner(m1_spPlotDpi,  intProp(p, "plotDpi",  250));
        cbEasyMode.setSelected(Boolean.parseBoolean(p.getProperty("easyMode","true")));
        applyEasyAdvancedMode();
        String ts = p.getProperty("thresholds","5,10,15,20");
        m1_thresholdModel.clear();
        for (String t : ts.split(",")) {
            String s = t.trim();
            if (!s.isEmpty()) m1_thresholdModel.addElement(s.replace("deg","").trim() + " deg");
        }
        JOptionPane.showMessageDialog(this,
            "Preset loaded from:\n" + fc.getSelectedFile().getAbsolutePath(),
            "Preset Loaded", JOptionPane.INFORMATION_MESSAGE);
    }

    private double dblProp(java.util.Properties p, String k, double def) {
        try { return Double.parseDouble(p.getProperty(k, "" + def)); }
        catch (NumberFormatException e) { return def; }
    }
    private int intProp(java.util.Properties p, String k, int def) {
        try { return Integer.parseInt(p.getProperty(k, "" + def)); }
        catch (NumberFormatException e) { return def; }
    }

    // ── #8 Export parameters for methods section ──────────────────────────────

    private void m1_exportMethods() {
        String refMode = (String) m1_cbReferenceMode.getSelectedItem();
        StringBuilder sb = new StringBuilder();
        sb.append("SA-RFQ: Segmentation-Aware Rogue Fiber Quantification\n");
        sb.append("Clemson University | Raj Kumar\n");
        sb.append("─────────────────────────────────────────────────────\n\n");
        sb.append("Voxel spacing: X=").append(spVoxelX.getValue())
          .append(" µm, Y=").append(spVoxelY.getValue())
          .append(" µm, Z=").append(spVoxelZ.getValue()).append(" µm\n\n");
        sb.append("Stage 1 — Instance Reliability Screening:\n");
        sb.append("  Core mask threshold (M_core):   P_f > ")
          .append(m1_spProbCoreThr.getValue()).append("\n");
        sb.append("  Envelope mask threshold (M_env): P_f > ")
          .append(m1_spProbEnvThr.getValue()).append("\n");
        sb.append("  Min voxels per fiber (N_min):   ")
          .append(m1_spMinVoxels.getValue()).append("\n");
        sb.append("  Min Z-span (Z_min):             ")
          .append(m1_spMinZSpan.getValue()).append(" slices\n");
        sb.append("  Min envelope support (eta_env): ")
          .append(m1_spMinEnvSupport.getValue()).append("\n");
        sb.append("  Min core support (eta_core):    ")
          .append(m1_spMinCoreSupport.getValue())
          .append(" or >= ").append(m1_spNCoreMin.getValue()).append(" voxels\n");
        sb.append("  Min mean probability (P_min):   ")
          .append(m1_spMinMeanProb.getValue()).append("\n");
        sb.append("  Min anisotropy ratio (eta_A):   ")
          .append(m1_cbDisableAniso.isSelected() ? "disabled"
                                                  : m1_spMinAniso.getValue().toString()).append("\n");
        sb.append("  Max skeleton junctions (J_max): ")
          .append(m1_spMaxJunctions.getValue()).append("\n");
        sb.append("  Boundary flag distance (D_min): ")
          .append(m1_spMinBoundary.getValue()).append(" µm (flag only)\n");
        sb.append("  Flagged labels included:        ")
          .append(m1_cbIncludeFlagged.isSelected()).append("\n\n");
        sb.append("Stage 2 — Orientation Extraction:\n");
        sb.append("  Algorithm:                      ")
          .append("PCA").append("\n");  // PCA only
        sb.append("  Min pixels per slice:           ")
          .append(m1_spMinPxPerSlice.getValue()).append("\n");
        sb.append("  Spline degree:                  ")
          .append(m1_spSplineDegree.getValue()).append("\n");
        sb.append("  Straightness cutoff:            ")
          .append(m1_spStraightnessCutoff.getValue()).append("\n");
        sb.append("  Centroid outlier sigma:         ")
          .append(m1_spOutlierSigma.getValue()).append("\n\n");
        sb.append("Stage 3 — Classification:\n");
        sb.append("  Reference direction:            ")
          .append(refMode).append("\n");
        sb.append("  Weight mode:                    ")
          .append(m1_cbWeightMode.getSelectedItem()).append("\n");
        sb.append("  Classification thresholds:      ");
        for (int i = 0; i < m1_thresholdModel.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(m1_thresholdModel.get(i));
        }
        sb.append("\n");
        sb.append("  Primary threshold (TIFF maps):  ")
          .append(m1_spPrimaryThreshold.getValue()).append(" deg\n");
        sb.append("  Algorithm disagreement flag:    >")
          .append(m1_spAlgoDisagreeThr.getValue()).append(" deg\n");

        JTextArea ta = new JTextArea(sb.toString(), 28, 60);
        ta.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        ta.setEditable(false);
        JScrollPane sc = new JScrollPane(ta);

        JPanel panel = new JPanel(new BorderLayout(0, 6));
        panel.add(sc, BorderLayout.CENTER);
        JButton copy = new JButton("Copy to Clipboard");
        copy.addActionListener(e -> {
            java.awt.datatransfer.StringSelection ss =
                new java.awt.datatransfer.StringSelection(sb.toString());
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(ss, null);
            copy.setText("Copied!");
        });
        JPanel btnRow = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        btnRow.add(copy); panel.add(btnRow, BorderLayout.SOUTH);

        JOptionPane.showMessageDialog(this, panel,
            "Export Parameters for Methods Section",
            JOptionPane.PLAIN_MESSAGE);
    }

    // ── #13 Load previous results ─────────────────────────────────────────────

    private void m1_loadPreviousRun() {
        JFileChooser fc = new JFileChooser(
            m1_outputDir.isEmpty() ? System.getProperty("user.home") : m1_outputDir);
        fc.setDialogTitle("Select Previous Output Directory");
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;

        m1_outputDir = fc.getSelectedFile().getAbsolutePath();
        setStatus("Loading previous results from: " + fc.getSelectedFile().getName());
        m1_clearResultsUI();
        m1_loadResultsIntoUI();
        // Results appear inline in Misalignment tab

        // Check if L_reliable.tif exists to enable Continue button
        File lrel = new File(m1_outputDir, "stage1_screening" + File.separator + "L_reliable.tif");
        if (lrel.exists()) {
            stage1Done = true;
            btnStage23.setEnabled(true);
            setStatus("Previous results loaded. Stage 1 output detected — 'Continue Stage 2+3' is enabled.");
        } else {
            setStatus("Previous results loaded from: " + fc.getSelectedFile().getName());
        }
        btnSave.setEnabled(true);
    }

    // ════════════════════════════════════════════════════════════════════════

    private JPanel buildBottomBar() {
        // Height reduced by 25%: 82 → 62 px
        JPanel bar = new JPanel(new BorderLayout(8, 0)) {
            public Dimension getMinimumSize()   { return new Dimension(0, 62); }
            public Dimension getPreferredSize() { Dimension d = super.getPreferredSize(); d.height = Math.max(d.height, 62); return d; }
        };
        bar.setBackground(Color.WHITE);
        bar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, new Color(0xDD, 0xDD, 0xDD)),
                BorderFactory.createEmptyBorder(4, 12, 4, 8)));

        statusBar = new JLabel("Ready — select an algorithm tab and click Run in the sidebar.");
        statusBar.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        statusBar.setForeground(C_LBL);
        JPanel centerWrap = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        centerWrap.setOpaque(false); centerWrap.add(statusBar);

        // Stage buttons kept alive (not shown) so existing enable/disable calls don't NPE
        btnStage1  = new JButton("Preview Stage 1");
        btnRun     = new JButton("Run Full Pipeline");
        btnStage23 = new JButton("Continue Stage 2+3");
        btnStop    = new JButton("Stop");
        btnSave    = new JButton("Save Results...");
        styleRunBtn(btnRun);
        btnStage23.setEnabled(false); btnStop.setEnabled(false); btnSave.setEnabled(false);
        btnStage1.addActionListener(e  -> m1_runStage1Only());
        btnRun.addActionListener(e     -> m1_runFullPipeline());
        btnStage23.addActionListener(e -> m1_runStage23Only());
        btnStop.addActionListener(e    -> onStop());
        btnSave.addActionListener(e    -> onSave());

        // Logo moved to bottom-right corner
        bar.add(centerWrap,       BorderLayout.CENTER);
        bar.add(buildLogoPanel(), BorderLayout.EAST);
        return bar;
    }

    private JPanel buildLogoPanel() {
        JPanel p = new JPanel(); p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setBackground(Color.WHITE); p.setBorder(BorderFactory.createEmptyBorder(3, 16, 3, 4));
        try (InputStream is = FiberArchDialog.class.getResourceAsStream("ClemsonUniversityPaw_CMYK__Orange-Purple.jpg")) {
            if (is != null) {
                BufferedImage img = ImageIO.read(is);
                if (img != null) {
                    // Scale to fit within 44 px height (smaller to match reduced bar height)
                    double scale = Math.min(160.0 / img.getWidth(), 44.0 / img.getHeight());
                    int tw = Math.max(1, (int)(img.getWidth() * scale));
                    int th = Math.max(1, (int)(img.getHeight() * scale));
                    BufferedImage out = new BufferedImage(tw, th, BufferedImage.TYPE_INT_RGB);
                    Graphics2D g2 = out.createGraphics();
                    g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                    g2.setColor(Color.WHITE); g2.fillRect(0, 0, tw, th);
                    g2.drawImage(img, 0, 0, tw, th, null); g2.dispose();
                    JLabel il = new JLabel(new ImageIcon(out)); il.setAlignmentX(Component.RIGHT_ALIGNMENT);
                    p.add(il); p.add(Box.createVerticalStrut(1)); p.add(byLine()); return p;
                }
            }
        } catch (Exception ignored) {}
        JLabel l1 = new JLabel("CLEMSON UNIVERSITY");
        l1.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12)); l1.setForeground(new Color(0x8B, 0x63, 0x40));
        l1.setAlignmentX(Component.RIGHT_ALIGNMENT);
        p.add(l1); p.add(Box.createVerticalStrut(2)); p.add(byLine()); return p;
    }

    private JLabel byLine() {
        JLabel lbl = new JLabel("Created by Raj");
        lbl.setFont(new Font(Font.SERIF, Font.ITALIC, 9)); lbl.setForeground(new Color(0x888888));
        lbl.setAlignmentX(Component.RIGHT_ALIGNMENT); return lbl;
    }

    // ════════════════════════════════════════════════════════════════════════
    //  Dispatchers (top-level Run/Stop/Save)
    // ════════════════════════════════════════════════════════════════════════

    private void onRun()  { /* each tab has its own run button in sidebar */ }
    private void onStop() { /* each tab has its own stop button in sidebar */ }

    private void onSave() {
        String dir = m1_outputDir;
        if (dir.isEmpty()) return;
        JFileChooser fc = new JFileChooser(System.getProperty("user.home"));
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        fc.setDialogTitle("Save Results To Folder...");
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File dest = fc.getSelectedFile();
        try {
            copyDir(new File(dir), dest);
            setStatus("Saved to: " + dest.getAbsolutePath());
            JOptionPane.showMessageDialog(this, "Results saved to:\n" + dest.getAbsolutePath(),
                    "Saved", JOptionPane.INFORMATION_MESSAGE);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "Save failed: " + ex.getMessage(), "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    //  Prefs
    // ════════════════════════════════════════════════════════════════════════

    private void loadPrefs() {
        tfPythonExe.setText(RogueFiberPrefs.get(RogueFiberPrefs.KEY_PYTHON_EXE, RogueFiberPrefs.DEF_PYTHON_EXE));
        setSpinner(spVoxelX, RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_VOXEL_X, RogueFiberPrefs.DEF_VOXEL_X));
        setSpinner(spVoxelY, RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_VOXEL_Y, RogueFiberPrefs.DEF_VOXEL_Y));
        setSpinner(spVoxelZ, RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_VOXEL_Z, RogueFiberPrefs.DEF_VOXEL_Z));
        setSpinner(m1_spMinVoxels, RogueFiberPrefs.getInt(RogueFiberPrefs.KEY_MIN_VOXELS, RogueFiberPrefs.DEF_MIN_VOXELS));
        setSpinner(m1_spMinAniso,  RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_MIN_ANISO, RogueFiberPrefs.DEF_MIN_ANISO));
        boolean dis = RogueFiberPrefs.getBoolean(RogueFiberPrefs.KEY_DISABLE_ANISO, RogueFiberPrefs.DEF_DISABLE_ANISO);
        m1_cbDisableAniso.setSelected(dis); m1_spMinAniso.setEnabled(!dis);
        m1_cbWeightMode.setSelectedItem(RogueFiberPrefs.get(RogueFiberPrefs.KEY_WEIGHT_MODE, RogueFiberPrefs.DEF_WEIGHT_MODE));
        m1_thresholdModel.clear();
        for (String t : RogueFiberPrefs.get(RogueFiberPrefs.KEY_THRESHOLDS, RogueFiberPrefs.DEF_THRESHOLDS).split(",")) {
            String s = t.trim(); if (!s.isEmpty()) m1_thresholdModel.addElement(s.replace("deg","").trim() + " deg");
        }
        setSpinner(m1_spHistBins, RogueFiberPrefs.getInt(RogueFiberPrefs.KEY_HIST_BINS, RogueFiberPrefs.DEF_HIST_BINS));
        setSpinner(m1_spPlotDpi,  RogueFiberPrefs.getInt(RogueFiberPrefs.KEY_PLOT_DPI,  RogueFiberPrefs.DEF_PLOT_DPI));
        m1_cbAlgorithm.setSelectedItem(RogueFiberPrefs.get(RogueFiberPrefs.KEY_ALGORITHM, RogueFiberPrefs.DEF_ALGORITHM));
        setSpinner(m1_spMinZSpan,           RogueFiberPrefs.getInt(   RogueFiberPrefs.KEY_MIN_Z_SPAN,          RogueFiberPrefs.DEF_MIN_Z_SPAN));
        setSpinner(m1_spMinPxPerSlice,      RogueFiberPrefs.getInt(   RogueFiberPrefs.KEY_MIN_PX_PER_SLICE,    RogueFiberPrefs.DEF_MIN_PX_PER_SLICE));
        setSpinner(m1_spStraightnessCutoff, RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_STRAIGHTNESS_CUTOFF, RogueFiberPrefs.DEF_STRAIGHTNESS_CUTOFF));
        setSpinner(m1_spOutlierSigma,       RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_OUTLIER_SIGMA,       RogueFiberPrefs.DEF_OUTLIER_SIGMA));
        setSpinner(m1_spSplineDegree,       RogueFiberPrefs.getInt(   RogueFiberPrefs.KEY_SPLINE_DEGREE,       RogueFiberPrefs.DEF_SPLINE_DEGREE));
        // SA-RFQ v3 prefs
        m1_probMapPath  = RogueFiberPrefs.get(RogueFiberPrefs.KEY_PROB_MAP,      "");
        m1_envelopePath = RogueFiberPrefs.get(RogueFiberPrefs.KEY_ENVELOPE_MASK, "");
        m1_coreMaskPath = RogueFiberPrefs.get(RogueFiberPrefs.KEY_CORE_MASK,     "");
        m1_markersPath  = RogueFiberPrefs.get(RogueFiberPrefs.KEY_MARKERS,       "");
        if (!m1_probMapPath.isEmpty())  { m1_lbProbMap.setText(new File(m1_probMapPath).getName());   m1_lbProbMap.setForeground(new Color(0x1B5E20)); }
        if (!m1_envelopePath.isEmpty()) { m1_lbEnvMask.setText(new File(m1_envelopePath).getName());  m1_lbEnvMask.setForeground(new Color(0x1B5E20)); }
        if (!m1_coreMaskPath.isEmpty()) { m1_lbCoreMask.setText(new File(m1_coreMaskPath).getName()); m1_lbCoreMask.setForeground(new Color(0x1B5E20)); }
        if (!m1_markersPath.isEmpty())  { m1_lbMarkers.setText(new File(m1_markersPath).getName());   m1_lbMarkers.setForeground(new Color(0x1B5E20)); }
        setSpinner(m1_spProbCoreThr,    RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_PROB_CORE_THR,   RogueFiberPrefs.DEF_PROB_CORE_THR));
        setSpinner(m1_spProbEnvThr,     RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_PROB_ENV_THR,    RogueFiberPrefs.DEF_PROB_ENV_THR));
        setSpinner(m1_spFiberChannel,   RogueFiberPrefs.getInt(   RogueFiberPrefs.KEY_FIBER_CHANNEL,   RogueFiberPrefs.DEF_FIBER_CHANNEL));
        setSpinner(m1_spMinEnvSupport,  RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_MIN_ENV_SUPPORT, RogueFiberPrefs.DEF_MIN_ENV_SUPPORT));
        setSpinner(m1_spMinCoreSupport, RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_MIN_CORE_SUPPORT,RogueFiberPrefs.DEF_MIN_CORE_SUPPORT));
        setSpinner(m1_spNCoreMin,       RogueFiberPrefs.getInt(   RogueFiberPrefs.KEY_N_CORE_MIN,      RogueFiberPrefs.DEF_N_CORE_MIN));
        setSpinner(m1_spMinMeanProb,    RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_MIN_MEAN_PROB,   RogueFiberPrefs.DEF_MIN_MEAN_PROB));
        setSpinner(m1_spMinBoundary,    RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_MIN_BOUNDARY,    RogueFiberPrefs.DEF_MIN_BOUNDARY));
        setSpinner(m1_spMaxJunctions,   RogueFiberPrefs.getInt(   RogueFiberPrefs.KEY_MAX_JUNCTIONS,   RogueFiberPrefs.DEF_MAX_JUNCTIONS));
        m1_cbIncludeFlagged.setSelected(RogueFiberPrefs.getBoolean(RogueFiberPrefs.KEY_INCLUDE_FLAGGED, RogueFiberPrefs.DEF_INCLUDE_FLAGGED));
        setSpinner(m1_spMaxCentroidJump,  RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_MAX_CENTROID_JUMP,   RogueFiberPrefs.DEF_MAX_CENTROID_JUMP));
        setSpinner(m1_spPrimaryThreshold, RogueFiberPrefs.getInt(  RogueFiberPrefs.KEY_PRIMARY_THRESHOLD,    RogueFiberPrefs.DEF_PRIMARY_THRESHOLD));
        m1_cbReferenceMode.setSelectedItem(RogueFiberPrefs.get(RogueFiberPrefs.KEY_REFERENCE_MODE, RogueFiberPrefs.DEF_REFERENCE_MODE));
        setSpinner(m1_spKnownVrefZ,    RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_KNOWN_VREF_Z,      RogueFiberPrefs.DEF_KNOWN_VREF_Z));
        setSpinner(m1_spKnownVrefY,    RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_KNOWN_VREF_Y,      RogueFiberPrefs.DEF_KNOWN_VREF_Y));
        setSpinner(m1_spKnownVrefX,    RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_KNOWN_VREF_X,      RogueFiberPrefs.DEF_KNOWN_VREF_X));
        setSpinner(m1_spAlgoDisagreeThr, RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_ALGO_DISAGREE_THR, RogueFiberPrefs.DEF_ALGO_DISAGREE_THR));
    }

    private void savePrefs() {
        StringBuilder ts = new StringBuilder();
        for (int i = 0; i < m1_thresholdModel.size(); i++) {
            if (i > 0) ts.append(",");
            ts.append(m1_thresholdModel.get(i).replace("deg","").trim());
        }
        String refMode = (String) m1_cbReferenceMode.getSelectedItem();
        if (refMode == null) refMode = "data_driven";
        RogueFiberPrefs.saveAll(
                tfPythonExe.getText().trim(),
                m1_probMapPath,
                m1_inputMapPath, m1_envelopePath,
                m1_coreMaskPath, m1_markersPath, "",
                (double)spVoxelX.getValue(), (double)spVoxelY.getValue(), (double)spVoxelZ.getValue(),
                "CENTERLINE",     // Centroid-Centerline algorithm
                (double)m1_spProbCoreThr.getValue(),
                (double)m1_spProbEnvThr.getValue(),
                ((Number)m1_spFiberChannel.getValue()).intValue(),
                ((Number)m1_spMinVoxels.getValue()).intValue(),
                ((Number)m1_spMinZSpan.getValue()).intValue(),
                (double)m1_spMinEnvSupport.getValue(),
                (double)m1_spMinCoreSupport.getValue(),
                ((Number)m1_spNCoreMin.getValue()).intValue(),
                (double)m1_spMinMeanProb.getValue(),
                (double)m1_spMinBoundary.getValue(),
                ((Number)m1_spMaxJunctions.getValue()).intValue(),
                m1_cbDisableAniso.isSelected() ? 0.0 : (double)m1_spMinAniso.getValue(),
                m1_cbDisableAniso.isSelected(),
                m1_cbIncludeFlagged.isSelected(),
                ((Number)m1_spMinPxPerSlice.getValue()).intValue(),
                (double)m1_spMaxCentroidJump.getValue(),
                ((Number)m1_spSplineDegree.getValue()).intValue(),
                (double)m1_spStraightnessCutoff.getValue(),
                (double)m1_spOutlierSigma.getValue(),
                (String)m1_cbWeightMode.getSelectedItem(), ts.toString(),
                ((Number)m1_spPrimaryThreshold.getValue()).intValue(),
                refMode,
                (double)m1_spKnownVrefZ.getValue(),
                (double)m1_spKnownVrefY.getValue(),
                (double)m1_spKnownVrefX.getValue(),
                (double)m1_spAlgoDisagreeThr.getValue(),
                ((Number)m1_spHistBins.getValue()).intValue(),
                ((Number)m1_spPlotDpi.getValue()).intValue(),
                false, false, false, false);
    }

    // ════════════════════════════════════════════════════════════════════════
    //  Shared helpers
    // ════════════════════════════════════════════════════════════════════════

    private void importCalibrationIntoSpinners(ImagePlus imp) {
        if (imp == null) return;
        Calibration cal = imp.getCalibration(); if (cal == null) return;
        double sc = unitScale(cal.getUnit());
        if (cal.pixelWidth  > 0) setSpinner(spVoxelX, cal.pixelWidth  * sc);
        if (cal.pixelHeight > 0) setSpinner(spVoxelY, cal.pixelHeight * sc);
        if (cal.pixelDepth  > 0) setSpinner(spVoxelZ, cal.pixelDepth  * sc);
    }

    private void fillInfoArea(JTextArea area, ImagePlus imp) {
        Calibration cal = imp.getCalibration();
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("Title: %s%n", imp.getTitle()));
        sb.append(String.format("Dims : %d × %d × %d  (%d-bit)%n",
                imp.getWidth(), imp.getHeight(), imp.getNSlices(), imp.getBitDepth()));
        if (cal != null)
            sb.append(String.format("Cal  : %.4f × %.4f × %.4f  %s",
                    cal.pixelWidth, cal.pixelHeight, cal.pixelDepth, cal.getUnit()));
        area.setText(sb.toString());
    }

    private void syncSlider(JSlider slider, ImagePlus imp) {
        int nz = Math.max(1, imp.getNSlices());
        slider.setMinimum(1); slider.setMaximum(nz); slider.setValue(Math.min(imp.getZ(), nz));
    }

    private BufferedImage renderGlasbey(ij.process.ImageProcessor ip) {
        int w = ip.getWidth(), h = ip.getHeight();
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        int[] buf = ((DataBufferInt) img.getRaster().getDataBuffer()).getData();
        if (ip instanceof ShortProcessor) {
            short[] pix = (short[]) ip.getPixels();
            for (int i = 0; i < buf.length; i++) buf[i] = glasbeyRGB(pix[i] & 0xFFFF);
        } else if (ip instanceof ByteProcessor) {
            byte[] pix = (byte[]) ip.getPixels();
            for (int i = 0; i < buf.length; i++) buf[i] = glasbeyRGB(pix[i] & 0xFF);
        } else if (ip instanceof FloatProcessor) {
            float[] pix = (float[]) ip.getPixels();
            for (int i = 0; i < buf.length; i++) buf[i] = glasbeyRGB(Math.max(0, (int)pix[i]));
        } else return ip.getBufferedImage();
        return img;
    }

    private void copyDir(File src, File dst) throws IOException {
        if (!dst.exists()) dst.mkdirs();
        for (File f : Objects.requireNonNull(src.listFiles())) {
            File d = new File(dst, f.getName());
            if (f.isDirectory()) copyDir(f, d);
            else Files.copy(f.toPath(), d.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void loadCsv(String dir, String filename, JTable table) {
        File f = new File(dir, filename); if (!f.exists()) return;
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            String header = br.readLine(); if (header == null) return;
            DefaultTableModel model = (DefaultTableModel) table.getModel();
            model.setColumnIdentifiers(header.split(",")); model.setRowCount(0);
            String line;
            while ((line = br.readLine()) != null) model.addRow(line.split(",", -1));
        } catch (IOException ignored) {}
    }

    private double unitScale(String unit) {
        if (unit == null) return 1.0;
        switch (unit.toLowerCase().replaceAll("[^a-z]", "")) {
            case "mm": return 1000.0; case "cm": return 10000.0; case "nm": return 0.001;
            default: return 1.0;
        }
    }

    private void setStatus(String msg) { if (statusBar != null) statusBar.setText(msg); }

    private void setSpinner(JSpinner sp, double v) {
        SpinnerNumberModel m = (SpinnerNumberModel) sp.getModel();
        if (m.getMinimum() instanceof Integer) sp.setValue((int) v); else sp.setValue(v);
    }
    private void setSpinner(JSpinner sp, int v) {
        SpinnerNumberModel m = (SpinnerNumberModel) sp.getModel();
        if (m.getMinimum() instanceof Integer) sp.setValue(v); else sp.setValue((double) v);
    }

    private void err(String msg) { JOptionPane.showMessageDialog(this, msg, "Input Error", JOptionPane.ERROR_MESSAGE); }

    // ── Widget factories ──────────────────────────────────────────────────────

    private JSpinner dblSpinner(double v, double mn, double mx, double step) {
        JSpinner s = new JSpinner(new SpinnerNumberModel(v, mn, mx, step));
        ((JSpinner.DefaultEditor) s.getEditor()).getTextField().setColumns(8); return s;
    }
    private JSpinner intSpinner(int v, int mn, int mx, int step) {
        JSpinner s = new JSpinner(new SpinnerNumberModel(v, mn, mx, step));
        ((JSpinner.DefaultEditor) s.getEditor()).getTextField().setColumns(8); return s;
    }

    private JButton blueBtn(String t) {
        JButton b = new JButton(t);
        b.setBackground(C_NAV_BG); b.setForeground(Color.WHITE);
        b.setOpaque(true); b.setFocusPainted(false);
        b.setFont(b.getFont().deriveFont(Font.BOLD)); return b;
    }

    private void styleRunBtn(JButton b) {
        b.setBackground(C_BTN_RUN); b.setForeground(Color.WHITE);
        b.setOpaque(true); b.setFocusPainted(false);
        b.setFont(b.getFont().deriveFont(Font.BOLD, 13f));
        b.setPreferredSize(new Dimension(230, 32));
    }

    private JButton navBtn(String text, Runnable action) {
        JButton b = new JButton("<html><center>" + text.replace("\n","<br>") + "</center></html>");
        b.setBackground(C_NAV_BG); b.setForeground(Color.WHITE);
        b.setOpaque(true); b.setBorderPainted(false); b.setFocusPainted(false);
        b.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
        b.setAlignmentX(Component.CENTER_ALIGNMENT);
        b.setMaximumSize(new Dimension(Integer.MAX_VALUE, 52));
        b.setPreferredSize(new Dimension(159, 52));
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseEntered(java.awt.event.MouseEvent e) { b.setBackground(C_NAV_HOV); }
            public void mouseExited(java.awt.event.MouseEvent e)  { b.setBackground(C_NAV_BG);  }
        });
        b.addActionListener(e -> action.run()); return b;
    }

    private JPanel formPanel() {
        JPanel p = new JPanel(); p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14)); return p;
    }
    private JPanel formRow(String label, JComponent field) {
        JPanel r = new JPanel(new BorderLayout(8, 0));
        r.setOpaque(false); r.setMaximumSize(new Dimension(Integer.MAX_VALUE, 30));
        JLabel lbl = new JLabel(label);
        lbl.setForeground(C_LBL); lbl.setFont(lbl.getFont().deriveFont(Font.BOLD, 11f));
        lbl.setPreferredSize(new Dimension(200, 24));
        r.add(lbl, BorderLayout.WEST); r.add(field, BorderLayout.CENTER); return r;
    }
    private JPanel hrow() {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        p.setOpaque(false); p.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.setMaximumSize(new Dimension(Integer.MAX_VALUE, 32)); return p;
    }
    private JLabel sectionLabel(String text) {
        JLabel l = new JLabel(text); l.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
        l.setForeground(C_LBL); l.setAlignmentX(Component.LEFT_ALIGNMENT); return l;
    }
    private JDialog popupDialog(String title) {
        JDialog d = new JDialog(this, title, true);
        d.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE); return d;
    }
    private JPanel infoBanner(String text) {
        JPanel b = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 2));
        b.setBackground(new Color(0xFF, 0xF5, 0xE6));
        b.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(C_SEC_BOR, 1),
                BorderFactory.createEmptyBorder(4, 8, 4, 8)));
        b.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel l = new JLabel(text); l.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));
        l.setForeground(new Color(0x6B, 0x4C, 0x2A)); b.add(l); return b;
    }
    private JLabel pathLabel(String path) {
        JLabel lbl = new JLabel(path.isEmpty() ? "No file selected" : new File(path).getName());
        lbl.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10)); lbl.setForeground(new Color(0x444444)); return lbl;
    }
    private JPanel pyExeRow(JDialog parent) {
        JPanel row = new JPanel(new BorderLayout(6, 0)); row.setOpaque(false);
        JButton br = new JButton("Browse...");
        br.addActionListener(e -> {
            JFileChooser fc = new JFileChooser();
            if (fc.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION)
                tfPythonExe.setText(fc.getSelectedFile().getAbsolutePath());
        });
        row.add(new JLabel("Path: "), BorderLayout.WEST);
        row.add(tfPythonExe, BorderLayout.CENTER);
        row.add(br, BorderLayout.EAST); return row;
    }
    private JTextArea infoArea() {
        JTextArea ta = new JTextArea(3, 0); ta.setEditable(false);
        ta.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));
        ta.setBackground(new Color(0xF5F5F5)); ta.setForeground(C_LBL);
        ta.setBorder(BorderFactory.createEmptyBorder(3, 6, 3, 6));
        ta.setText("No image selected."); return ta;
    }
    private JPanel buildLogPanel(JTextArea log) {
        JScrollPane logSc = new JScrollPane(log); logSc.setBorder(null);
        logSc.setPreferredSize(new Dimension(0, 120));
        JLabel hdr = new JLabel("  Pipeline Log", SwingConstants.LEFT);
        hdr.setBackground(C_NAV_BG); hdr.setForeground(Color.WHITE); hdr.setOpaque(true);
        hdr.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
        hdr.setBorder(BorderFactory.createEmptyBorder(3, 10, 3, 10));
        JButton clear = new JButton("Clear");
        clear.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 10));
        clear.setMargin(new Insets(1, 6, 1, 6)); clear.setFocusPainted(false);
        clear.addActionListener(e -> log.setText(""));
        JPanel hdrRow = new JPanel(new BorderLayout()); hdrRow.setBackground(C_NAV_BG);
        hdrRow.add(hdr, BorderLayout.WEST); hdrRow.add(clear, BorderLayout.EAST);
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createMatteBorder(2, 0, 0, 0, C_ACCENT));
        panel.add(hdrRow, BorderLayout.NORTH); panel.add(logSc, BorderLayout.CENTER); return panel;
    }
    private void sep(JPanel p) {
        JSeparator s = new JSeparator(); s.setAlignmentX(Component.LEFT_ALIGNMENT); p.add(s);
    }
    private JTable makeTable(String... cols) {
        JTable t = new JTable(new DefaultTableModel(cols, 0));
        t.setAutoCreateRowSorter(true); t.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        t.getTableHeader().setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
        t.setFillsViewportHeight(true); return t;
    }
    private JPanel wrapTable(JTable t, String hint) {
        JPanel root = new JPanel(new BorderLayout());
        root.add(new JScrollPane(t), BorderLayout.CENTER);
        JLabel h = new JLabel("   " + hint);
        h.setFont(new Font(Font.SANS_SERIF, Font.ITALIC, 11)); h.setForeground(Color.GRAY);
        root.add(h, BorderLayout.SOUTH); return root;
    }
    private JFileChooser browseFC(String startPath, String dialogTitle, JDialog parent) {
        String startDir = (startPath.isEmpty() || !new File(startPath).exists())
                ? System.getProperty("user.home") : new File(startPath).getParent();
        JFileChooser fc = new JFileChooser(startDir);
        fc.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("TIFF files", "tif", "tiff"));
        fc.setDialogTitle(dialogTitle);
        return (fc.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION) ? fc : null;
    }
}
