package sc.fiji.rogueFiber;

import ij.IJ;
import ij.ImagePlus;
import ij.WindowManager;
import ij.measure.Calibration;

import javax.swing.*;
import javax.swing.border.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.*;
import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.nio.file.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.List;

/**
 * SA-RFQ Main Dialog  v3.0
 * Easy/Advanced mode toggle, preset save/load, probability-map input,
 * full Stage 1 reliability parameters, known reference direction.
 */
public class RogueFiberDialog extends JFrame {

    // ── Clemson colours ───────────────────────────────────────
    private static final Color ORANGE    = new Color(0xF5, 0x66, 0x00);
    private static final Color PURPLE    = new Color(0x52, 0x2D, 0x80);
    private static final Color LIGHT_BG  = new Color(0xFF, 0xFD, 0xF8);
    private static final Color HEADER_FG = Color.WHITE;

    // ── Input paths ───────────────────────────────────────────
    private String probMapPath    = "";   // mandatory
    private String inputMapPath   = "";   // optional precomputed label map
    private String envelopePath   = "";   // optional precomputed M_env
    private String coreMaskPath   = "";   // optional precomputed M_core
    private String markersPath    = "";   // optional precomputed markers
    private String outputDir      = "";

    // ── Path labels ───────────────────────────────────────────
    private JLabel lbProbMap, lbInputMap, lbEnvMask,
                   lbCoreMask, lbMarkers, lbOutputDir;

    // ── Voxel spinners ────────────────────────────────────────
    private JSpinner spVoxelX, spVoxelY, spVoxelZ;

    // ── Algorithm ─────────────────────────────────────────────
    private JComboBox<String> cbAlgorithm;

    // ── Probability thresholds ────────────────────────────────
    private JSpinner spProbCoreThr, spProbEnvThr, spFiberChannel;

    // ── Stage 1 reliability ───────────────────────────────────
    private JSpinner spMinVoxels, spMinZSpan;
    private JSpinner spMinEnvSupport, spMinCoreSupport, spNCoreMin;
    private JSpinner spMinMeanProb, spMinBoundary, spMaxJunctions;
    private JSpinner spMinAniso;
    private JCheckBox cbDisableAniso, cbIncludeFlagged;

    // ── Algorithm B ───────────────────────────────────────────
    private JSpinner spMinPxPerSlice, spMaxCentroidJump;
    private JSpinner spSplineDegree, spStraightness, spOutlierSigma;

    // ── Stage 3 ───────────────────────────────────────────────
    private JComboBox<String> cbWeightMode;
    private JTextField tfThresholds;
    private JSpinner   spPrimaryThreshold;
    private JComboBox<String> cbReferenceMode;
    private JSpinner spKnownVrefZ, spKnownVrefY, spKnownVrefX;
    private JPanel   pnlKnownRef;
    private JSpinner spAlgoDisagreeThr;

    // ── Output ────────────────────────────────────────────────
    private JSpinner  spHistBins, spPlotDpi;
    private JCheckBox cbOpenFolder, cbLoadResults, cbShowLog;

    // ── Python ────────────────────────────────────────────────
    private JTextField tfPythonExe;

    // ── Easy/Advanced ─────────────────────────────────────────
    private JCheckBox cbAdvancedMode;
    private List<JComponent> advancedWidgets = new ArrayList<>();

    // ── Results tab ───────────────────────────────────────────
    private JTextArea     runningLog;
    private JTable        dataTable;
    private DefaultTableModel tableModel;
    private JTabbedPane   resultsTabs;

    // ── Run state ─────────────────────────────────────────────
    private PythonRunner  currentRunner;
    private JButton       btnRun, btnStop;

    // ── Main tabs ─────────────────────────────────────────────
    private JTabbedPane   mainTabs;

    // ─────────────────────────────────────────────────────────

    public RogueFiberDialog() {
        super("Rogue Fiber Quantification");
        setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        setBackground(LIGHT_BG);
        buildUI();
        loadPrefs();
        pack();
        setMinimumSize(new Dimension(780, 680));
        setLocationRelativeTo(null);
    }

    // ── UI construction ───────────────────────────────────────

    private void buildUI() {
        JPanel root = new JPanel(new BorderLayout(0, 0));
        root.setBackground(LIGHT_BG);

        root.add(buildHeader(), BorderLayout.NORTH);

        mainTabs = new JTabbedPane();
        mainTabs.setFont(mainTabs.getFont().deriveFont(Font.BOLD, 13f));
        mainTabs.addTab("Analysis", buildAnalysisTab());
        mainTabs.addTab("Results",  buildResultsTab());
        root.add(mainTabs, BorderLayout.CENTER);
        root.add(buildFooter(), BorderLayout.SOUTH);

        setContentPane(root);
    }

    private JPanel buildHeader() {
        JPanel p = new JPanel(new BorderLayout());
        p.setBackground(ORANGE);
        p.setBorder(BorderFactory.createEmptyBorder(12, 18, 12, 18));

        JLabel title = new JLabel("Rogue Fiber Quantification");
        title.setFont(new Font("SansSerif", Font.BOLD, 22));
        title.setForeground(HEADER_FG);
        p.add(title, BorderLayout.WEST);

        JLabel sub = new JLabel(
            "<html><i>SA-RFQ: Segmentation-Aware Analysis &bull; "
            + "Clemson University &bull; v3.0</i></html>");
        sub.setFont(new Font("SansSerif", Font.PLAIN, 11));
        sub.setForeground(HEADER_FG);
        p.add(sub, BorderLayout.SOUTH);
        return p;
    }

    private JPanel buildAnalysisTab() {
        JPanel p = new JPanel(new BorderLayout(5, 5));
        p.setBackground(LIGHT_BG);
        p.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        // Easy/Advanced toggle + preset buttons at top
        p.add(buildModeBar(), BorderLayout.NORTH);

        JScrollPane scroll = new JScrollPane(buildAllSections());
        scroll.setBorder(null);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        p.add(scroll, BorderLayout.CENTER);
        return p;
    }

    private JPanel buildModeBar() {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        p.setBackground(LIGHT_BG);

        cbAdvancedMode = new JCheckBox("Advanced Mode");
        cbAdvancedMode.setFont(cbAdvancedMode.getFont().deriveFont(Font.BOLD));
        cbAdvancedMode.setBackground(LIGHT_BG);
        cbAdvancedMode.setToolTipText(
            "Show all reliability and algorithm parameters (for power users).");
        cbAdvancedMode.addActionListener(e -> applyModeVisibility());
        p.add(cbAdvancedMode);

        p.add(Box.createHorizontalStrut(20));

        JButton btnSave = new JButton("Save Preset...");
        btnSave.setToolTipText("Save all current parameters to a .properties file.");
        btnSave.addActionListener(e -> savePreset());
        p.add(btnSave);

        JButton btnLoad = new JButton("Load Preset...");
        btnLoad.setToolTipText("Restore parameters from a previously saved preset.");
        btnLoad.addActionListener(e -> loadPreset());
        p.add(btnLoad);

        JButton btnReset = new JButton("Reset Defaults");
        btnReset.addActionListener(e -> {
            RogueFiberPrefs.resetDefaults();
            loadPrefs();
            applyModeVisibility();
        });
        p.add(btnReset);
        return p;
    }

    private JPanel buildAllSections() {
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setBackground(LIGHT_BG);

        p.add(buildSection("1 — Input Files",          buildInputsPanel()));
        p.add(Box.createVerticalStrut(6));
        p.add(buildSection("2 — Voxel Spacing",        buildVoxelPanel()));
        p.add(Box.createVerticalStrut(6));
        p.add(buildSection("3 — Algorithm",            buildAlgorithmPanel()));
        p.add(Box.createVerticalStrut(6));
        p.add(buildSection("4 — Probability Thresholds (Stage 1)",
                           buildProbabilityPanel()));
        p.add(Box.createVerticalStrut(6));
        p.add(buildSection("5 — Reliability Screening (Stage 1)",
                           buildReliabilityPanel()));
        p.add(Box.createVerticalStrut(6));
        p.add(buildSection("6 — Centerline Parameters (Algo B)",
                           buildCenterlinePanel()));
        p.add(Box.createVerticalStrut(6));
        p.add(buildSection("7 — Classification & Reference (Stage 3)",
                           buildClassificationPanel()));
        p.add(Box.createVerticalStrut(6));
        p.add(buildSection("8 — Output & Python",      buildOutputPanel()));
        p.add(Box.createVerticalStrut(6));
        return p;
    }

    // ── Section factory ───────────────────────────────────────

    private JPanel buildSection(String title, JPanel content) {
        JPanel outer = new JPanel(new BorderLayout(0, 0));
        outer.setBackground(LIGHT_BG);
        outer.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(PURPLE, 1, true),
            BorderFactory.createEmptyBorder(0, 0, 4, 0)));

        JLabel hdr = new JLabel("  " + title);
        hdr.setOpaque(true);
        hdr.setBackground(PURPLE);
        hdr.setForeground(HEADER_FG);
        hdr.setFont(hdr.getFont().deriveFont(Font.BOLD, 12f));
        hdr.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        outer.add(hdr, BorderLayout.NORTH);
        outer.add(content, BorderLayout.CENTER);
        return outer;
    }

    // ── 1. Input files ────────────────────────────────────────

    private JPanel buildInputsPanel() {
        JPanel p = new JPanel(new GridBagLayout());
        p.setBackground(LIGHT_BG);
        p.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        GridBagConstraints gc = new GridBagConstraints();
        gc.insets = new Insets(3, 4, 3, 4);
        gc.fill   = GridBagConstraints.HORIZONTAL;
        int row   = 0;

        // Mandatory header
        gc.gridx = 0; gc.gridy = row++; gc.gridwidth = 3; gc.weightx = 1;
        JLabel mandHdr = new JLabel("  MANDATORY INPUT");
        mandHdr.setOpaque(true); mandHdr.setBackground(new Color(0xE8F5E9));
        mandHdr.setForeground(new Color(0x1B5E20));
        mandHdr.setFont(mandHdr.getFont().deriveFont(Font.BOLD, 11f));
        mandHdr.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
        p.add(mandHdr, gc); gc.gridwidth = 1;

        // 1. Instance label map (MANDATORY)
        lbInputMap = pathLabel("[not selected]");
        row = addFileRow(p, gc, row, "Instance Label Map  L  *",
                lbInputMap, true,
                "Segmentation instance label map (uint16 ZYX TIFF). REQUIRED.",
                e -> browseInputMap(),
                e -> { inputMapPath = ""; lbInputMap.setText("[not selected]"); });

        // Optional header
        gc.gridx = 0; gc.gridy = row++; gc.gridwidth = 3;
        JLabel optHdr = new JLabel("  OPTIONAL — probability map + precomputed masks");
        optHdr.setOpaque(true); optHdr.setBackground(new Color(0xE3F2FD));
        optHdr.setForeground(new Color(0x0D47A1));
        optHdr.setFont(optHdr.getFont().deriveFont(Font.BOLD, 11f));
        optHdr.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
        p.add(optHdr, gc); gc.gridwidth = 1;

        // 2. Probability map (OPTIONAL — enables SA-RFQ Stage 1 if provided)
        lbProbMap = pathLabel("[not selected — basic filtering will be used]");
        row = addFileRow(p, gc, row, "Weka Probability Map  P_f",
                lbProbMap, false,
                "Weka fiber probability map (float 0-1, ZYX TIFF). Optional.\n"
                + "If provided: full SA-RFQ Stage 1 reliability screening runs.\n"
                + "If omitted:  basic filtering (voxels, Z-span, anisotropy) is used.",
                e -> browseProbMap(), null);

        // 3. Envelope mask (optional)
        lbEnvMask = pathLabel("[auto-compute: M_env = P_f > " + RogueFiberPrefs.DEF_PROB_ENV_THR + "]");
        row = addFileRow(p, gc, row, "Fiber Envelope Mask  M_env",
                lbEnvMask, false,
                "Precomputed fiber envelope mask (binary ZYX TIFF, P_f > 0.35). "
                + "If blank, computed from the probability map.",
                e -> browseFile("Select Fiber Envelope Mask", envelopePath,
                                path -> { envelopePath = path; lbEnvMask.setText(fname(path)); }),
                e -> { envelopePath = ""; lbEnvMask.setText("[auto-compute]"); });

        // 4. Core mask (optional)
        lbCoreMask = pathLabel("[auto-compute: M_core = P_f > " + RogueFiberPrefs.DEF_PROB_CORE_THR + "]");
        row = addFileRow(p, gc, row, "Fiber Core Mask  M_core",
                lbCoreMask, false,
                "Precomputed high-confidence fiber core mask (binary ZYX TIFF, P_f > 0.80). "
                + "If blank, computed from the probability map.",
                e -> browseFile("Select Fiber Core Mask", coreMaskPath,
                                path -> { coreMaskPath = path; lbCoreMask.setText(fname(path)); }),
                e -> { coreMaskPath = ""; lbCoreMask.setText("[auto-compute]"); });

        // 5. Marker/seed map (optional)
        lbMarkers = pathLabel("[auto-generate from M_core]");
        row = addFileRow(p, gc, row, "Seed / Marker Map",
                lbMarkers, false,
                "Precomputed seed/marker map for watershed (int32 ZYX TIFF). "
                + "If blank, generated by cleaning and labelling M_core.",
                e -> browseFile("Select Seed / Marker Map", markersPath,
                                path -> { markersPath = path; lbMarkers.setText(fname(path)); }),
                e -> { markersPath = ""; lbMarkers.setText("[auto-generate]"); });

        // Separator
        gc.gridx = 0; gc.gridy = row++; gc.gridwidth = 3;
        p.add(new JSeparator(), gc); gc.gridwidth = 1;

        // 6. Output directory (mandatory)
        lbOutputDir = pathLabel("[not selected]");
        row = addFileRow(p, gc, row, "Output Directory  *",
                lbOutputDir, true,
                "Folder where all results will be saved.",
                e -> browseOutputDir(), null);

        return p;
    }

    /** Add a file-row to a GridBagLayout panel. Returns next row index. */
    private int addFileRow(JPanel p, GridBagConstraints gc,
                           int row, String labelText, JLabel pathLabel,
                           boolean mandatory, String tooltip,
                           java.awt.event.ActionListener browseAction,
                           java.awt.event.ActionListener clearAction) {
        JLabel lbl = mandatory ? boldLabel(labelText + ":") : new JLabel(labelText + ":");
        if (tooltip != null) lbl.setToolTipText(tooltip);
        gc.gridx = 0; gc.gridy = row; gc.weightx = 0; gc.fill = GridBagConstraints.NONE;
        p.add(lbl, gc);
        gc.gridx = 1; gc.weightx = 1; gc.fill = GridBagConstraints.HORIZONTAL;
        p.add(pathLabel, gc);
        JPanel btns = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
        btns.setBackground(LIGHT_BG);
        JButton btnB = new JButton("Browse...");
        btnB.addActionListener(browseAction);
        btns.add(btnB);
        if (clearAction != null) {
            JButton btnC = new JButton("Clear");
            btnC.addActionListener(clearAction);
            btns.add(btnC);
        }
        gc.gridx = 2; gc.weightx = 0; gc.fill = GridBagConstraints.NONE;
        p.add(btns, gc);
        return row + 1;
    }

    private String fname(String path) {
        return path == null || path.isEmpty() ? "[not selected]" : new java.io.File(path).getName();
    }

    // ── 2. Voxel spacing ──────────────────────────────────────

    private JPanel buildVoxelPanel() {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 6));
        p.setBackground(LIGHT_BG);

        spVoxelX = dblSpinner(RogueFiberPrefs.DEF_VOXEL_X, 0.001, 999, 0.001);
        spVoxelY = dblSpinner(RogueFiberPrefs.DEF_VOXEL_Y, 0.001, 999, 0.001);
        spVoxelZ = dblSpinner(RogueFiberPrefs.DEF_VOXEL_Z, 0.001, 999, 0.001);

        p.add(new JLabel("X (µm):"));  p.add(spVoxelX);
        p.add(new JLabel("Y (µm):"));  p.add(spVoxelY);
        p.add(new JLabel("Z (µm):"));  p.add(spVoxelZ);

        JButton btnAuto = new JButton("Auto-read from open image");
        btnAuto.setToolTipText("Reads voxel calibration from the currently open Fiji image.");
        btnAuto.addActionListener(e -> autoReadVoxelSpacing());
        p.add(btnAuto);
        return p;
    }

    // ── 3. Algorithm ──────────────────────────────────────────

    private JPanel buildAlgorithmPanel() {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 6));
        p.setBackground(LIGHT_BG);
        cbAlgorithm = new JComboBox<>(new String[]{"BOTH", "PCA", "CENTERLINE"});
        cbAlgorithm.setToolTipText(
            "BOTH: run PCA and Centerline in parallel.\n"
            + "PCA: fast, straight-fiber assumption.\n"
            + "CENTERLINE: drift-aware, needs fibers along Z.");
        p.add(new JLabel("Algorithm:")); p.add(cbAlgorithm);
        return p;
    }

    // ── 4. Probability thresholds ─────────────────────────────

    private JPanel buildProbabilityPanel() {
        JPanel p = new JPanel(new GridBagLayout());
        p.setBackground(LIGHT_BG);
        p.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        GridBagConstraints gc = new GridBagConstraints();
        gc.insets = new Insets(3, 6, 3, 6);
        gc.anchor = GridBagConstraints.WEST;
        int row = 0;

        spProbCoreThr  = dblSpinner(RogueFiberPrefs.DEF_PROB_CORE_THR, 0.0, 1.0, 0.05);
        spProbEnvThr   = dblSpinner(RogueFiberPrefs.DEF_PROB_ENV_THR,  0.0, 1.0, 0.05);
        spFiberChannel = new JSpinner(new SpinnerNumberModel(-1, -1, 9, 1));
        spFiberChannel.setPreferredSize(new Dimension(70, 24));
        spFiberChannel.setToolTipText("-1 = auto-detect (recommended)  |  0,1,2 = fixed channel index");
        addRow(p, gc, row++, "Core threshold (M_core = P_f > this):",
               spProbCoreThr,
               "Voxels above this are high-confidence fiber core seeds.");
        addRow(p, gc, row++, "Envelope threshold (M_env = P_f > this):",
               spProbEnvThr,
               "Voxels above this define the admissible fiber domain.");
        addRow(p, gc, row++, "Fiber channel (-1 = auto-detect):",
               spFiberChannel,
               "Which channel of a multi-class Weka map contains fiber probability.\n"
               + "-1: auto-detect using anisotropy algorithm (recommended).\n"
               + "0, 1, 2 ...: fixed channel index (override if auto is wrong).");
        return p;
    }

    // ── 5. Reliability screening ──────────────────────────────

    private JPanel buildReliabilityPanel() {
        JPanel p = new JPanel(new GridBagLayout());
        p.setBackground(LIGHT_BG);
        p.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        GridBagConstraints gc = new GridBagConstraints();
        gc.insets = new Insets(3, 6, 3, 6);
        gc.anchor = GridBagConstraints.WEST;
        int row = 0;

        spMinVoxels      = intSpinner(RogueFiberPrefs.DEF_MIN_VOXELS, 1, 1000000, 50);
        spMinZSpan       = intSpinner(RogueFiberPrefs.DEF_MIN_Z_SPAN, 1, 10000, 1);
        spMinEnvSupport  = dblSpinner(RogueFiberPrefs.DEF_MIN_ENV_SUPPORT,  0.0, 1.0, 0.05);
        spMinCoreSupport = dblSpinner(RogueFiberPrefs.DEF_MIN_CORE_SUPPORT, 0.0, 1.0, 0.01);
        spNCoreMin       = intSpinner(RogueFiberPrefs.DEF_N_CORE_MIN, 0, 100000, 5);
        spMinMeanProb    = dblSpinner(RogueFiberPrefs.DEF_MIN_MEAN_PROB, 0.0, 1.0, 0.05);
        spMinAniso       = dblSpinner(RogueFiberPrefs.DEF_MIN_ANISO, 0.0, 9999, 0.5);
        spMaxJunctions   = intSpinner(RogueFiberPrefs.DEF_MAX_JUNCTIONS, 0, 100, 1);
        spMinBoundary    = dblSpinner(RogueFiberPrefs.DEF_MIN_BOUNDARY, 0.0, 100, 0.5);
        cbDisableAniso   = new JCheckBox("Disable anisotropy filter");
        cbDisableAniso.setBackground(LIGHT_BG);
        cbIncludeFlagged = new JCheckBox("Include seed-flagged labels in analysis");
        cbIncludeFlagged.setBackground(LIGHT_BG);
        cbIncludeFlagged.setToolTipText(
            "Labels with 0 or 2+ seed markers are flagged but not rejected.\n"
            + "Tick to include them in orientation analysis.");

        // Easy-mode: show only the basics
        addRow(p, gc, row++, "Min voxels per fiber:", spMinVoxels,
               "Minimum label size (voxels).");
        addRow(p, gc, row++, "Min Z-span (slices):", spMinZSpan,
               "Minimum extent along Z axis.");
        addRow(p, gc, row++, "Min envelope support η_env:", spMinEnvSupport,
               "|L_i ∩ M_env| / |L_i|  must be >= this.");

        // Advanced-only widgets
        JPanel adv1 = addRow(p, gc, row++, "Min core support η_core:", spMinCoreSupport,
               "|L_i ∩ M_core| / |L_i|  must be >= this (OR abs count >= N_core_min).");
        JPanel adv2 = addRow(p, gc, row++, "Min absolute core voxels N_core_min:", spNCoreMin,
               "Alternative to ratio: accept if core voxel count >= this.");
        JPanel adv3 = addRow(p, gc, row++, "Min mean fiber probability P_min:", spMinMeanProb,
               "Mean P_f over label voxels must be >= this.");
        JPanel adv4 = addRow(p, gc, row++, "Min anisotropy λ₁/λ₂:", spMinAniso,
               "Fiber elongation ratio. Low = blob-like (rejected).");
        JPanel adv5 = addRow(p, gc, row++, "Max skeleton junctions J_max:", spMaxJunctions,
               "Junction voxels in 3D skeleton. 0 or 1 for clean single fibers.");
        JPanel adv6 = addRow(p, gc, row++, "Boundary flag distance D_min (flag only):", spMinBoundary,
               "D10 < this -> label flagged as boundary-uncertain (not rejected).");

        gc.gridx = 0; gc.gridy = row++; gc.gridwidth = 3;
        p.add(cbDisableAniso, gc);
        gc.gridy = row++;
        p.add(cbIncludeFlagged, gc);
        gc.gridwidth = 1;

        advancedWidgets.addAll(Arrays.asList(
            adv1, adv2, adv3, adv4, adv5, adv6, cbDisableAniso));
        return p;
    }

    // ── 6. Centerline parameters ──────────────────────────────

    private JPanel buildCenterlinePanel() {
        JPanel p = new JPanel(new GridBagLayout());
        p.setBackground(LIGHT_BG);
        p.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        GridBagConstraints gc = new GridBagConstraints();
        gc.insets = new Insets(3, 6, 3, 6);
        gc.anchor = GridBagConstraints.WEST;
        int row = 0;

        spMinPxPerSlice  = intSpinner(RogueFiberPrefs.DEF_MIN_PX_PER_SLICE,  1, 10000, 1);
        spStraightness   = dblSpinner(RogueFiberPrefs.DEF_STRAIGHTNESS_CUTOFF, 0.0, 1.0, 0.01);
        spSplineDegree   = intSpinner(RogueFiberPrefs.DEF_SPLINE_DEGREE, 1, 5, 1);
        spOutlierSigma   = dblSpinner(RogueFiberPrefs.DEF_OUTLIER_SIGMA, 0.5, 10.0, 0.5);
        spMaxCentroidJump= dblSpinner(RogueFiberPrefs.DEF_MAX_CENTROID_JUMP, 0.0, 9999, 1.0);

        addRow(p, gc, row++, "Min pixels per slice:", spMinPxPerSlice,
               "Slices with fewer pixels are skipped.");
        addRow(p, gc, row++, "Straightness index cutoff:", spStraightness,
               "Fibers below this are flagged as kinked (e2e/arc length).");

        JPanel adv1 = addRow(p, gc, row++, "Spline degree:", spSplineDegree,
               "B-spline polynomial degree for centerline fitting.");
        JPanel adv2 = addRow(p, gc, row++, "Outlier rejection sigma:", spOutlierSigma,
               "Centroid points beyond mean + N*sigma are removed.");
        JPanel adv3 = addRow(p, gc, row++, "Max centroid jump (µm, 0=off):", spMaxCentroidJump,
               "Skip slices where centroid jumps more than this distance.");
        advancedWidgets.addAll(Arrays.asList(adv1, adv2, adv3));
        return p;
    }

    // ── 7. Classification & reference ─────────────────────────

    private JPanel buildClassificationPanel() {
        JPanel p = new JPanel(new GridBagLayout());
        p.setBackground(LIGHT_BG);
        p.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        GridBagConstraints gc = new GridBagConstraints();
        gc.insets = new Insets(3, 6, 3, 6);
        gc.anchor = GridBagConstraints.WEST;
        int row = 0;

        cbWeightMode        = new JComboBox<>(new String[]{"length", "voxels", "none"});
        tfThresholds        = new JTextField("5,10,15,20", 14);
        spPrimaryThreshold  = intSpinner(RogueFiberPrefs.DEF_PRIMARY_THRESHOLD, 1, 90, 1);
        cbReferenceMode     = new JComboBox<>(
            new String[]{"data_driven", "known", "both"});
        spKnownVrefZ        = dblSpinner(0.0, -1.0, 1.0, 0.1);
        spKnownVrefY        = dblSpinner(0.0, -1.0, 1.0, 0.1);
        spKnownVrefX        = dblSpinner(1.0, -1.0, 1.0, 0.1);
        spAlgoDisagreeThr   = dblSpinner(RogueFiberPrefs.DEF_ALGO_DISAGREE_THR, 0, 90, 1.0);

        addRow(p, gc, row++, "Weight mode:", cbWeightMode,
               "How to weight fibers when computing global reference direction.");
        addRow(p, gc, row++, "Threshold angles (comma-separated, deg):", tfThresholds,
               "Rogue classification thresholds, e.g. 5,10,15,20.");
        addRow(p, gc, row++, "Primary threshold (deg):", spPrimaryThreshold,
               "Threshold used for rogue label TIFF outputs.");

        // Reference mode + known direction
        addRow(p, gc, row++, "Reference mode:", cbReferenceMode,
               "data_driven: computed from population.\n"
               + "known: user-specified direction.\nboth: compute both.");
        cbReferenceMode.addActionListener(e -> updateRefPanelVisibility());

        pnlKnownRef = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        pnlKnownRef.setBackground(LIGHT_BG);
        pnlKnownRef.add(new JLabel("Known v_ref  Z:"));
        pnlKnownRef.add(spKnownVrefZ);
        pnlKnownRef.add(new JLabel("Y:"));
        pnlKnownRef.add(spKnownVrefY);
        pnlKnownRef.add(new JLabel("X:"));
        pnlKnownRef.add(spKnownVrefX);
        pnlKnownRef.add(new JLabel("(will be normalised to unit vector)"));

        // Preset directions dropdown
        JComboBox<String> cbPresetDir = new JComboBox<>(
            new String[]{"Custom", "Z-axis (0,0,1)", "Y-axis (0,1,0)", "X-axis (1,0,0)"});
        cbPresetDir.addActionListener(e -> {
            String sel = (String) cbPresetDir.getSelectedItem();
            if (sel == null) return;
            if (sel.startsWith("Z")) { setVref(1, 0, 0); }
            else if (sel.startsWith("Y")) { setVref(0, 1, 0); }
            else if (sel.startsWith("X")) { setVref(0, 0, 1); }
        });
        pnlKnownRef.add(cbPresetDir);

        gc.gridx = 0; gc.gridy = row++; gc.gridwidth = 3;
        gc.fill = GridBagConstraints.HORIZONTAL;
        p.add(pnlKnownRef, gc);
        gc.gridwidth = 1; gc.fill = GridBagConstraints.NONE;

        JPanel adv1 = addRow(p, gc, row++,
               "Algo disagreement flag threshold (deg):", spAlgoDisagreeThr,
               "|theta_A - theta_B| > this -> high_disagreement_flag=True.");
        advancedWidgets.add(adv1);

        updateRefPanelVisibility();
        return p;
    }

    // ── 8. Output & Python ────────────────────────────────────

    private JPanel buildOutputPanel() {
        JPanel p = new JPanel(new GridBagLayout());
        p.setBackground(LIGHT_BG);
        p.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        GridBagConstraints gc = new GridBagConstraints();
        gc.insets = new Insets(3, 6, 3, 6);
        gc.anchor = GridBagConstraints.WEST;
        int row = 0;

        spHistBins    = intSpinner(RogueFiberPrefs.DEF_HIST_BINS, 10, 500, 10);
        spPlotDpi     = intSpinner(RogueFiberPrefs.DEF_PLOT_DPI,  72, 600, 25);
        cbOpenFolder  = new JCheckBox("Open output folder when done");
        cbLoadResults = new JCheckBox("Load result TIFFs in Fiji");
        cbShowLog     = new JCheckBox("Show log tab automatically");
        cbOpenFolder.setBackground(LIGHT_BG);
        cbLoadResults.setBackground(LIGHT_BG);
        cbShowLog.setBackground(LIGHT_BG);

        tfPythonExe = new JTextField(RogueFiberPrefs.DEF_PYTHON_EXE, 28);

        JPanel adv1 = addRow(p, gc, row++, "Histogram bins:", spHistBins, "");
        JPanel adv2 = addRow(p, gc, row++, "Plot DPI:", spPlotDpi, "");
        addRow(p, gc, row++, "Python executable:", tfPythonExe,
               "Full path e.g. C:\\Python311\\python.exe, or just 'python' if on PATH.");

        gc.gridx = 0; gc.gridy = row++; gc.gridwidth = 3;
        p.add(cbOpenFolder,  gc);
        gc.gridy = row++;
        p.add(cbLoadResults, gc);
        gc.gridy = row++;
        p.add(cbShowLog,     gc);
        gc.gridwidth = 1;

        advancedWidgets.addAll(Arrays.asList(adv1, adv2));
        return p;
    }

    // ── Results tab ───────────────────────────────────────────

    private JPanel buildResultsTab() {
        JPanel p = new JPanel(new BorderLayout(5, 5));
        p.setBackground(LIGHT_BG);
        p.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));

        resultsTabs = new JTabbedPane();
        resultsTabs.setFont(resultsTabs.getFont().deriveFont(13f));

        // Log tab
        runningLog = new JTextArea();
        runningLog.setEditable(false);
        runningLog.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        runningLog.setBackground(new Color(0x1E, 0x1E, 0x1E));
        runningLog.setForeground(new Color(0xD4, 0xD4, 0xD4));
        resultsTabs.addTab("Log", new JScrollPane(runningLog));

        // Data table tab
        tableModel = new DefaultTableModel(
            new String[]{"Label", "Misalignment (deg)", "Algorithm", "Rogue?", "Status"}, 0) {
            public boolean isCellEditable(int r, int c) { return false; }
        };
        dataTable = new JTable(tableModel);
        dataTable.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
        dataTable.setRowHeight(20);
        resultsTabs.addTab("Data Table", new JScrollPane(dataTable));

        p.add(resultsTabs, BorderLayout.CENTER);
        return p;
    }

    // ── Footer (Run / Stop / Save buttons) ────────────────────

    private JPanel buildFooter() {
        JPanel p = new JPanel(new BorderLayout(6, 0));
        p.setBackground(ORANGE);
        p.setBorder(BorderFactory.createEmptyBorder(8, 14, 8, 14));

        // Clemson logo text
        JLabel logo = new JLabel("<html><b><font color='white'>"
            + "CLEMS<font color='#F56600'>O</font>N</font></b></html>");
        logo.setFont(logo.getFont().deriveFont(Font.BOLD, 16f));
        p.add(logo, BorderLayout.WEST);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);

        btnRun = new JButton("Run Pipeline");
        btnRun.setBackground(PURPLE);
        btnRun.setForeground(Color.WHITE);
        btnRun.setFont(btnRun.getFont().deriveFont(Font.BOLD, 13f));
        btnRun.addActionListener(e -> onRun());

        btnStop = new JButton("Stop");
        btnStop.setEnabled(false);
        btnStop.addActionListener(e -> {
            if (currentRunner != null) currentRunner.stopProcess();
        });

        JButton btnSaveResults = new JButton("Save Results...");
        btnSaveResults.addActionListener(e -> saveResultsCsv());

        buttons.add(btnRun); buttons.add(btnStop); buttons.add(btnSaveResults);
        p.add(buttons, BorderLayout.EAST);

        JLabel credit = new JLabel("<html><i><font color='white'>Created by Raj</font></i></html>");
        credit.setFont(credit.getFont().deriveFont(10f));
        p.add(credit, BorderLayout.CENTER);
        return p;
    }

    // ── Run logic ─────────────────────────────────────────────

    private void onRun() {
        if (!validateInputs()) return;
        savePrefs();

        runningLog.setText("");
        tableModel.setRowCount(0);
        if (cbShowLog.isSelected()) mainTabs.setSelectedIndex(1);

        String     python     = tfPythonExe.getText().trim();
        List<Double> threshList = parseThresholds(tfThresholds.getText());
        Double     minAniso   = cbDisableAniso.isSelected() ? null
                                  : (Double) spMinAniso.getValue();
        String     refMode    = (String) cbReferenceMode.getSelectedItem();

        currentRunner = new PythonRunner(
            python,
            inputMapPath,               // instance label map (mandatory)
            outputDir,
            (Double)  spVoxelX.getValue(),
            (Double)  spVoxelY.getValue(),
            (Double)  spVoxelZ.getValue(),
            (String)  cbAlgorithm.getSelectedItem(),
            "full",
            (Integer) spMinVoxels.getValue(),
            (Integer) spMinZSpan.getValue(),
            minAniso,
            (Integer) spMinPxPerSlice.getValue(),
            (Double)  spMaxCentroidJump.getValue(),
            (Integer) spSplineDegree.getValue(),
            (Double)  spStraightness.getValue(),
            (Double)  spOutlierSigma.getValue(),
            (String)  cbWeightMode.getSelectedItem(),
            threshList,
            (Integer) spPrimaryThreshold.getValue(),
            refMode == null ? "known" : refMode,
            (Double)  spKnownVrefZ.getValue(),
            (Double)  spKnownVrefY.getValue(),
            (Double)  spKnownVrefX.getValue(),
            (Double)  spAlgoDisagreeThr.getValue(),
            (Integer) spHistBins.getValue(),
            (Integer) spPlotDpi.getValue(),
            this::appendLog,
            this::onRunDone
        );

        btnRun.setEnabled(false);
        btnStop.setEnabled(true);
        currentRunner.execute();
    }

    private void appendLog(String line) {
        SwingUtilities.invokeLater(() -> {
            runningLog.append(line + "\n");
            runningLog.setCaretPosition(runningLog.getDocument().getLength());
        });
    }

    private void onRunDone(boolean success) {
        SwingUtilities.invokeLater(() -> {
            btnRun.setEnabled(true);
            btnStop.setEnabled(false);
            if (success) {
                appendLog("\n[RFC] Pipeline completed successfully.");
                if (cbOpenFolder.isSelected()) openFolder(outputDir);
                if (cbLoadResults.isSelected()) loadResultsIntoTable();
                mainTabs.setSelectedIndex(1);
                resultsTabs.setSelectedIndex(1); // switch to Data Table
            } else {
                appendLog("\n[RFC] Pipeline failed. Check log above.");
            }
        });
    }

    // ── Validation ────────────────────────────────────────────

    private boolean validateInputs() {
        // Instance label map is MANDATORY
        if (inputMapPath.isEmpty() || !new java.io.File(inputMapPath).exists()) {
            JOptionPane.showMessageDialog(this,
                "Instance label map is required.\n\n"
                + "Please select your segmentation label map in Section 1 — Input Files.\n\n"
                + "Note: The Weka probability map is optional — providing it\n"
                + "enables the full SA-RFQ Stage 1 reliability screening.",
                "Missing Mandatory Input", JOptionPane.ERROR_MESSAGE);
            return false;
        }
        if (outputDir.isEmpty()) {
            JOptionPane.showMessageDialog(this,
                "Please select an output directory.", "Missing Input",
                JOptionPane.WARNING_MESSAGE);
            return false;
        }
        if (tfPythonExe.getText().trim().isEmpty()) {
            JOptionPane.showMessageDialog(this,
                "Please specify the Python executable.", "Missing Input",
                JOptionPane.WARNING_MESSAGE);
            return false;
        }
        // Warn if known reference selected but vector is zero
        String refMode = (String) cbReferenceMode.getSelectedItem();
        if (("known".equals(refMode) || "both".equals(refMode))) {
            double z = (Double) spKnownVrefZ.getValue();
            double y = (Double) spKnownVrefY.getValue();
            double x = (Double) spKnownVrefX.getValue();
            if (Math.abs(z) + Math.abs(y) + Math.abs(x) < 1e-6) {
                JOptionPane.showMessageDialog(this,
                    "Known reference direction is (0,0,0). "
                    + "Please enter a non-zero vector.", "Invalid Reference",
                    JOptionPane.WARNING_MESSAGE);
                return false;
            }
        }
        return true;
    }

    // ── Browse helpers ────────────────────────────────────────

    private void browseProbMap() {
        JFileChooser fc = tiffChooser("Select Weka Probability Map (optional TIFF)",
                                       probMapPath);
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        probMapPath = fc.getSelectedFile().getAbsolutePath();
        lbProbMap.setText(shorten(probMapPath));
        autoReadVoxelSpacing();
    }

    private void browseInputMap() {
        JFileChooser fc = tiffChooser("Select Instance Label Map (mandatory TIFF)", inputMapPath);
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        inputMapPath = fc.getSelectedFile().getAbsolutePath();
        lbInputMap.setText(shorten(inputMapPath));
        // Auto-fill output dir from label map parent folder
        if (outputDir.isEmpty()) {
            outputDir = fc.getSelectedFile().getParent();
            lbOutputDir.setText(shorten(outputDir));
        }
        autoReadVoxelSpacing();
    }

    /** Generic TIFF file browser — calls consumer with selected path. */
    private void browseFile(String title, String currentPath,
                            java.util.function.Consumer<String> onSelected) {
        JFileChooser fc = tiffChooser(title, currentPath);
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        onSelected.accept(fc.getSelectedFile().getAbsolutePath());
    }

    private void browseOutputDir() {
        JFileChooser fc = new JFileChooser(outputDir.isEmpty() ? null : new File(outputDir));
        fc.setDialogTitle("Select Output Directory");
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        outputDir = fc.getSelectedFile().getAbsolutePath();
        lbOutputDir.setText(shorten(outputDir));
    }

    private JFileChooser tiffChooser(String title, String startPath) {
        File start = startPath.isEmpty() ? null : new File(startPath).getParentFile();
        JFileChooser fc = new JFileChooser(start);
        fc.setDialogTitle(title);
        fc.setFileFilter(new FileNameExtensionFilter(
            "TIFF images (*.tif, *.tiff)", "tif", "tiff"));
        return fc;
    }

    // ── Auto-read voxel spacing ───────────────────────────────

    private void autoReadVoxelSpacing() {
        ImagePlus imp = WindowManager.getCurrentImage();
        if (imp == null) return;
        Calibration cal = imp.getCalibration();
        if (cal == null) return;
        double x = cal.pixelWidth;
        double y = cal.pixelHeight;
        double z = cal.pixelDepth;
        if (x > 0 && y > 0 && z > 0) {
            spVoxelX.setValue(x);
            spVoxelY.setValue(y);
            spVoxelZ.setValue(z);
            appendLog("[RFC] Auto-read voxel spacing from open image: "
                      + String.format("X=%.4f  Y=%.4f  Z=%.4f µm", x, y, z));
        }
    }

    // ── Preset save / load ────────────────────────────────────

    private void savePreset() {
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle("Save Parameter Preset");
        fc.setFileFilter(new FileNameExtensionFilter(
            "Properties files (*.properties)", "properties"));
        fc.setSelectedFile(new File("sarfq_preset_"
            + new SimpleDateFormat("yyyyMMdd").format(new Date()) + ".properties"));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File f = fc.getSelectedFile();
        if (!f.getName().endsWith(".properties"))
            f = new File(f.getAbsolutePath() + ".properties");

        Properties props = new Properties();
        props.setProperty("probMap",          probMapPath);
        props.setProperty("inputMap",         inputMapPath);
        props.setProperty("outputDir",        outputDir);
        props.setProperty("voxelX",           "" + spVoxelX.getValue());
        props.setProperty("voxelY",           "" + spVoxelY.getValue());
        props.setProperty("voxelZ",           "" + spVoxelZ.getValue());
        props.setProperty("algorithm",        (String) cbAlgorithm.getSelectedItem());
        props.setProperty("probCoreThr",      "" + spProbCoreThr.getValue());
        props.setProperty("probEnvThr",       "" + spProbEnvThr.getValue());
        props.setProperty("fiberChannel",     "" + spFiberChannel.getValue());
        props.setProperty("minVoxels",        "" + spMinVoxels.getValue());
        props.setProperty("minZSpan",         "" + spMinZSpan.getValue());
        props.setProperty("minEnvSupport",    "" + spMinEnvSupport.getValue());
        props.setProperty("minCoreSupport",   "" + spMinCoreSupport.getValue());
        props.setProperty("nCoreMin",         "" + spNCoreMin.getValue());
        props.setProperty("minMeanProb",      "" + spMinMeanProb.getValue());
        props.setProperty("minBoundary",      "" + spMinBoundary.getValue());
        props.setProperty("maxJunctions",     "" + spMaxJunctions.getValue());
        props.setProperty("minAniso",         "" + spMinAniso.getValue());
        props.setProperty("disableAniso",     "" + cbDisableAniso.isSelected());
        props.setProperty("includeFlagged",   "" + cbIncludeFlagged.isSelected());
        props.setProperty("minPxPerSlice",    "" + spMinPxPerSlice.getValue());
        props.setProperty("maxCentroidJump",  "" + spMaxCentroidJump.getValue());
        props.setProperty("splineDegree",     "" + spSplineDegree.getValue());
        props.setProperty("straightness",     "" + spStraightness.getValue());
        props.setProperty("outlierSigma",     "" + spOutlierSigma.getValue());
        props.setProperty("weightMode",       (String) cbWeightMode.getSelectedItem());
        props.setProperty("thresholds",       tfThresholds.getText());
        props.setProperty("primaryThreshold", "" + spPrimaryThreshold.getValue());
        props.setProperty("referenceMode",    (String) cbReferenceMode.getSelectedItem());
        props.setProperty("knownVrefZ",       "" + spKnownVrefZ.getValue());
        props.setProperty("knownVrefY",       "" + spKnownVrefY.getValue());
        props.setProperty("knownVrefX",       "" + spKnownVrefX.getValue());
        props.setProperty("algoDisagreeThr",  "" + spAlgoDisagreeThr.getValue());
        props.setProperty("histBins",         "" + spHistBins.getValue());
        props.setProperty("plotDpi",          "" + spPlotDpi.getValue());
        props.setProperty("pythonExe",        tfPythonExe.getText());
        props.setProperty("advancedMode",     "" + cbAdvancedMode.isSelected());

        try (FileOutputStream fos = new FileOutputStream(f)) {
            props.store(fos, "SA-RFQ Parameter Preset");
            JOptionPane.showMessageDialog(this,
                "Preset saved to:\n" + f.getAbsolutePath(),
                "Preset Saved", JOptionPane.INFORMATION_MESSAGE);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this,
                "Could not save preset: " + ex.getMessage(),
                "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void loadPreset() {
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle("Load Parameter Preset");
        fc.setFileFilter(new FileNameExtensionFilter(
            "Properties files (*.properties)", "properties"));
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;

        Properties props = new Properties();
        try (FileInputStream fis = new FileInputStream(fc.getSelectedFile())) {
            props.load(fis);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this,
                "Could not load preset: " + ex.getMessage(),
                "Error", JOptionPane.ERROR_MESSAGE);
            return;
        }

        probMapPath  = props.getProperty("probMap",  "");
        inputMapPath = props.getProperty("inputMap", "");
        outputDir    = props.getProperty("outputDir","");
        lbProbMap.setText(  probMapPath.isEmpty()  ? "[not selected]" : shorten(probMapPath));
        lbInputMap.setText( inputMapPath.isEmpty() ? "[optional]"     : shorten(inputMapPath));
        lbOutputDir.setText(outputDir.isEmpty()    ? "[not selected]" : shorten(outputDir));

        spVoxelX.setValue(dbl(props, "voxelX", RogueFiberPrefs.DEF_VOXEL_X));
        spVoxelY.setValue(dbl(props, "voxelY", RogueFiberPrefs.DEF_VOXEL_Y));
        spVoxelZ.setValue(dbl(props, "voxelZ", RogueFiberPrefs.DEF_VOXEL_Z));
        cbAlgorithm.setSelectedItem(props.getProperty("algorithm", "BOTH"));
        spProbCoreThr.setValue(dbl(props, "probCoreThr", 0.80));
        spProbEnvThr.setValue( dbl(props, "probEnvThr",  0.35));
        spFiberChannel.setValue(intProp(props, "fiberChannel", -1));
        spMinVoxels.setValue(  intProp(props, "minVoxels",  200));
        spMinZSpan.setValue(   intProp(props, "minZSpan",    10));
        spMinEnvSupport.setValue( dbl(props, "minEnvSupport",  0.95));
        spMinCoreSupport.setValue(dbl(props, "minCoreSupport", 0.10));
        spNCoreMin.setValue(   intProp(props, "nCoreMin", 10));
        spMinMeanProb.setValue(   dbl(props, "minMeanProb",  0.50));
        spMinBoundary.setValue(   dbl(props, "minBoundary",  2.0));
        spMaxJunctions.setValue(intProp(props, "maxJunctions", 1));
        spMinAniso.setValue(      dbl(props, "minAniso", 2.0));
        cbDisableAniso.setSelected(  Boolean.parseBoolean(props.getProperty("disableAniso","false")));
        cbIncludeFlagged.setSelected(Boolean.parseBoolean(props.getProperty("includeFlagged","true")));
        spMinPxPerSlice.setValue( intProp(props, "minPxPerSlice", 5));
        spMaxCentroidJump.setValue(dbl(props, "maxCentroidJump", 0.0));
        spSplineDegree.setValue(  intProp(props, "splineDegree", 3));
        spStraightness.setValue(    dbl(props, "straightness", 0.95));
        spOutlierSigma.setValue(    dbl(props, "outlierSigma", 3.0));
        cbWeightMode.setSelectedItem(props.getProperty("weightMode", "length"));
        tfThresholds.setText(props.getProperty("thresholds", "5,10,15,20"));
        spPrimaryThreshold.setValue(intProp(props, "primaryThreshold", 15));
        cbReferenceMode.setSelectedItem(props.getProperty("referenceMode", "known"));
        spKnownVrefZ.setValue(dbl(props, "knownVrefZ", 0.0));
        spKnownVrefY.setValue(dbl(props, "knownVrefY", 0.0));
        spKnownVrefX.setValue(dbl(props, "knownVrefX", 1.0));
        spAlgoDisagreeThr.setValue(dbl(props, "algoDisagreeThr", 10.0));
        spHistBins.setValue(intProp(props, "histBins", 60));
        spPlotDpi.setValue(intProp(props, "plotDpi", 250));
        tfPythonExe.setText(props.getProperty("pythonExe", "python"));
        cbAdvancedMode.setSelected(Boolean.parseBoolean(props.getProperty("advancedMode","false")));
        applyModeVisibility();
        updateRefPanelVisibility();

        JOptionPane.showMessageDialog(this,
            "Preset loaded from:\n" + fc.getSelectedFile().getAbsolutePath(),
            "Preset Loaded", JOptionPane.INFORMATION_MESSAGE);
    }

    // ── Prefs load / save ─────────────────────────────────────

    private void loadPrefs() {
        tfPythonExe.setText(RogueFiberPrefs.get(
            RogueFiberPrefs.KEY_PYTHON_EXE, RogueFiberPrefs.DEF_PYTHON_EXE));

        probMapPath  = RogueFiberPrefs.get(RogueFiberPrefs.KEY_PROB_MAP,       "");
        inputMapPath = RogueFiberPrefs.get(RogueFiberPrefs.KEY_INPUT_MAP,      "");
        envelopePath = RogueFiberPrefs.get(RogueFiberPrefs.KEY_ENVELOPE_MASK,  "");
        coreMaskPath = RogueFiberPrefs.get(RogueFiberPrefs.KEY_CORE_MASK,      "");
        markersPath  = RogueFiberPrefs.get(RogueFiberPrefs.KEY_MARKERS,        "");
        outputDir    = RogueFiberPrefs.get(RogueFiberPrefs.KEY_OUTPUT_DIR,     "");
        lbProbMap.setText(  probMapPath.isEmpty()  ? "[not selected]"          : shorten(probMapPath));
        lbInputMap.setText( inputMapPath.isEmpty() ? "[auto-generate]"         : shorten(inputMapPath));
        lbEnvMask.setText(  envelopePath.isEmpty() ? "[auto-compute]"          : shorten(envelopePath));
        lbCoreMask.setText( coreMaskPath.isEmpty() ? "[auto-compute]"          : shorten(coreMaskPath));
        lbMarkers.setText(  markersPath.isEmpty()  ? "[auto-generate]"         : shorten(markersPath));
        lbOutputDir.setText(outputDir.isEmpty()    ? "[not selected]"          : shorten(outputDir));

        spVoxelX.setValue(RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_VOXEL_X, RogueFiberPrefs.DEF_VOXEL_X));
        spVoxelY.setValue(RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_VOXEL_Y, RogueFiberPrefs.DEF_VOXEL_Y));
        spVoxelZ.setValue(RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_VOXEL_Z, RogueFiberPrefs.DEF_VOXEL_Z));
        cbAlgorithm.setSelectedItem(RogueFiberPrefs.get(RogueFiberPrefs.KEY_ALGORITHM, "BOTH"));
        spProbCoreThr.setValue(RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_PROB_CORE_THR, 0.80));
        spProbEnvThr.setValue( RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_PROB_ENV_THR,  0.35));
        spFiberChannel.setValue(RogueFiberPrefs.getInt(  RogueFiberPrefs.KEY_FIBER_CHANNEL, -1));
        spMinVoxels.setValue(  RogueFiberPrefs.getInt(RogueFiberPrefs.KEY_MIN_VOXELS, 200));
        spMinZSpan.setValue(   RogueFiberPrefs.getInt(RogueFiberPrefs.KEY_MIN_Z_SPAN,  10));
        spMinEnvSupport.setValue( RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_MIN_ENV_SUPPORT,  0.95));
        spMinCoreSupport.setValue(RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_MIN_CORE_SUPPORT, 0.10));
        spNCoreMin.setValue(   RogueFiberPrefs.getInt(RogueFiberPrefs.KEY_N_CORE_MIN, 10));
        spMinMeanProb.setValue(   RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_MIN_MEAN_PROB,  0.50));
        spMinBoundary.setValue(   RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_MIN_BOUNDARY,   2.0));
        spMaxJunctions.setValue(RogueFiberPrefs.getInt(RogueFiberPrefs.KEY_MAX_JUNCTIONS, 1));
        spMinAniso.setValue(      RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_MIN_ANISO, 2.0));
        cbDisableAniso.setSelected(  RogueFiberPrefs.getBoolean(RogueFiberPrefs.KEY_DISABLE_ANISO, false));
        cbIncludeFlagged.setSelected(RogueFiberPrefs.getBoolean(RogueFiberPrefs.KEY_INCLUDE_FLAGGED, true));
        spMinPxPerSlice.setValue( RogueFiberPrefs.getInt(RogueFiberPrefs.KEY_MIN_PX_PER_SLICE, 5));
        spMaxCentroidJump.setValue(RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_MAX_CENTROID_JUMP, 0.0));
        spSplineDegree.setValue(  RogueFiberPrefs.getInt(RogueFiberPrefs.KEY_SPLINE_DEGREE, 3));
        spStraightness.setValue(    RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_STRAIGHTNESS_CUTOFF, 0.95));
        spOutlierSigma.setValue(    RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_OUTLIER_SIGMA, 3.0));
        cbWeightMode.setSelectedItem(RogueFiberPrefs.get(RogueFiberPrefs.KEY_WEIGHT_MODE, "length"));
        tfThresholds.setText(RogueFiberPrefs.get(RogueFiberPrefs.KEY_THRESHOLDS, "5,10,15,20"));
        spPrimaryThreshold.setValue(RogueFiberPrefs.getInt(RogueFiberPrefs.KEY_PRIMARY_THRESHOLD, 15));
        cbReferenceMode.setSelectedItem(RogueFiberPrefs.get(RogueFiberPrefs.KEY_REFERENCE_MODE, "known"));
        spKnownVrefZ.setValue(RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_KNOWN_VREF_Z, 1.0));
        spKnownVrefY.setValue(RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_KNOWN_VREF_Y, 0.0));
        spKnownVrefX.setValue(RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_KNOWN_VREF_X, 0.0));
        spAlgoDisagreeThr.setValue(RogueFiberPrefs.getDouble(RogueFiberPrefs.KEY_ALGO_DISAGREE_THR, 10.0));
        spHistBins.setValue(RogueFiberPrefs.getInt(RogueFiberPrefs.KEY_HIST_BINS, 60));
        spPlotDpi.setValue( RogueFiberPrefs.getInt(RogueFiberPrefs.KEY_PLOT_DPI,  250));
        cbOpenFolder.setSelected( RogueFiberPrefs.getBoolean(RogueFiberPrefs.KEY_OPEN_FOLDER,  true));
        cbLoadResults.setSelected(RogueFiberPrefs.getBoolean(RogueFiberPrefs.KEY_LOAD_RESULTS, true));
        cbShowLog.setSelected(    RogueFiberPrefs.getBoolean(RogueFiberPrefs.KEY_SHOW_LOG,     true));
        cbAdvancedMode.setSelected(RogueFiberPrefs.getBoolean(RogueFiberPrefs.KEY_ADVANCED_MODE, false));
        applyModeVisibility();
        updateRefPanelVisibility();
    }

    private void savePrefs() {
        RogueFiberPrefs.saveAll(
            tfPythonExe.getText().trim(),
            probMapPath, inputMapPath, envelopePath,
            coreMaskPath, markersPath, outputDir,
            (Double)  spVoxelX.getValue(),
            (Double)  spVoxelY.getValue(),
            (Double)  spVoxelZ.getValue(),
            (String)  cbAlgorithm.getSelectedItem(),
            (Double)  spProbCoreThr.getValue(),
            (Double)  spProbEnvThr.getValue(),
            ((Number) spFiberChannel.getValue()).intValue(),
            (Integer) spMinVoxels.getValue(),
            (Integer) spMinZSpan.getValue(),
            (Double)  spMinEnvSupport.getValue(),
            (Double)  spMinCoreSupport.getValue(),
            (Integer) spNCoreMin.getValue(),
            (Double)  spMinMeanProb.getValue(),
            (Double)  spMinBoundary.getValue(),
            (Integer) spMaxJunctions.getValue(),
            (Double)  spMinAniso.getValue(),
            cbDisableAniso.isSelected(),
            cbIncludeFlagged.isSelected(),
            (Integer) spMinPxPerSlice.getValue(),
            (Double)  spMaxCentroidJump.getValue(),
            (Integer) spSplineDegree.getValue(),
            (Double)  spStraightness.getValue(),
            (Double)  spOutlierSigma.getValue(),
            (String)  cbWeightMode.getSelectedItem(),
            tfThresholds.getText(),
            (Integer) spPrimaryThreshold.getValue(),
            (String)  cbReferenceMode.getSelectedItem(),
            (Double)  spKnownVrefZ.getValue(),
            (Double)  spKnownVrefY.getValue(),
            (Double)  spKnownVrefX.getValue(),
            (Double)  spAlgoDisagreeThr.getValue(),
            (Integer) spHistBins.getValue(),
            (Integer) spPlotDpi.getValue(),
            cbOpenFolder.isSelected(),
            cbLoadResults.isSelected(),
            cbShowLog.isSelected(),
            cbAdvancedMode.isSelected()
        );
    }

    // ── Easy / Advanced visibility ────────────────────────────

    private void applyModeVisibility() {
        boolean adv = cbAdvancedMode.isSelected();
        for (JComponent c : advancedWidgets)
            setDeepVisible(c, adv);
        revalidate(); repaint();
    }

    private void setDeepVisible(Component c, boolean vis) {
        c.setVisible(vis);
        if (c instanceof Container)
            for (Component ch : ((Container) c).getComponents())
                setDeepVisible(ch, vis);
    }

    private void updateRefPanelVisibility() {
        String mode = (String) cbReferenceMode.getSelectedItem();
        boolean showKnown = "known".equals(mode) || "both".equals(mode);
        pnlKnownRef.setVisible(showKnown);
    }

    // ── Result loading ────────────────────────────────────────

    private void loadResultsIntoTable() {
        tableModel.setRowCount(0);
        // Try PCA CSV first, then Centerline
        File[] candidates = {
            new File(outputDir, "orientation/pca_orientation_metrics.csv"),
            new File(outputDir, "orientation/centerline_orientation_metrics.csv"),
        };
        for (File csv : candidates) {
            if (!csv.exists()) continue;
            try (BufferedReader br = new BufferedReader(new FileReader(csv))) {
                String header = br.readLine();
                if (header == null) continue;
                String[] cols = header.split(",");
                String algo = csv.getName().contains("pca") ? "PCA" : "Centerline";
                String line;
                while ((line = br.readLine()) != null) {
                    String[] vals = line.split(",", -1);
                    String label    = safeGet(vals, 0, cols, "label");
                    String theta    = safeGetByName(vals, cols, "misalignment_deg");
                    String rogue    = safeGetByName(vals, cols, "rogue_flag_15deg");
                    String status   = rogue.equals("1") ? "ROGUE" : "aligned";
                    tableModel.addRow(new Object[]{label, theta, algo, status, ""});
                }
            } catch (IOException e) {
                appendLog("[RFC] Could not load " + csv.getName() + ": " + e.getMessage());
            }
        }
        appendLog("[RFC] Loaded " + tableModel.getRowCount() + " fibers into Data Table.");
    }

    private void saveResultsCsv() {
        if (tableModel.getRowCount() == 0) {
            JOptionPane.showMessageDialog(this, "No results to save.", "Empty",
                JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        JFileChooser fc = new JFileChooser(outputDir.isEmpty() ? null : new File(outputDir));
        fc.setSelectedFile(new File("rogue_fiber_results.csv"));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        try (PrintWriter pw = new PrintWriter(fc.getSelectedFile())) {
            pw.println("Label,Misalignment_deg,Algorithm,Rogue,Status");
            for (int r = 0; r < tableModel.getRowCount(); r++) {
                StringBuilder sb = new StringBuilder();
                for (int c = 0; c < tableModel.getColumnCount(); c++) {
                    if (c > 0) sb.append(",");
                    sb.append(tableModel.getValueAt(r, c));
                }
                pw.println(sb);
            }
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, "Save failed: " + e.getMessage(),
                "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    // ── Utility helpers ───────────────────────────────────────

    private JSpinner dblSpinner(double val, double min, double max, double step) {
        JSpinner sp = new JSpinner(new SpinnerNumberModel(val, min, max, step));
        JSpinner.NumberEditor ed = new JSpinner.NumberEditor(sp, "0.####");
        sp.setEditor(ed);
        sp.setPreferredSize(new Dimension(90, 24));
        return sp;
    }

    private JSpinner intSpinner(int val, int min, int max, int step) {
        JSpinner sp = new JSpinner(new SpinnerNumberModel(val, min, max, step));
        sp.setPreferredSize(new Dimension(80, 24));
        return sp;
    }

    /**
     * Add a labelled row to a GridBagLayout panel.
     * Returns the row panel so it can be added to advancedWidgets.
     */
    private JPanel addRow(JPanel p, GridBagConstraints gc,
                          int row, String labelText,
                          JComponent widget, String tooltip) {
        gc.gridy = row;
        JLabel lbl = new JLabel(labelText);
        if (!tooltip.isEmpty()) lbl.setToolTipText(tooltip);
        gc.gridx = 0; gc.weightx = 0; gc.fill = GridBagConstraints.NONE;
        p.add(lbl, gc);
        gc.gridx = 1; gc.weightx = 1; gc.fill = GridBagConstraints.HORIZONTAL;
        p.add(widget, gc);
        gc.gridx = 2; gc.weightx = 0; gc.fill = GridBagConstraints.NONE;
        // Return a panel containing both so we can hide both together
        JPanel pair = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        pair.setBackground(LIGHT_BG);
        pair.add(lbl);
        pair.add(widget);
        return pair;  // Not added to p directly; p already has them via GBC
    }

    private JLabel boldLabel(String text) {
        JLabel l = new JLabel(text);
        l.setFont(l.getFont().deriveFont(Font.BOLD));
        return l;
    }

    private JLabel pathLabel(String text) {
        JLabel l = new JLabel(text);
        l.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        l.setForeground(new Color(0x22, 0x22, 0x66));
        return l;
    }

    private String shorten(String path) {
        if (path.length() <= 60) return path;
        return "..." + path.substring(path.length() - 57);
    }

    private void openFolder(String dir) {
        try {
            Desktop.getDesktop().open(new File(dir));
        } catch (Exception ignored) {}
    }

    private List<Double> parseThresholds(String txt) {
        List<Double> list = new ArrayList<>();
        for (String s : txt.split("[,;\\s]+")) {
            try { list.add(Double.parseDouble(s.trim())); }
            catch (NumberFormatException ignored) {}
        }
        if (list.isEmpty()) list.add(15.0);
        return list;
    }

    private void setVref(double z, double y, double x) {
        spKnownVrefZ.setValue(z);
        spKnownVrefY.setValue(y);
        spKnownVrefX.setValue(x);
    }

    private double dbl(Properties p, String key, double def) {
        try { return Double.parseDouble(p.getProperty(key, "" + def)); }
        catch (NumberFormatException e) { return def; }
    }

    private int intProp(Properties p, String key, int def) {
        try { return Integer.parseInt(p.getProperty(key, "" + def)); }
        catch (NumberFormatException e) { return def; }
    }

    private String safeGet(String[] vals, int idx, String[] cols, String name) {
        if (idx < vals.length) return vals[idx].trim();
        return safeGetByName(vals, cols, name);
    }

    private String safeGetByName(String[] vals, String[] cols, String name) {
        for (int i = 0; i < cols.length; i++)
            if (cols[i].trim().equalsIgnoreCase(name) && i < vals.length)
                return vals[i].trim();
        return "";
    }

    // ── Entry point ───────────────────────────────────────────

    public static void launch() {
        SwingUtilities.invokeLater(() -> new RogueFiberDialog().setVisible(true));
    }
}
