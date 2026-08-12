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
import javax.swing.border.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.*;
import java.io.InputStream;
import java.nio.file.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.function.Consumer;

/**
 * Dialog for the Centerline Comparator tool, integrated into the
 * CAPE-RFQ: Fiber Architecture Quantification plugin.  Accepts a high-envelope binary mask
 * (Input 1) and an instance label map (Input 2), then drives the
 * fiber_centerline_pipeline.py backend.
 */
public class CenterlineDialog extends JFrame {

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
                            pal[i] = ((b[i] & 0xFF) << 16)
                                    | ((b[256 + i] & 0xFF) << 8)
                                    | (b[512 + i] & 0xFF);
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

    // ── Colour palette  —  Black & White ─────────────────────────────────────
    private static final Color C_HDR_BG  = new Color(0x1A1A1A);  // near-black header
    private static final Color C_HDR_FG  = Color.WHITE;
    private static final Color C_HDR_SUB = new Color(0xCCCCCC);  // light-grey subtitle
    private static final Color C_NAV_BG  = new Color(0x2D2D2D);  // dark-grey nav buttons
    private static final Color C_NAV_HOV = new Color(0x484848);  // medium-grey hover
    private static final Color C_SIDE_BG = new Color(0x1A1A1A);  // near-black sidebar
    private static final Color C_PREV_BG = new Color(0x0D0D0D);  // near-black preview
    private static final Color C_PROG_BG = new Color(0x222222);  // dark-grey progress strip
    private static final Color C_LOG_BG  = new Color(0x0D0D0D);  // near-black log bg
    private static final Color C_LOG_FG  = new Color(0xE0E0E0);  // light-grey log text
    private static final Color C_SEC_BOR = new Color(0x888888);  // mid-grey border
    private static final Color C_LBL     = new Color(0x222222);  // near-black labels
    private static final Color C_ACCENT  = new Color(0x444444);  // medium-grey active-tab

    // ── Settings fields ───────────────────────────────────────────────────────
    private JComboBox<String> cbOpenImagesRaw;
    private JComboBox<String> cbOpenImagesInst;
    private JTextArea         taRawInfo;
    private JTextArea         taInstInfo;
    private JTextField        tfPythonExe;
    private String            rawMaskPath     = "";
    private String            instanceMapPath = "";

    private JSpinner  spVoxelX, spVoxelY, spVoxelZ;
    private JSpinner  spToleranceUm;
    private JCheckBox cbTolInVoxels;
    private JSpinner  spMinBranch;
    private JCheckBox cbDoOverlays, cbDoTables, cbDoCompMaps, cbDoCsv;

    // ── Analysis tab ──────────────────────────────────────────────────────────
    private JLabel    imgPreviewRaw;
    private JLabel    imgPreviewInst;
    private JSlider   sliceSliderRaw;
    private JSlider   sliceSliderInst;
    private JLabel    sliceLabelRaw;
    private JLabel    sliceLabelInst;
    private JLabel    progressLabel;
    private ImagePlus currentRawImp;
    private ImagePlus currentInstImp;

    // ── Run controls ──────────────────────────────────────────────────────────
    private JButton     btnRun, btnStop, btnSave;
    private JLabel      statusBar;
    private JTabbedPane topTabs;
    private JTextArea   runningLog;

    // ── Results tab ───────────────────────────────────────────────────────────
    private JTabbedPane resultTabs;
    private final Map<String, JLabel>        imgLabels = new LinkedHashMap<>();
    private final Map<String, BufferedImage> rawImages = new LinkedHashMap<>();
    private JTable  tableSummary, tableRawBranch, tableInstBranch, tableNode;
    private JTextArea statsArea;

    private String         currentOutputDir = "";
    private CenterlineRunner activeRunner;

    // ─────────────────────────────────────────────────────────────────────────

    public CenterlineDialog() {
        super("Fiber Centerline Comparator — Rogue Fiber Plugin");
        buildUI();
        loadPrefs();
        refreshDropdowns();
        setMinimumSize(new Dimension(800, 560));
        setLocationRelativeTo(null);
    }

    // ── Top-level layout ──────────────────────────────────────────────────────

    private void buildUI() {
        setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        setLayout(new BorderLayout());
        add(buildHeader(),    BorderLayout.NORTH);
        add(buildMainTabs(),  BorderLayout.CENTER);
        add(buildBottomBar(), BorderLayout.SOUTH);
    }

    private JPanel buildHeader() {
        JPanel hdr = new JPanel(new GridLayout(2, 1, 0, 2));
        hdr.setBackground(C_HDR_BG);
        hdr.setBorder(BorderFactory.createEmptyBorder(10, 20, 10, 20));

        JLabel title = new JLabel("Fiber Centerline Comparator", SwingConstants.CENTER);
        title.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 20));
        title.setForeground(C_HDR_FG);

        JLabel sub = new JLabel(
                "Pre / Post-Cleaning Skeleton Architecture Analysis  •  Clemson University  •  v1.0",
                SwingConstants.CENTER);
        sub.setFont(new Font(Font.SANS_SERIF, Font.ITALIC, 12));
        sub.setForeground(C_HDR_SUB);

        hdr.add(title); hdr.add(sub);
        return hdr;
    }

    private JTabbedPane buildMainTabs() {
        topTabs = new JTabbedPane(JTabbedPane.TOP);
        topTabs.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 14));
        topTabs.setBackground(C_HDR_BG);
        topTabs.setForeground(Color.WHITE);
        topTabs.addTab("  Analysis  ", buildAnalysisTab());
        topTabs.addTab("  Results   ", buildResultsTab());
        applyTopTabColors(topTabs);
        topTabs.addChangeListener(e -> applyTopTabColors(topTabs));
        return topTabs;
    }

    private void applyTopTabColors(JTabbedPane tabs) {
        for (int i = 0; i < tabs.getTabCount(); i++) {
            boolean sel = (tabs.getSelectedIndex() == i);
            tabs.setBackgroundAt(i, sel ? C_ACCENT : new Color(0x111111));
            tabs.setForegroundAt(i, Color.WHITE);
        }
    }

    private void applySubTabColors(JTabbedPane tabs) {
        for (int i = 0; i < tabs.getTabCount(); i++) {
            boolean sel = (tabs.getSelectedIndex() == i);
            tabs.setBackgroundAt(i, sel ? C_HDR_BG : C_NAV_BG);
            tabs.setForegroundAt(i, Color.WHITE);
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    //  ANALYSIS TAB
    // ════════════════════════════════════════════════════════════════════════

    private JPanel buildAnalysisTab() {
        JPanel root = new JPanel(new BorderLayout());
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,
                buildSidebar(), buildDualPreviewPanel());
        split.setDividerLocation(170);
        split.setDividerSize(4);
        split.setResizeWeight(0.0);
        root.add(split,              BorderLayout.CENTER);
        root.add(buildRunLogPanel(), BorderLayout.SOUTH);
        return root;
    }

    private JPanel buildRunLogPanel() {
        runningLog = new JTextArea();
        runningLog.setEditable(false);
        runningLog.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        runningLog.setBackground(C_LOG_BG);
        runningLog.setForeground(C_LOG_FG);
        runningLog.setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 10));
        runningLog.setText("Pipeline output will appear here when running...\n");

        JScrollPane logSc = new JScrollPane(runningLog);
        logSc.setBorder(null);
        logSc.setPreferredSize(new Dimension(0, 120));

        JLabel hdr = new JLabel("  Pipeline Log", SwingConstants.LEFT);
        hdr.setBackground(C_NAV_BG); hdr.setForeground(Color.WHITE); hdr.setOpaque(true);
        hdr.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
        hdr.setBorder(BorderFactory.createEmptyBorder(3, 10, 3, 10));

        JButton clear = new JButton("Clear");
        clear.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 10));
        clear.setMargin(new Insets(1, 6, 1, 6));
        clear.setFocusPainted(false);
        clear.addActionListener(e -> runningLog.setText(""));

        JPanel hdrRow = new JPanel(new BorderLayout());
        hdrRow.setBackground(C_NAV_BG);
        hdrRow.add(hdr, BorderLayout.WEST); hdrRow.add(clear, BorderLayout.EAST);

        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createMatteBorder(2, 0, 0, 0, C_ACCENT));
        panel.add(hdrRow, BorderLayout.NORTH);
        panel.add(logSc,  BorderLayout.CENTER);
        return panel;
    }

    // ── Sidebar ───────────────────────────────────────────────────────────────

    private JPanel buildSidebar() {
        JPanel p = new JPanel(new BorderLayout());
        p.setBackground(C_SIDE_BG);
        p.setPreferredSize(new Dimension(170, 0));

        JPanel nav = new JPanel();
        nav.setLayout(new BoxLayout(nav, BoxLayout.Y_AXIS));
        nav.setBackground(C_SIDE_BG);
        nav.setBorder(BorderFactory.createEmptyBorder(10, 8, 8, 8));

        nav.add(navBtn("Input Files",          () -> showInputDialog()));
        nav.add(Box.createVerticalStrut(8));
        nav.add(navBtn("Voxel\nCalibration",   () -> showCalibrationDialog()));
        nav.add(Box.createVerticalStrut(8));
        nav.add(navBtn("Comparison\nSettings", () -> showComparisonDialog()));
        nav.add(Box.createVerticalStrut(8));
        nav.add(navBtn("Output\nOptions",      () -> showOutputDialog()));

        p.add(nav, BorderLayout.CENTER);
        return p;
    }

    private JButton navBtn(String text, Runnable action) {
        JButton b = new JButton("<html><center>"
                + text.replace("\n", "<br>") + "</center></html>");
        b.setBackground(C_NAV_BG); b.setForeground(Color.WHITE);
        b.setOpaque(true); b.setBorderPainted(false); b.setFocusPainted(false);
        b.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
        b.setAlignmentX(Component.CENTER_ALIGNMENT);
        b.setMaximumSize(new Dimension(Integer.MAX_VALUE, 52));
        b.setPreferredSize(new Dimension(154, 52));
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseEntered(java.awt.event.MouseEvent e) { b.setBackground(C_NAV_HOV); }
            public void mouseExited(java.awt.event.MouseEvent e)  { b.setBackground(C_NAV_BG);  }
        });
        b.addActionListener(e -> action.run());
        return b;
    }

    // ── Dual preview panels ───────────────────────────────────────────────────

    private JPanel buildDualPreviewPanel() {
        JPanel root = new JPanel(new GridLayout(1, 2, 4, 0));
        root.setBackground(C_PREV_BG);
        root.add(buildSinglePreview(true));
        root.add(buildSinglePreview(false));
        return root;
    }

    private JPanel buildSinglePreview(boolean isRaw) {
        JLabel lbl = new JLabel(
                "<html><center><b>" + (isRaw ? "Input 1: High-Envelope Binary Mask"
                        : "Input 2: Instance Label Map")
                + "</b><br><br>Select via Input Files</center></html>",
                SwingConstants.CENTER);
        lbl.setForeground(Color.WHITE);
        lbl.setBackground(C_PREV_BG);
        lbl.setOpaque(true);
        lbl.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));

        JSlider slider  = new JSlider(1, 1, 1);
        JLabel  sliceLbl = new JLabel("  Slice: 1 / 1  ");
        slider.setBackground(C_PROG_BG);
        slider.setPaintTicks(false); slider.setPaintLabels(false); slider.setSnapToTicks(true);
        sliceLbl.setForeground(C_HDR_SUB);
        sliceLbl.setFont(new Font(Font.MONOSPACED, Font.BOLD, 11));

        if (isRaw) {
            imgPreviewRaw  = lbl; sliceSliderRaw = slider; sliceLabelRaw  = sliceLbl;
            slider.addChangeListener(e -> updatePreview(true));
        } else {
            imgPreviewInst  = lbl; sliceSliderInst = slider; sliceLabelInst  = sliceLbl;
            slider.addChangeListener(e -> updatePreview(false));
        }

        JPanel sliderRow = new JPanel(new BorderLayout(4, 0));
        sliderRow.setBackground(C_PROG_BG);
        sliderRow.setBorder(BorderFactory.createEmptyBorder(2, 6, 4, 6));
        sliderRow.add(sliceLbl, BorderLayout.WEST);
        sliderRow.add(slider,   BorderLayout.CENTER);

        JScrollPane scroll = new JScrollPane(lbl,
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(null);
        scroll.getViewport().setBackground(C_PREV_BG);
        scroll.getViewport().addComponentListener(new java.awt.event.ComponentAdapter() {
            public void componentResized(java.awt.event.ComponentEvent e) { updatePreview(isRaw); }
        });

        JPanel header = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 3));
        header.setBackground(new Color(0x111111));
        JLabel hdrLbl = new JLabel(isRaw ? "Raw Binary Mask" : "Instance Label Map");
        hdrLbl.setForeground(C_HDR_SUB);
        hdrLbl.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 10));
        header.add(hdrLbl);

        JPanel panel = new JPanel(new BorderLayout());
        panel.setBackground(C_PREV_BG);
        panel.add(header,    BorderLayout.NORTH);
        panel.add(scroll,    BorderLayout.CENTER);
        panel.add(sliderRow, BorderLayout.SOUTH);
        return panel;
    }

    // ── Settings dialogs ──────────────────────────────────────────────────────

    private void showInputDialog() {
        JDialog d = popupDialog("Input Files");
        JPanel p  = formPanel();

        // Input 1 — binary mask
        p.add(sectionLabel("Input 1 — High-Envelope Binary Mask"));
        p.add(Box.createVerticalStrut(4));
        JLabel rawPathDisp = pathLabel(rawMaskPath);
        JButton btnBrowseRaw = tealBtn("Browse Binary Mask (.tif)...");
        btnBrowseRaw.addActionListener(e -> {
            JFileChooser fc = browseFC(rawMaskPath, "Select High-Envelope Binary Mask", d);
            if (fc != null) {
                rawMaskPath = fc.getSelectedFile().getAbsolutePath();
                rawPathDisp.setText(new File(rawMaskPath).getName());
                loadImageFromFile(rawMaskPath, true);
            }
        });
        JPanel rawBrowseRow = hrow();
        rawBrowseRow.add(btnBrowseRaw); rawBrowseRow.add(Box.createHorizontalStrut(8));
        rawBrowseRow.add(rawPathDisp);
        p.add(rawBrowseRow);
        p.add(Box.createVerticalStrut(4));
        JPanel rawFijiRow = hrow();
        cbOpenImagesRaw.setMaximumSize(new Dimension(240, 26));
        JButton btnUseRaw = tealBtn("Use selected");
        btnUseRaw.addActionListener(e -> {
            String t = (String) cbOpenImagesRaw.getSelectedItem();
            if (t != null && !t.startsWith("--")) {
                ImagePlus imp = WindowManager.getImage(t);
                if (imp != null) populateFrom(imp, true);
            }
        });
        rawFijiRow.add(new JLabel("Open image: ")); rawFijiRow.add(cbOpenImagesRaw);
        rawFijiRow.add(Box.createHorizontalStrut(4)); rawFijiRow.add(btnUseRaw);
        p.add(rawFijiRow);
        p.add(Box.createVerticalStrut(4));
        JScrollPane rawInfo = new JScrollPane(taRawInfo);
        rawInfo.setPreferredSize(new Dimension(500, 55));
        rawInfo.setBorder(BorderFactory.createLineBorder(C_SEC_BOR));
        p.add(rawInfo);

        p.add(Box.createVerticalStrut(10));
        sep(p);
        p.add(Box.createVerticalStrut(10));

        // Input 2 — instance label map
        p.add(sectionLabel("Input 2 — Instance Label Map"));
        p.add(Box.createVerticalStrut(4));
        JLabel instPathDisp = pathLabel(instanceMapPath);
        JButton btnBrowseInst = tealBtn("Browse Instance Map (.tif)...");
        btnBrowseInst.addActionListener(e -> {
            JFileChooser fc = browseFC(instanceMapPath, "Select Instance Label Map", d);
            if (fc != null) {
                instanceMapPath = fc.getSelectedFile().getAbsolutePath();
                instPathDisp.setText(new File(instanceMapPath).getName());
                loadImageFromFile(instanceMapPath, false);
            }
        });
        JPanel instBrowseRow = hrow();
        instBrowseRow.add(btnBrowseInst); instBrowseRow.add(Box.createHorizontalStrut(8));
        instBrowseRow.add(instPathDisp);
        p.add(instBrowseRow);
        p.add(Box.createVerticalStrut(4));
        JPanel instFijiRow = hrow();
        cbOpenImagesInst.setMaximumSize(new Dimension(240, 26));
        JButton btnUseInst = tealBtn("Use selected");
        btnUseInst.addActionListener(e -> {
            String t = (String) cbOpenImagesInst.getSelectedItem();
            if (t != null && !t.startsWith("--")) {
                ImagePlus imp = WindowManager.getImage(t);
                if (imp != null) populateFrom(imp, false);
            }
        });
        instFijiRow.add(new JLabel("Open image: ")); instFijiRow.add(cbOpenImagesInst);
        instFijiRow.add(Box.createHorizontalStrut(4)); instFijiRow.add(btnUseInst);
        p.add(instFijiRow);
        p.add(Box.createVerticalStrut(4));
        JScrollPane instInfo = new JScrollPane(taInstInfo);
        instInfo.setPreferredSize(new Dimension(500, 55));
        instInfo.setBorder(BorderFactory.createLineBorder(C_SEC_BOR));
        p.add(instInfo);

        p.add(Box.createVerticalStrut(10));
        sep(p);
        p.add(Box.createVerticalStrut(8));

        // Python executable
        p.add(sectionLabel("Python Executable"));
        p.add(Box.createVerticalStrut(4));
        JPanel pyRow = new JPanel(new BorderLayout(6, 0));
        pyRow.setOpaque(false);
        JButton pyBrowse = smallBtn("Browse...");
        pyBrowse.addActionListener(e -> {
            JFileChooser fc = new JFileChooser();
            if (fc.showOpenDialog(d) == JFileChooser.APPROVE_OPTION)
                tfPythonExe.setText(fc.getSelectedFile().getAbsolutePath());
        });
        pyRow.add(new JLabel("Path: "), BorderLayout.WEST);
        pyRow.add(tfPythonExe,          BorderLayout.CENTER);
        pyRow.add(pyBrowse,             BorderLayout.EAST);
        p.add(pyRow);
        p.add(Box.createVerticalStrut(14));

        JButton refresh = tealBtn("Refresh image list");
        refresh.addActionListener(e -> refreshDropdowns());
        JButton ok = tealBtn("OK");
        ok.addActionListener(e -> d.dispose());
        JPanel btns = hrow(); btns.add(refresh); btns.add(Box.createHorizontalStrut(8)); btns.add(ok);
        p.add(btns);

        d.add(new JScrollPane(p));
        d.pack();
        d.setSize(Math.max(d.getWidth(), 560), d.getHeight());
        d.setLocationRelativeTo(this);
        d.setVisible(true);
    }

    private void showCalibrationDialog() {
        JDialog d = popupDialog("Voxel Calibration");
        JPanel p  = formPanel();

        ImagePlus ref = currentRawImp != null ? currentRawImp : currentInstImp;
        if (ref != null) {
            Calibration cal = ref.getCalibration();
            String info = ref.getTitle() + "  |  " +
                    (cal != null ? String.format("%.4f × %.4f × %.4f %s",
                            cal.pixelWidth, cal.pixelHeight, cal.pixelDepth, cal.getUnit())
                            : "no calibration");
            p.add(infoBanner("Detected from: " + info));
            p.add(Box.createVerticalStrut(6));
            JButton re = tealBtn("↺  Re-import from image");
            re.addActionListener(e -> importCalibration(ref));
            JPanel rr = hrow(); rr.add(re); p.add(rr);
            p.add(Box.createVerticalStrut(8));
        }

        p.add(sectionLabel("Voxel Spacing  (µm / pixel)"));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Voxel X (µm/px):", spVoxelX));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Voxel Y (µm/px):", spVoxelY));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Voxel Z (µm/px):", spVoxelZ));
        p.add(Box.createVerticalStrut(14));

        JButton ok = tealBtn("OK"); ok.addActionListener(e -> d.dispose());
        JPanel br = hrow(); br.add(ok); p.add(br);

        d.add(new JScrollPane(p)); d.pack();
        d.setSize(Math.max(d.getWidth(), 400), d.getHeight());
        d.setLocationRelativeTo(this); d.setVisible(true);
    }

    private void showComparisonDialog() {
        JDialog d = popupDialog("Comparison Settings");
        JPanel p  = formPanel();

        p.add(sectionLabel("Distance-Tolerant Matching"));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Tolerance (µm):", spToleranceUm));
        p.add(Box.createVerticalStrut(4));
        JPanel tv = hrow(); tv.add(cbTolInVoxels); p.add(tv);
        p.add(Box.createVerticalStrut(12));
        sep(p);
        p.add(Box.createVerticalStrut(8));
        p.add(sectionLabel("Graph Reporting Filter  (tables only — no effect on saved skeletons)"));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Min branch length (µm):", spMinBranch));
        p.add(Box.createVerticalStrut(14));

        JButton ok = tealBtn("OK"); ok.addActionListener(e -> d.dispose());
        JPanel br = hrow(); br.add(ok); p.add(br);

        d.add(new JScrollPane(p)); d.pack();
        d.setSize(Math.max(d.getWidth(), 420), d.getHeight());
        d.setLocationRelativeTo(this); d.setVisible(true);
    }

    private void showOutputDialog() {
        JDialog d = popupDialog("Output Options");
        JPanel p  = formPanel();

        p.add(sectionLabel("Select outputs to generate"));
        p.add(Box.createVerticalStrut(8));
        for (JCheckBox cb : new JCheckBox[]{cbDoOverlays, cbDoTables, cbDoCompMaps, cbDoCsv}) {
            JPanel r = hrow(); r.add(cb); p.add(r);
            p.add(Box.createVerticalStrut(4));
        }
        p.add(Box.createVerticalStrut(10));

        JButton ok = tealBtn("OK"); ok.addActionListener(e -> d.dispose());
        JPanel br = hrow(); br.add(ok); p.add(br);

        d.add(p); d.pack(); d.setLocationRelativeTo(this); d.setVisible(true);
    }

    // ════════════════════════════════════════════════════════════════════════
    //  RESULTS TAB
    // ════════════════════════════════════════════════════════════════════════

    private JPanel buildResultsTab() {
        JPanel root = new JPanel(new BorderLayout());

        resultTabs = new JTabbedPane(JTabbedPane.TOP);
        resultTabs.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
        resultTabs.setBackground(C_HDR_BG);
        resultTabs.setForeground(Color.WHITE);

        resultTabs.addTab("Skel Raw",        buildImgPanel("skel_raw_overlay"));
        resultTabs.addTab("Skel Instance",   buildImgPanel("skel_inst_overlay"));
        resultTabs.addTab("Comparison",      buildImgPanel("skel_comparison"));
        resultTabs.addTab("Lost CL",         buildImgPanel("lost_centerline"));
        resultTabs.addTab("New CL",          buildImgPanel("new_centerline"));
        resultTabs.addTab("Label Colors",    buildImgPanel("raw_skel_by_label"));
        resultTabs.addTab("Consistency",     buildImgPanel("raw_skel_consistency"));
        resultTabs.addTab("Summary",         buildSummaryTablePanel());
        resultTabs.addTab("Raw Branches",    buildRawBranchTablePanel());
        resultTabs.addTab("Inst Branches",   buildInstBranchTablePanel());
        resultTabs.addTab("Nodes",           buildNodeTablePanel());
        resultTabs.addTab("Statistics",      buildStatsPanel());

        applySubTabColors(resultTabs);
        resultTabs.addChangeListener(e -> applySubTabColors(resultTabs));

        root.add(resultTabs, BorderLayout.CENTER);
        return root;
    }

    private JPanel buildImgPanel(String key) {
        JLabel lbl = new JLabel("Run the pipeline to see this output.", SwingConstants.CENTER);
        lbl.setFont(new Font(Font.SANS_SERIF, Font.ITALIC, 13));
        lbl.setForeground(Color.GRAY);
        lbl.setVerticalAlignment(SwingConstants.CENTER);
        imgLabels.put(key, lbl);

        JScrollPane sc = new JScrollPane(lbl);
        sc.setBorder(null);
        sc.getViewport().setBackground(Color.WHITE);
        sc.getViewport().addComponentListener(new java.awt.event.ComponentAdapter() {
            public void componentResized(java.awt.event.ComponentEvent e) { rescalePlot(key); }
        });
        JPanel root = new JPanel(new BorderLayout());
        root.add(sc, BorderLayout.CENTER);
        return root;
    }

    private void rescalePlot(String key) {
        BufferedImage raw = rawImages.get(key);
        JLabel lbl = imgLabels.get(key);
        if (raw == null || lbl == null) return;
        int pw = lbl.getParent() != null ? lbl.getParent().getWidth() : 0;
        if (pw <= 0) pw = resultTabs.getWidth() - 20;
        if (pw <= 0) return;
        int w = pw, h = (int) ((double) raw.getHeight() / raw.getWidth() * w);
        new SwingWorker<ImageIcon, Void>() {
            protected ImageIcon doInBackground() {
                return new ImageIcon(raw.getScaledInstance(w, h, Image.SCALE_SMOOTH));
            }
            protected void done() {
                try { lbl.setIcon(get()); lbl.setText(null); } catch (Exception ignored) {}
            }
        }.execute();
    }

    private JPanel buildSummaryTablePanel() {
        tableSummary = makeTable(
                "raw_skel_len_um","inst_skel_len_um","length_change_pct",
                "centerline_retention","lost_cl_fraction","new_cl_fraction",
                "raw_endpoint_count","inst_endpoint_count","raw_junction_count",
                "inst_junction_count","raw_branch_count","inst_branch_count",
                "raw_component_count","inst_component_count","architecture_preservation_score");
        return wrapTable(tableSummary, "One row per analyzed image/stack — click headers to sort.");
    }

    private JPanel buildRawBranchTablePanel() {
        tableRawBranch = makeTable(
                "branch_id","start_node_id","end_node_id",
                "branch_length_um","chord_length_um","tortuosity",
                "start_type","end_type",
                "matched_fraction","dominant_label","label_consistency");
        return wrapTable(tableRawBranch, "One row per raw skeleton branch.");
    }

    private JPanel buildInstBranchTablePanel() {
        tableInstBranch = makeTable(
                "instance_id","branch_id","start_node_id","end_node_id",
                "branch_length_um","chord_length_um","tortuosity",
                "start_type","end_type","matched_fraction_to_raw");
        return wrapTable(tableInstBranch, "One row per instance skeleton branch.");
    }

    private JPanel buildNodeTablePanel() {
        tableNode = makeTable(
                "node_id","graph_type","instance_id",
                "node_type","z_vox","y_vox","x_vox","degree","matched");
        return wrapTable(tableNode, "One row per skeleton node.");
    }

    private JTable makeTable(String... cols) {
        JTable t = new JTable(new DefaultTableModel(cols, 0));
        t.setAutoCreateRowSorter(true);
        t.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        t.getTableHeader().setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
        t.setFillsViewportHeight(true);
        return t;
    }

    private JPanel wrapTable(JTable t, String hint) {
        JPanel root = new JPanel(new BorderLayout());
        root.add(new JScrollPane(t), BorderLayout.CENTER);
        JLabel h = new JLabel("   " + hint);
        h.setFont(new Font(Font.SANS_SERIF, Font.ITALIC, 11));
        h.setForeground(Color.GRAY);
        root.add(h, BorderLayout.SOUTH);
        return root;
    }

    private JScrollPane buildStatsPanel() {
        statsArea = new JTextArea();
        statsArea.setEditable(false);
        statsArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        statsArea.setBackground(new Color(0xF5F5F5));
        statsArea.setForeground(C_LBL);
        statsArea.setBorder(BorderFactory.createEmptyBorder(12, 16, 12, 16));
        statsArea.setText("Architecture preservation summary will appear here after the pipeline runs.");
        return new JScrollPane(statsArea);
    }

    // ── Bottom bar ────────────────────────────────────────────────────────────

    private JPanel buildBottomBar() {
        JPanel bar = new JPanel(new BorderLayout(8, 0)) {
            public Dimension getMinimumSize()   { return new Dimension(0, 56); }
            public Dimension getPreferredSize() {
                Dimension d = super.getPreferredSize();
                d.height = Math.max(d.height, 56); return d;
            }
        };
        bar.setBackground(Color.WHITE);
        bar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(3, 0, 0, 0, C_HDR_BG),
                BorderFactory.createEmptyBorder(5, 10, 5, 10)));

        statusBar = new JLabel("Ready — configure inputs, then click Run Pipeline.");
        statusBar.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        statusBar.setForeground(C_NAV_BG);
        JPanel centerWrap = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 0));
        centerWrap.setOpaque(false);
        centerWrap.add(statusBar);

        btnRun  = new JButton("  Run Pipeline  ");
        btnStop = new JButton("Stop");
        btnSave = new JButton("Save Results...");

        styleRunBtn(btnRun);
        btnStop.setEnabled(false);
        btnSave.setEnabled(false);

        btnRun.addActionListener(e  -> onRun());
        btnStop.addActionListener(e -> onStop());
        btnSave.addActionListener(e -> onSave());

        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        btns.setOpaque(false);
        btns.add(btnRun); btns.add(btnStop); btns.add(btnSave);

        bar.add(buildClemsonLogo(), BorderLayout.WEST);
        bar.add(centerWrap,         BorderLayout.CENTER);
        bar.add(btns,               BorderLayout.EAST);

        progressLabel = new JLabel("  Ready.", SwingConstants.LEFT);
        progressLabel.setForeground(new Color(0xCCCCCC));
        progressLabel.setBackground(C_PROG_BG);
        progressLabel.setOpaque(true);
        progressLabel.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        progressLabel.setBorder(BorderFactory.createEmptyBorder(2, 8, 2, 8));

        JPanel outer = new JPanel(new BorderLayout());
        outer.setBackground(Color.WHITE);
        outer.add(bar,           BorderLayout.CENTER);
        outer.add(progressLabel, BorderLayout.SOUTH);
        return outer;
    }

    private JPanel buildClemsonLogo() {
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setBackground(Color.WHITE);
        p.setBorder(BorderFactory.createEmptyBorder(3, 0, 3, 16));

        try (InputStream is = CenterlineDialog.class
                .getResourceAsStream("ClemsonUniversityPaw_CMYK__Orange-Purple.jpg")) {
            if (is != null) {
                BufferedImage img = ImageIO.read(is);
                if (img != null) {
                    double scale = Math.min(200.0 / img.getWidth(), 50.0 / img.getHeight());
                    int tw = Math.max(1, (int)(img.getWidth() * scale));
                    int th = Math.max(1, (int)(img.getHeight() * scale));
                    BufferedImage out = new BufferedImage(tw, th, BufferedImage.TYPE_INT_RGB);
                    Graphics2D g2 = out.createGraphics();
                    g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                            RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                    g2.setColor(Color.WHITE); g2.fillRect(0, 0, tw, th);
                    g2.drawImage(img, 0, 0, tw, th, null); g2.dispose();
                    JLabel il = new JLabel(new ImageIcon(out));
                    il.setAlignmentX(Component.LEFT_ALIGNMENT);
                    p.add(il); p.add(Box.createVerticalStrut(2)); p.add(byLine());
                    return p;
                }
            }
        } catch (Exception ignored) {}

        JLabel l1 = new JLabel("CLEMSON UNIVERSITY");
        l1.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
        l1.setForeground(C_HDR_BG);
        l1.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.add(l1); p.add(Box.createVerticalStrut(2)); p.add(byLine());
        return p;
    }

    private JLabel byLine() {
        JLabel lbl = new JLabel("Created by Raj");
        lbl.setFont(new Font(Font.SERIF, Font.ITALIC, 9));
        lbl.setForeground(new Color(0x888888));
        lbl.setAlignmentX(Component.LEFT_ALIGNMENT);
        return lbl;
    }

    // ════════════════════════════════════════════════════════════════════════
    //  Image loading & preview
    // ════════════════════════════════════════════════════════════════════════

    private void loadImageFromFile(String path, boolean isRaw) {
        setStatus("Loading: " + new File(path).getName());
        new SwingWorker<ImagePlus, Void>() {
            protected ImagePlus doInBackground() { return IJ.openImage(path); }
            protected void done() {
                try {
                    ImagePlus imp = get();
                    if (imp != null) SwingUtilities.invokeLater(() -> {
                        populateFrom(imp, isRaw);
                        setStatus("Loaded: " + imp.getTitle());
                    });
                    else setStatus("Failed to load: " + new File(path).getName());
                } catch (Exception ex) { setStatus("Error: " + ex.getMessage()); }
            }
        }.execute();
    }

    private void populateFrom(ImagePlus imp, boolean isRaw) {
        if (isRaw) {
            currentRawImp = imp;
            FileInfo fi = imp.getOriginalFileInfo();
            if (fi != null && fi.fileName != null) rawMaskPath = fi.directory + fi.fileName;
            importCalibration(imp);
            fillInfoArea(taRawInfo, imp);
            syncSlider(sliceSliderRaw, imp);
            updatePreview(true);
        } else {
            currentInstImp = imp;
            FileInfo fi = imp.getOriginalFileInfo();
            if (fi != null && fi.fileName != null) instanceMapPath = fi.directory + fi.fileName;
            if (currentRawImp == null) importCalibration(imp);
            fillInfoArea(taInstInfo, imp);
            syncSlider(sliceSliderInst, imp);
            updatePreview(false);
        }
    }

    private void syncSlider(JSlider slider, ImagePlus imp) {
        int nz = Math.max(1, imp.getNSlices());
        slider.setMinimum(1); slider.setMaximum(nz);
        slider.setValue(Math.min(imp.getZ(), nz));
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

    private void importCalibration(ImagePlus imp) {
        Calibration cal = imp.getCalibration();
        if (cal == null) return;
        double sc = unitScale(cal.getUnit());
        if (cal.pixelWidth  > 0) setSpinner(spVoxelX, cal.pixelWidth  * sc);
        if (cal.pixelHeight > 0) setSpinner(spVoxelY, cal.pixelHeight * sc);
        if (cal.pixelDepth  > 0) setSpinner(spVoxelZ, cal.pixelDepth  * sc);
    }

    private void updatePreview(boolean isRaw) {
        ImagePlus imp      = isRaw ? currentRawImp    : currentInstImp;
        JLabel    preview  = isRaw ? imgPreviewRaw    : imgPreviewInst;
        JSlider   slider   = isRaw ? sliceSliderRaw   : sliceSliderInst;
        JLabel    sliceLbl = isRaw ? sliceLabelRaw    : sliceLabelInst;
        if (imp == null) return;

        int z = slider.getValue(), nz = imp.getNSlices();
        sliceLbl.setText(String.format("  Slice: %d / %d  ", z, nz));
        imp.setZ(z);
        ij.process.ImageProcessor ip = imp.getProcessor();
        if (ip == null) return;

        BufferedImage raw = renderGlasbey(ip);
        int pw = preview.getParent() != null ? preview.getParent().getWidth() : raw.getWidth();
        if (pw <= 0) pw = raw.getWidth();
        Image scaled = raw.getScaledInstance(pw, (int)(raw.getHeight() * ((double)pw/raw.getWidth())),
                Image.SCALE_FAST);
        preview.setIcon(new ImageIcon(scaled));
        preview.setText(null);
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
        } else { return ip.getBufferedImage(); }
        return img;
    }

    private void refreshDropdowns() {
        String selR = (String) cbOpenImagesRaw.getSelectedItem();
        String selI = (String) cbOpenImagesInst.getSelectedItem();
        cbOpenImagesRaw.removeAllItems();  cbOpenImagesRaw.addItem("-- select open image --");
        cbOpenImagesInst.removeAllItems(); cbOpenImagesInst.addItem("-- select open image --");
        for (String t : WindowManager.getImageTitles()) {
            cbOpenImagesRaw.addItem(t); cbOpenImagesInst.addItem(t);
        }
        if (selR != null) cbOpenImagesRaw.setSelectedItem(selR);
        if (selI != null) cbOpenImagesInst.setSelectedItem(selI);
    }

    // ════════════════════════════════════════════════════════════════════════
    //  Actions
    // ════════════════════════════════════════════════════════════════════════

    private void onRun() {
        if (!validateInputs()) return;
        savePrefs();

        String ts = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
        currentOutputDir = System.getProperty("java.io.tmpdir")
                + File.separator + "cl_run_" + ts;
        new File(currentOutputDir).mkdirs();

        runningLog.setText("[CL] Starting centerline comparison pipeline...\n"
                + "[CL] Output: " + currentOutputDir + "\n");
        clearResultsUI();
        setStatus("Running pipeline...");
        progressLabel.setText("  Running...");
        btnRun.setEnabled(false); btnStop.setEnabled(true); btnSave.setEnabled(false);

        Consumer<String> lineCb = line -> SwingUtilities.invokeLater(() -> {
            runningLog.append(line + "\n");
            runningLog.setCaretPosition(runningLog.getDocument().getLength());
        });
        Consumer<Boolean> doneCb = success -> SwingUtilities.invokeLater(() -> {
            btnRun.setEnabled(true); btnStop.setEnabled(false); activeRunner = null;
            if (success) {
                setStatus("Done! See Results tab.");
                progressLabel.setText("  Completed successfully.");
                btnSave.setEnabled(true);
                loadResultsIntoUI();
                topTabs.setSelectedIndex(1);
            } else {
                setStatus("Pipeline failed — see Pipeline Log.");
                progressLabel.setText("  Failed. Check the log above.");
            }
        });

        activeRunner = new CenterlineRunner(
                tfPythonExe.getText().trim(),
                rawMaskPath, instanceMapPath, currentOutputDir,
                (double) spVoxelX.getValue(), (double) spVoxelY.getValue(), (double) spVoxelZ.getValue(),
                (double) spToleranceUm.getValue(), cbTolInVoxels.isSelected(),
                (double) spMinBranch.getValue(),
                cbDoOverlays.isSelected(), cbDoTables.isSelected(),
                cbDoCompMaps.isSelected(), cbDoCsv.isSelected(),
                lineCb, doneCb);
        activeRunner.execute();
    }

    private void onStop() {
        if (activeRunner != null) { activeRunner.stopProcess(); activeRunner = null; }
        btnRun.setEnabled(true); btnStop.setEnabled(false);
        setStatus("Stopped.");
        progressLabel.setText("  Stopped by user.");
        runningLog.append("\n[CL] Pipeline stopped by user.\n");
    }

    private void onSave() {
        if (currentOutputDir.isEmpty()) return;
        JFileChooser fc = new JFileChooser(System.getProperty("user.home"));
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        fc.setDialogTitle("Save Results To Folder...");
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File dest = fc.getSelectedFile();
        try {
            copyDir(new File(currentOutputDir), dest);
            setStatus("Saved to: " + dest.getAbsolutePath());
            JOptionPane.showMessageDialog(this,
                    "Results saved to:\n" + dest.getAbsolutePath(),
                    "Saved", JOptionPane.INFORMATION_MESSAGE);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "Save failed: " + ex.getMessage(),
                    "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void copyDir(File src, File dst) throws IOException {
        if (!dst.exists()) dst.mkdirs();
        for (File f : Objects.requireNonNull(src.listFiles())) {
            File d = new File(dst, f.getName());
            if (f.isDirectory()) copyDir(f, d);
            else Files.copy(f.toPath(), d.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    // ── Results loading ───────────────────────────────────────────────────────

    private void loadResultsIntoUI() {
        loadPlot("skel_raw_overlay.png",     "skel_raw_overlay");
        loadPlot("skel_inst_overlay.png",    "skel_inst_overlay");
        loadPlot("skel_comparison.png",      "skel_comparison");
        loadPlot("lost_centerline.png",      "lost_centerline");
        loadPlot("new_centerline.png",       "new_centerline");
        loadPlot("raw_skel_by_label.png",    "raw_skel_by_label");
        loadPlot("raw_skel_consistency.png", "raw_skel_consistency");

        loadCsv("summary_table.csv",    tableSummary);
        loadCsv("raw_branch_table.csv", tableRawBranch);
        loadCsv("inst_branch_table.csv",tableInstBranch);
        loadCsv("node_table.csv",       tableNode);
        loadStats();
        resultTabs.setSelectedIndex(0);
    }

    private void loadPlot(String filename, String key) {
        File f = new File(currentOutputDir, filename);
        if (!f.exists()) return;
        try {
            BufferedImage img = ImageIO.read(f);
            if (img == null) return;
            rawImages.put(key, img); rescalePlot(key);
        } catch (IOException ignored) {}
    }

    private void loadCsv(String filename, JTable table) {
        File f = new File(currentOutputDir, filename);
        if (!f.exists()) return;
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            String header = br.readLine(); if (header == null) return;
            DefaultTableModel model = (DefaultTableModel) table.getModel();
            model.setColumnIdentifiers(header.split(","));
            model.setRowCount(0);
            String line;
            while ((line = br.readLine()) != null) model.addRow(line.split(",", -1));
        } catch (IOException ignored) {}
    }

    private void loadStats() {
        // Try architecture_summary.txt first, then fall back to summary_table.csv
        File txt = new File(currentOutputDir, "architecture_summary.txt");
        if (txt.exists()) {
            try {
                statsArea.setText(new String(Files.readAllBytes(txt.toPath())));
                return;
            } catch (IOException ignored) {}
        }
        File csv = new File(currentOutputDir, "summary_table.csv");
        if (!csv.exists()) return;
        try (BufferedReader br = new BufferedReader(new FileReader(csv))) {
            String header = br.readLine(), values = br.readLine();
            if (header == null || values == null) return;
            String[] keys = header.split(",");
            String[] vals = values.split(",", -1);
            StringBuilder sb = new StringBuilder(
                    "  Architecture Preservation Summary\n  "
                    + "==========================================================" + "\n\n");
            for (int i = 0; i < Math.min(keys.length, vals.length); i++)
                sb.append(String.format("  %-48s %s%n", keys[i], vals[i]));
            statsArea.setText(sb.toString());
        } catch (IOException ignored) {}
    }

    private void clearResultsUI() {
        rawImages.clear();
        for (JLabel lbl : imgLabels.values()) {
            lbl.setIcon(null); lbl.setText("Waiting for pipeline to finish...");
        }
        for (JTable t : new JTable[]{tableSummary, tableRawBranch, tableInstBranch, tableNode})
            ((DefaultTableModel) t.getModel()).setRowCount(0);
        statsArea.setText("Waiting for pipeline to finish...");
    }

    // ── Validation & Prefs ────────────────────────────────────────────────────

    private boolean validateInputs() {
        if (tfPythonExe.getText().trim().isEmpty()) {
            err("Python executable path is required.\nClick 'Input Files' to set it."); return false;
        }
        if (rawMaskPath.isEmpty() || !new File(rawMaskPath).exists()) {
            err("No valid high-envelope binary mask.\nClick 'Input Files' and browse."); return false;
        }
        if (instanceMapPath.isEmpty() || !new File(instanceMapPath).exists()) {
            err("No valid instance label map.\nClick 'Input Files' and browse."); return false;
        }
        if ((double)spVoxelX.getValue()<=0 || (double)spVoxelY.getValue()<=0
                || (double)spVoxelZ.getValue()<=0) {
            err("Voxel sizes must be > 0.\nClick 'Voxel Calibration'."); return false;
        }
        if ((double)spToleranceUm.getValue() <= 0) {
            err("Matching tolerance must be > 0.\nClick 'Comparison Settings'."); return false;
        }
        return true;
    }

    private void err(String msg) {
        JOptionPane.showMessageDialog(this, msg, "Input Error", JOptionPane.ERROR_MESSAGE);
    }

    private void loadPrefs() {
        tfPythonExe.setText(CenterlinePrefs.get(CenterlinePrefs.KEY_PYTHON_EXE,
                CenterlinePrefs.DEF_PYTHON_EXE));
        setSpinner(spVoxelX,      CenterlinePrefs.getDouble(CenterlinePrefs.KEY_VOXEL_X,      CenterlinePrefs.DEF_VOXEL_X));
        setSpinner(spVoxelY,      CenterlinePrefs.getDouble(CenterlinePrefs.KEY_VOXEL_Y,      CenterlinePrefs.DEF_VOXEL_Y));
        setSpinner(spVoxelZ,      CenterlinePrefs.getDouble(CenterlinePrefs.KEY_VOXEL_Z,      CenterlinePrefs.DEF_VOXEL_Z));
        setSpinner(spToleranceUm, CenterlinePrefs.getDouble(CenterlinePrefs.KEY_TOLERANCE_UM, CenterlinePrefs.DEF_TOLERANCE_UM));
        setSpinner(spMinBranch,   CenterlinePrefs.getDouble(CenterlinePrefs.KEY_MIN_BRANCH,   CenterlinePrefs.DEF_MIN_BRANCH));
        cbTolInVoxels.setSelected(CenterlinePrefs.getBoolean(CenterlinePrefs.KEY_TOL_IN_VOXELS, CenterlinePrefs.DEF_TOL_IN_VOXELS));
        cbDoOverlays.setSelected( CenterlinePrefs.getBoolean(CenterlinePrefs.KEY_DO_OVERLAYS,   CenterlinePrefs.DEF_DO_OVERLAYS));
        cbDoTables.setSelected(   CenterlinePrefs.getBoolean(CenterlinePrefs.KEY_DO_TABLES,     CenterlinePrefs.DEF_DO_TABLES));
        cbDoCompMaps.setSelected( CenterlinePrefs.getBoolean(CenterlinePrefs.KEY_DO_COMP_MAPS,  CenterlinePrefs.DEF_DO_COMP_MAPS));
        cbDoCsv.setSelected(      CenterlinePrefs.getBoolean(CenterlinePrefs.KEY_DO_CSV,        CenterlinePrefs.DEF_DO_CSV));
    }

    private void savePrefs() {
        CenterlinePrefs.saveAll(
                tfPythonExe.getText().trim(), rawMaskPath, instanceMapPath, currentOutputDir,
                (double)spVoxelX.getValue(), (double)spVoxelY.getValue(), (double)spVoxelZ.getValue(),
                (double)spToleranceUm.getValue(), cbTolInVoxels.isSelected(),
                (double)spMinBranch.getValue(),
                cbDoOverlays.isSelected(), cbDoTables.isSelected(),
                cbDoCompMaps.isSelected(), cbDoCsv.isSelected());
    }

    // ════════════════════════════════════════════════════════════════════════
    //  Helpers & widget factories
    // ════════════════════════════════════════════════════════════════════════

    private double unitScale(String unit) {
        if (unit == null) return 1.0;
        switch (unit.toLowerCase().replaceAll("[^a-z]", "")) {
            case "mm": return 1000.0;
            case "cm": return 10000.0;
            case "nm": return 0.001;
            default:   return 1.0;
        }
    }

    private void setStatus(String msg) { if (statusBar != null) statusBar.setText(msg); }

    private void setSpinner(JSpinner sp, double v) {
        SpinnerNumberModel m = (SpinnerNumberModel) sp.getModel();
        if (m.getMinimum() instanceof Integer) sp.setValue((int) v);
        else sp.setValue(v);
    }

    /** Returns a JFileChooser after the user approved it, or null if cancelled. */
    private JFileChooser browseFC(String startPath, String dialogTitle, JDialog parent) {
        String startDir = (startPath.isEmpty() || !new File(startPath).exists())
                ? System.getProperty("user.home") : new File(startPath).getParent();
        JFileChooser fc = new JFileChooser(startDir);
        fc.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter(
                "TIFF files", "tif", "tiff"));
        fc.setDialogTitle(dialogTitle);
        return (fc.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION) ? fc : null;
    }

    private JLabel pathLabel(String path) {
        JLabel lbl = new JLabel(path.isEmpty() ? "No file selected" : new File(path).getName());
        lbl.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));
        lbl.setForeground(new Color(0x444444));
        return lbl;
    }

    // ── Widget instance initializer (must run before buildUI) ─────────────────
    {
        cbOpenImagesRaw  = new JComboBox<>();
        cbOpenImagesInst = new JComboBox<>();
        taRawInfo  = infoArea(); taInstInfo = infoArea();
        tfPythonExe = new JTextField("python", 24);
        tfPythonExe.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(C_SEC_BOR),
                BorderFactory.createEmptyBorder(2, 4, 2, 4)));

        spVoxelX      = dblSpinner(1.895, 0.001, 9999.0, 0.001);
        spVoxelY      = dblSpinner(1.895, 0.001, 9999.0, 0.001);
        spVoxelZ      = dblSpinner(1.895, 0.001, 9999.0, 0.001);
        spToleranceUm = dblSpinner(5.0,   0.001, 9999.0, 0.5);
        spMinBranch   = dblSpinner(0.0,   0.0,   9999.0, 0.5);

        cbTolInVoxels = new JCheckBox("Use voxels instead of µm for tolerance");   cbTolInVoxels.setOpaque(false);
        cbDoOverlays  = new JCheckBox("Visual skeleton graph overlays",     true);  cbDoOverlays.setOpaque(false);
        cbDoTables    = new JCheckBox("Graph branch / node tables",         true);  cbDoTables.setOpaque(false);
        cbDoCompMaps  = new JCheckBox("Comparison maps (lost/new/preserved)",true); cbDoCompMaps.setOpaque(false);
        cbDoCsv       = new JCheckBox("Export all tables to CSV",           true);  cbDoCsv.setOpaque(false);
    }

    private JTextArea infoArea() {
        JTextArea ta = new JTextArea(3, 0);
        ta.setEditable(false);
        ta.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));
        ta.setBackground(new Color(0xF5F5F5));
        ta.setForeground(C_LBL);
        ta.setBorder(BorderFactory.createEmptyBorder(3, 6, 3, 6));
        ta.setText("No image selected.");
        return ta;
    }

    private JSpinner dblSpinner(double v, double mn, double mx, double step) {
        JSpinner s = new JSpinner(new SpinnerNumberModel(v, mn, mx, step));
        ((JSpinner.DefaultEditor) s.getEditor()).getTextField().setColumns(8);
        return s;
    }

    private JButton tealBtn(String t) {
        JButton b = new JButton(t);
        b.setBackground(C_NAV_BG); b.setForeground(Color.WHITE);
        b.setOpaque(true); b.setFocusPainted(false);
        b.setFont(b.getFont().deriveFont(Font.BOLD));
        return b;
    }

    private JButton smallBtn(String t) {
        return new JButton(t);
    }

    private void styleRunBtn(JButton b) {
        b.setBackground(C_HDR_BG); b.setForeground(Color.WHITE);
        b.setOpaque(true); b.setFocusPainted(false);
        b.setFont(b.getFont().deriveFont(Font.BOLD, 13f));
        b.setPreferredSize(new Dimension(150, 32));
    }

    private JPanel formPanel() {
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));
        return p;
    }

    private JPanel formRow(String label, JComponent field) {
        JPanel r = new JPanel(new BorderLayout(8, 0));
        r.setOpaque(false); r.setMaximumSize(new Dimension(Integer.MAX_VALUE, 30));
        JLabel lbl = new JLabel(label);
        lbl.setForeground(C_LBL); lbl.setFont(lbl.getFont().deriveFont(Font.BOLD, 11f));
        lbl.setPreferredSize(new Dimension(200, 24));
        r.add(lbl, BorderLayout.WEST); r.add(field, BorderLayout.CENTER);
        return r;
    }

    private JPanel hrow() {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        p.setOpaque(false); p.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.setMaximumSize(new Dimension(Integer.MAX_VALUE, 32));
        return p;
    }

    private JLabel sectionLabel(String text) {
        JLabel l = new JLabel(text);
        l.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
        l.setForeground(C_LBL); l.setAlignmentX(Component.LEFT_ALIGNMENT);
        return l;
    }

    private JDialog popupDialog(String title) {
        JDialog d = new JDialog(this, title, true);
        d.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        return d;
    }

    private JPanel infoBanner(String text) {
        JPanel banner = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 2));
        banner.setBackground(new Color(0xEEEEEE));
        banner.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(C_SEC_BOR, 1),
                BorderFactory.createEmptyBorder(4, 8, 4, 8)));
        banner.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel l = new JLabel(text);
        l.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));
        l.setForeground(new Color(0x222222));
        banner.add(l);
        return banner;
    }

    private void sep(JPanel p) {
        JSeparator s = new JSeparator();
        s.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.add(s);
    }
}
