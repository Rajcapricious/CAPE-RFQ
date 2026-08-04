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
import java.util.function.Consumer;

/**
 * Fiber 3D Morphometry & Diameter Analysis — main dialog.
 * Drives fiber_morph_pipeline.py to compute per-fiber morphometric descriptors
 * from a 3D instance label map.
 *
 * Layout: sky-blue header | Analysis tab (sidebar + preview + log) | Results tab
 */
public class FiberMorphDialog extends JFrame {

    // ── Sky-blue palette (matches FiberArchDialog) ────────────────────────────
    private static final Color C_HDR_BG    = new Color(0x1565C0);
    private static final Color C_HDR_FG    = Color.WHITE;
    private static final Color C_HDR_SUB   = new Color(0xBBDEFB);
    private static final Color C_NAV_BG    = new Color(0x0D47A1);
    private static final Color C_NAV_HOV   = new Color(0x1976D2);
    private static final Color C_SIDE_BG   = new Color(0x0A3A7E);
    private static final Color C_PREV_BG   = new Color(0x071526);
    private static final Color C_PROG_BG   = new Color(0x0E2A50);
    private static final Color C_LOG_BG    = new Color(0x071526);
    private static final Color C_LOG_FG    = new Color(0x90CAF9);
    private static final Color C_BTN_RUN   = new Color(0x1565C0);
    private static final Color C_SEC_BOR   = new Color(0x42A5F5);
    private static final Color C_LBL       = new Color(0x0D47A1);
    private static final Color C_ACCENT    = new Color(0x1565C0);
    private static final Color C_TAB_INACT = new Color(0x0A2D6B);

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
                            pal[i] = ((b[i] & 0xFF) << 16) | ((b[256+i] & 0xFF) << 8) | (b[512+i] & 0xFF);
                        return pal;
                    }
                }
            }
        } catch (Exception ignored) {}
        int[] pal = new int[256];
        pal[0] = 0x000000;
        for (int i = 1; i < 256; i++) {
            float h = (i * 0.618033988749895f) % 1.0f;
            float s = 0.60f + 0.30f * ((i*7) % 9) / 9f;
            float v = 0.72f + 0.28f * ((i*13)% 7) / 7f;
            pal[i] = Color.HSBtoRGB(h, s, v) & 0xFFFFFF;
        }
        return pal;
    }

    private static int glasbeyRGB(int label) {
        if (label == 0) return 0x000000;
        return GLASBEY[((label - 1) % 255) + 1];
    }

    // ── Settings fields ───────────────────────────────────────────────────────
    private JTextField        tfPythonExe;
    private JSpinner          spVoxelX, spVoxelY, spVoxelZ;
    private JSpinner          spMinVolume, spMinLength;
    private JCheckBox         cbSurfaceArea, cbCrossSection;
    private JCheckBox         cbSaveCL, cbSaveDMap;

    private JComboBox<String> cbOpenImages;
    private JTextArea         taImageInfo;
    private String            inputMapPath = "";

    // ── Analysis tab widgets ──────────────────────────────────────────────────
    private JLabel      imgPreview;
    private JSlider     sliceSlider;
    private JLabel      sliceLabel;
    private JLabel      progressLabel;
    private ImagePlus   currentImp;
    private JTextArea   runningLog;

    // ── Run controls ──────────────────────────────────────────────────────────
    private JButton     btnRun, btnStop, btnSave;
    private JLabel      statusBar;
    private JTabbedPane topTabs;

    // ── Results tab ───────────────────────────────────────────────────────────
    private JTabbedPane resultTabs;
    private final Map<String, JLabel>        imgLabels = new LinkedHashMap<>();
    private final Map<String, BufferedImage> rawImages = new LinkedHashMap<>();
    private JTable    fiberTable, summaryTable;
    private JTextArea qcArea;

    private String          currentOutputDir = "";
    private FiberMorphRunner activeRunner;

    // ─────────────────────────────────────────────────────────────────────────

    public FiberMorphDialog() {
        super("Fiber 3D Morphometry & Diameter Analysis");
        initFields();
        buildUI();
        loadPrefs();
        refreshDropdown();
        autoFill();
        setMinimumSize(new Dimension(960, 700));
        setSize(936, 816);
        setLocationRelativeTo(null);
    }

    // ── Field init ────────────────────────────────────────────────────────────

    private void initFields() {
        tfPythonExe  = new JTextField("python", 24);
        tfPythonExe.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(C_SEC_BOR),
                BorderFactory.createEmptyBorder(2, 4, 2, 4)));

        spVoxelX    = dblSpinner(1.895, 0.001, 9999.0, 0.001);
        spVoxelY    = dblSpinner(1.895, 0.001, 9999.0, 0.001);
        spVoxelZ    = dblSpinner(1.895, 0.001, 9999.0, 0.001);
        spMinVolume = dblSpinner(0.0,   0.0,   1e12,   100.0);
        spMinLength = dblSpinner(0.0,   0.0,   1e6,    1.0);

        cbSurfaceArea = new JCheckBox("Compute surface area (marching cubes)", true);
        cbCrossSection= new JCheckBox("Compute cross-sectional slicing (slow)", false);
        cbSaveCL      = new JCheckBox("Save centerline points CSV", true);
        cbSaveDMap    = new JCheckBox("Save diameter map TIFF", false);

        for (JCheckBox cb : new JCheckBox[]{cbSurfaceArea, cbCrossSection, cbSaveCL, cbSaveDMap})
            cb.setOpaque(false);

        cbOpenImages = new JComboBox<>();
        cbOpenImages.addActionListener(e -> onImageSelected());
        taImageInfo  = infoArea();
    }

    // ── UI layout ─────────────────────────────────────────────────────────────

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

        JLabel title = new JLabel("Fiber 3D Morphometry & Diameter Analysis", SwingConstants.CENTER);
        title.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 20));
        title.setForeground(C_HDR_FG);

        JLabel sub = new JLabel(
                "Per-Fiber Diameter  •  Length  •  Volume  •  Shape  •  PCA  •  Quality Flags  •  Clemson University",
                SwingConstants.CENTER);
        sub.setFont(new Font(Font.SANS_SERIF, Font.ITALIC, 11));
        sub.setForeground(C_HDR_SUB);

        hdr.add(title); hdr.add(sub);
        return hdr;
    }

    private JTabbedPane buildMainTabs() {
        topTabs = new JTabbedPane(JTabbedPane.TOP);
        topTabs.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
        topTabs.addTab("  Analysis  ", buildAnalysisTab());
        topTabs.addTab("  Results   ", buildResultsTab());
        colorTabs(topTabs);
        topTabs.addChangeListener(e -> colorTabs(topTabs));
        return topTabs;
    }

    private void colorTabs(JTabbedPane tabs) {
        for (int i = 0; i < tabs.getTabCount(); i++) {
            tabs.setBackgroundAt(i, tabs.getSelectedIndex() == i ? C_ACCENT : C_TAB_INACT);
            tabs.setForegroundAt(i, Color.WHITE);
        }
    }

    // ── Analysis tab ──────────────────────────────────────────────────────────

    private JPanel buildAnalysisTab() {
        JPanel root = new JPanel(new BorderLayout());
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,
                buildSidebar(), buildPreviewPanel());
        split.setDividerLocation(180); split.setDividerSize(4); split.setResizeWeight(0.0);
        root.add(split,        BorderLayout.CENTER);
        root.add(buildLogPanel(), BorderLayout.SOUTH);
        return root;
    }

    private JPanel buildSidebar() {
        JPanel p = new JPanel(new BorderLayout());
        p.setBackground(C_SIDE_BG);
        p.setPreferredSize(new Dimension(180, 0));

        JLabel title = new JLabel("  Configuration", SwingConstants.LEFT);
        title.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
        title.setForeground(C_HDR_SUB); title.setBackground(C_HDR_BG);
        title.setOpaque(true); title.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));

        JPanel nav = new JPanel();
        nav.setLayout(new BoxLayout(nav, BoxLayout.Y_AXIS));
        nav.setBackground(C_SIDE_BG);
        nav.setBorder(BorderFactory.createEmptyBorder(10, 8, 8, 8));

        nav.add(navBtn("Input Files\n& Python",      this::showInputDialog));
        nav.add(Box.createVerticalStrut(8));
        nav.add(navBtn("Voxel Size\n& Calibration",  this::showVoxelDialog));
        nav.add(Box.createVerticalStrut(8));
        nav.add(navBtn("Filtering\n& Thresholds",    this::showFilterDialog));
        nav.add(Box.createVerticalStrut(8));
        nav.add(navBtn("Output\nOptions",            this::showOutputDialog));

        p.add(title,  BorderLayout.NORTH);
        p.add(nav,    BorderLayout.CENTER);
        return p;
    }

    private JPanel buildPreviewPanel() {
        imgPreview = new JLabel(
                "<html><center>Select a label map via<br><b>Input Files</b><br>"
                + "to preview fibers here.</center></html>",
                SwingConstants.CENTER);
        imgPreview.setForeground(C_HDR_SUB);
        imgPreview.setBackground(C_PREV_BG);
        imgPreview.setOpaque(true);

        sliceSlider = new JSlider(1, 1, 1);
        sliceSlider.setBackground(C_PROG_BG);
        sliceSlider.setPaintTicks(false); sliceSlider.setPaintLabels(false);
        sliceSlider.setSnapToTicks(true);
        sliceSlider.addChangeListener(e -> updatePreview());

        sliceLabel = new JLabel("  Slice: 1 / 1  ");
        sliceLabel.setForeground(C_HDR_SUB);
        sliceLabel.setFont(new Font(Font.MONOSPACED, Font.BOLD, 11));

        JPanel sliderRow = new JPanel(new BorderLayout(6, 0));
        sliderRow.setBackground(C_PROG_BG);
        sliderRow.setBorder(BorderFactory.createEmptyBorder(2, 8, 4, 8));
        sliderRow.add(sliceLabel, BorderLayout.WEST);
        sliderRow.add(sliceSlider, BorderLayout.CENTER);

        progressLabel = new JLabel("  Ready.", SwingConstants.LEFT);
        progressLabel.setForeground(C_HDR_SUB); progressLabel.setBackground(C_PROG_BG);
        progressLabel.setOpaque(true);
        progressLabel.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        progressLabel.setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 8));

        JScrollPane scroll = new JScrollPane(imgPreview,
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(null); scroll.getViewport().setBackground(C_PREV_BG);
        scroll.getViewport().addComponentListener(new java.awt.event.ComponentAdapter() {
            public void componentResized(java.awt.event.ComponentEvent e) { updatePreview(); }
        });

        JPanel bottom = new JPanel(new GridLayout(2, 1));
        bottom.setBackground(C_PROG_BG);
        bottom.add(sliderRow); bottom.add(progressLabel);

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(C_PREV_BG);
        root.add(scroll, BorderLayout.CENTER);
        root.add(bottom, BorderLayout.SOUTH);
        return root;
    }

    private JPanel buildLogPanel() {
        runningLog = new JTextArea();
        runningLog.setEditable(false);
        runningLog.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        runningLog.setBackground(C_LOG_BG); runningLog.setForeground(C_LOG_FG);
        runningLog.setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 10));
        runningLog.setText("Pipeline output will appear here when running …\n");

        JScrollPane logSc = new JScrollPane(runningLog); logSc.setBorder(null);
        logSc.setPreferredSize(new Dimension(0, 130));

        JLabel hdr = new JLabel("  Pipeline Log", SwingConstants.LEFT);
        hdr.setBackground(C_NAV_BG); hdr.setForeground(Color.WHITE); hdr.setOpaque(true);
        hdr.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
        hdr.setBorder(BorderFactory.createEmptyBorder(3, 10, 3, 10));

        JButton clear = new JButton("Clear");
        clear.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 10));
        clear.setMargin(new Insets(1, 6, 1, 6)); clear.setFocusPainted(false);
        clear.addActionListener(e -> runningLog.setText(""));

        JPanel hdrRow = new JPanel(new BorderLayout()); hdrRow.setBackground(C_NAV_BG);
        hdrRow.add(hdr, BorderLayout.WEST); hdrRow.add(clear, BorderLayout.EAST);

        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createMatteBorder(2, 0, 0, 0, C_ACCENT));
        panel.add(hdrRow, BorderLayout.NORTH); panel.add(logSc, BorderLayout.CENTER);
        return panel;
    }

    // ── Results tab ───────────────────────────────────────────────────────────

    private JPanel buildResultsTab() {
        resultTabs = new JTabbedPane(JTabbedPane.TOP);
        resultTabs.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
        resultTabs.setBackground(C_HDR_BG); resultTabs.setForeground(Color.WHITE);

        // ── Morphometry plots ─────────────────────────────────────────────────
        resultTabs.addTab("Diameter",        buildImgPanel("hist_diameter"));
        resultTabs.addTab("Length",          buildImgPanel("hist_length"));
        resultTabs.addTab("Aspect Ratio",    buildImgPanel("hist_aspect_ratio"));
        resultTabs.addTab("Tortuosity",      buildImgPanel("hist_tortuosity"));
        resultTabs.addTab("Volume",          buildImgPanel("hist_volume"));
        resultTabs.addTab("CV Diameter",     buildImgPanel("hist_cv_diameter"));
        resultTabs.addTab("Surface Area",    buildImgPanel("hist_surface_area"));
        resultTabs.addTab("Sphericity",      buildImgPanel("hist_sphericity"));
        resultTabs.addTab("L vs D",          buildImgPanel("scatter_length_vs_diameter"));
        resultTabs.addTab("AR vs Tort",      buildImgPanel("scatter_aspectratio_vs_tortuosity"));
        resultTabs.addTab("SA vs Vol",       buildImgPanel("scatter_sa_vs_volume"));
        resultTabs.addTab("CV vs D",         buildImgPanel("scatter_cv_vs_diameter"));
        // ── Tables & logs ──────────────────────────────────────────────────────
        resultTabs.addTab("Fiber Table",     buildFiberTablePanel());
        resultTabs.addTab("Summary Stats",   buildSummaryTablePanel());
        resultTabs.addTab("QC Log",          buildQCPanel());

        colorSubTabs(resultTabs);
        resultTabs.addChangeListener(e -> colorSubTabs(resultTabs));

        JPanel root = new JPanel(new BorderLayout());
        root.add(resultTabs, BorderLayout.CENTER);
        return root;
    }

    private void colorSubTabs(JTabbedPane tabs) {
        for (int i = 0; i < tabs.getTabCount(); i++) {
            tabs.setBackgroundAt(i, tabs.getSelectedIndex() == i ? C_HDR_BG : C_NAV_BG);
            tabs.setForegroundAt(i, Color.WHITE);
        }
    }

    private JPanel buildImgPanel(String key) {
        JLabel lbl = new JLabel("Run the pipeline to see this plot.", SwingConstants.CENTER);
        lbl.setFont(new Font(Font.SANS_SERIF, Font.ITALIC, 13));
        lbl.setForeground(Color.GRAY); lbl.setVerticalAlignment(SwingConstants.CENTER);
        imgLabels.put(key, lbl);
        JScrollPane sc = new JScrollPane(lbl); sc.setBorder(null); sc.getViewport().setBackground(Color.WHITE);
        sc.getViewport().addComponentListener(new java.awt.event.ComponentAdapter() {
            public void componentResized(java.awt.event.ComponentEvent e) { rescalePlot(key); }
        });
        JPanel root = new JPanel(new BorderLayout()); root.add(sc, BorderLayout.CENTER); return root;
    }

    private void rescalePlot(String key) {
        BufferedImage raw = rawImages.get(key); JLabel lbl = imgLabels.get(key);
        if (raw == null || lbl == null) return;
        int pw = lbl.getParent() != null ? lbl.getParent().getWidth() : 0;
        if (pw <= 0) return;
        int w = pw, h = (int)((double)raw.getHeight() / raw.getWidth() * w);
        new SwingWorker<ImageIcon, Void>() {
            protected ImageIcon doInBackground() { return new ImageIcon(raw.getScaledInstance(w, h, Image.SCALE_SMOOTH)); }
            protected void done() { try { lbl.setIcon(get()); lbl.setText(null); } catch (Exception ignored) {} }
        }.execute();
    }

    private JPanel buildFiberTablePanel() {
        fiberTable = new JTable(new DefaultTableModel(new Object[]{
            "fiber_id","voxel_count","volume","surface_area",
            "mean_diameter","median_diameter","std_diameter","cv_diameter",
            "centerline_length","end_to_end_length","tortuosity",
            "aspect_ratio_centerline","sphericity","solidity","major_axis_length",
            // Quality
            "boundary_touching_flag","skeleton_failure_flag",
            "diameter_reliability_score","length_reliability_score"}, 0));
        fiberTable.setAutoCreateRowSorter(true);
        fiberTable.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        fiberTable.getTableHeader().setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
        fiberTable.setFillsViewportHeight(true);

        JPanel root = new JPanel(new BorderLayout());
        root.add(new JScrollPane(fiberTable), BorderLayout.CENTER);
        JLabel hint = new JLabel("   Full table → fiber_morphometry.csv  |  Click column headers to sort");
        hint.setFont(new Font(Font.SANS_SERIF, Font.ITALIC, 11)); hint.setForeground(Color.GRAY);
        root.add(hint, BorderLayout.SOUTH); return root;
    }

    private JPanel buildSummaryTablePanel() {
        summaryTable = new JTable(new DefaultTableModel(
                new Object[]{"metric","mean","std","min","max","median"}, 0));
        summaryTable.setAutoCreateRowSorter(true);
        summaryTable.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        summaryTable.getTableHeader().setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
        summaryTable.setFillsViewportHeight(true);

        JPanel root = new JPanel(new BorderLayout());
        root.add(new JScrollPane(summaryTable), BorderLayout.CENTER);
        JLabel hint = new JLabel("   Population-level statistics across all fibers");
        hint.setFont(new Font(Font.SANS_SERIF, Font.ITALIC, 11)); hint.setForeground(Color.GRAY);
        root.add(hint, BorderLayout.SOUTH); return root;
    }

    private JScrollPane buildQCPanel() {
        qcArea = new JTextArea();
        qcArea.setEditable(false);
        qcArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        qcArea.setBackground(new Color(0xF5F5F5)); qcArea.setForeground(C_LBL);
        qcArea.setBorder(BorderFactory.createEmptyBorder(12, 16, 12, 16));
        qcArea.setText("Quality control log will appear here after the pipeline runs.");
        return new JScrollPane(qcArea);
    }

    // ── Bottom bar ────────────────────────────────────────────────────────────

    private JPanel buildBottomBar() {
        JPanel bar = new JPanel(new BorderLayout(8, 0)) {
            public Dimension getMinimumSize()   { return new Dimension(0, 72); }
            public Dimension getPreferredSize() { Dimension d = super.getPreferredSize(); d.height = Math.max(d.height, 72); return d; }
        };
        bar.setBackground(Color.WHITE);
        bar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(3, 0, 0, 0, C_HDR_BG),
                BorderFactory.createEmptyBorder(5, 10, 5, 10)));

        statusBar = new JLabel("Ready — configure inputs, then click Run Pipeline.");
        statusBar.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        statusBar.setForeground(C_LBL);
        JPanel centerWrap = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 0));
        centerWrap.setOpaque(false); centerWrap.add(statusBar);

        btnRun  = new JButton("  Run Morphometry Pipeline  ");
        btnStop = new JButton("Stop");
        btnSave = new JButton("Save Results...");
        styleRunBtn(btnRun); btnStop.setEnabled(false); btnSave.setEnabled(false);

        btnRun.addActionListener(e  -> onRun());
        btnStop.addActionListener(e -> onStop());
        btnSave.addActionListener(e -> onSave());

        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        btns.setOpaque(false); btns.add(btnRun); btns.add(btnStop); btns.add(btnSave);

        bar.add(buildLogoPanel(), BorderLayout.WEST);
        bar.add(centerWrap,       BorderLayout.CENTER);
        bar.add(btns,             BorderLayout.EAST);
        return bar;
    }

    private JPanel buildLogoPanel() {
        JPanel p = new JPanel(); p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setBackground(Color.WHITE); p.setBorder(BorderFactory.createEmptyBorder(3, 0, 3, 16));
        try (InputStream is = FiberMorphDialog.class.getResourceAsStream(
                "ClemsonUniversityPaw_CMYK__Orange-Purple.jpg")) {
            if (is != null) {
                BufferedImage img = ImageIO.read(is);
                if (img != null) {
                    double sc = Math.min(200.0/img.getWidth(), 52.0/img.getHeight());
                    int tw = Math.max(1,(int)(img.getWidth()*sc));
                    int th = Math.max(1,(int)(img.getHeight()*sc));
                    BufferedImage out = new BufferedImage(tw, th, BufferedImage.TYPE_INT_RGB);
                    Graphics2D g2 = out.createGraphics();
                    g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                    g2.setColor(Color.WHITE); g2.fillRect(0,0,tw,th);
                    g2.drawImage(img,0,0,tw,th,null); g2.dispose();
                    JLabel il = new JLabel(new ImageIcon(out)); il.setAlignmentX(Component.LEFT_ALIGNMENT);
                    p.add(il); p.add(Box.createVerticalStrut(2));
                    p.add(byLine()); return p;
                }
            }
        } catch (Exception ignored) {}
        JLabel l1 = new JLabel("CLEMSON UNIVERSITY");
        l1.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12)); l1.setForeground(C_HDR_BG);
        l1.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.add(l1); p.add(Box.createVerticalStrut(2)); p.add(byLine()); return p;
    }

    private JLabel byLine() {
        JLabel l = new JLabel("Created by Raj");
        l.setFont(new Font(Font.SERIF, Font.ITALIC, 9)); l.setForeground(new Color(0x888888));
        l.setAlignmentX(Component.LEFT_ALIGNMENT); return l;
    }

    // ── Settings dialogs ──────────────────────────────────────────────────────

    private void showInputDialog() {
        JDialog d = popup("Input Files & Python");
        JPanel p = formPanel();

        p.add(sectionLabel("Instance Label Map  (uint16 TIFF, ZYX)"));
        p.add(Box.createVerticalStrut(4));
        JLabel pathDisp = pathLabel(inputMapPath);
        JButton btnBrowse = blueBtn("Browse Label Map (.tif / .tiff) …");
        btnBrowse.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(
                    inputMapPath.isEmpty() ? System.getProperty("user.home") : new File(inputMapPath).getParent());
            fc.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("TIFF files","tif","tiff"));
            if (fc.showOpenDialog(d) == JFileChooser.APPROVE_OPTION) {
                inputMapPath = ""; currentImp = null; currentOutputDir = "";
                taImageInfo.setText("No image selected."); clearResultsUI();
                inputMapPath = fc.getSelectedFile().getAbsolutePath();
                pathDisp.setText(new File(inputMapPath).getName());
                loadImageFromFile(inputMapPath);
            }
        });
        JPanel browseRow = hrow(); browseRow.add(btnBrowse); browseRow.add(Box.createHorizontalStrut(8)); browseRow.add(pathDisp);
        p.add(browseRow); p.add(Box.createVerticalStrut(10)); sep(p); p.add(Box.createVerticalStrut(8));

        p.add(sectionLabel("Or use an open Fiji image"));
        cbOpenImages.setMaximumSize(new Dimension(300, 26));
        JButton btnR = blueBtn("Refresh"); JButton btnA = blueBtn("Use selected");
        btnR.addActionListener(e -> refreshDropdown());
        btnA.addActionListener(e -> { autoFill(); d.dispose(); });
        JPanel row1 = hrow();
        row1.add(new JLabel("Open images: ")); row1.add(cbOpenImages);
        row1.add(Box.createHorizontalStrut(4)); row1.add(btnR);
        row1.add(Box.createHorizontalStrut(4)); row1.add(btnA);
        p.add(row1); p.add(Box.createVerticalStrut(4));
        JScrollPane infoSc = new JScrollPane(taImageInfo);
        infoSc.setPreferredSize(new Dimension(520, 65)); infoSc.setBorder(BorderFactory.createLineBorder(C_SEC_BOR));
        p.add(infoSc); p.add(Box.createVerticalStrut(10)); sep(p); p.add(Box.createVerticalStrut(8));

        p.add(sectionLabel("Python Executable"));
        p.add(Box.createVerticalStrut(4));
        JPanel pyRow = new JPanel(new BorderLayout(6,0)); pyRow.setOpaque(false);
        JButton pyBrowse = new JButton("Browse …");
        pyBrowse.addActionListener(e -> {
            JFileChooser fc = new JFileChooser();
            if (fc.showOpenDialog(d) == JFileChooser.APPROVE_OPTION)
                tfPythonExe.setText(fc.getSelectedFile().getAbsolutePath());
        });
        pyRow.add(new JLabel("Path: "), BorderLayout.WEST);
        pyRow.add(tfPythonExe, BorderLayout.CENTER);
        pyRow.add(pyBrowse, BorderLayout.EAST);
        p.add(pyRow); p.add(Box.createVerticalStrut(12));

        JButton ok = blueBtn("OK"); ok.addActionListener(e -> d.dispose());
        JPanel br = hrow(); br.add(ok); p.add(br);

        d.add(p); d.pack(); d.setSize(Math.max(d.getWidth(),560), d.getHeight());
        d.setLocationRelativeTo(this); d.setVisible(true);
    }

    private void showVoxelDialog() {
        JDialog d = popup("Voxel Size & Calibration");
        JPanel p = formPanel();

        if (currentImp != null) {
            Calibration cal = currentImp.getCalibration();
            p.add(infoBanner(currentImp.getTitle() + "  |  " +
                    (cal != null ? String.format("%.4f × %.4f × %.4f %s",
                            cal.pixelWidth, cal.pixelHeight, cal.pixelDepth, cal.getUnit())
                                 : "no calibration")));
            JButton re = blueBtn("↺  Re-import from image");
            re.addActionListener(e -> importCalibration(currentImp));
            JPanel rr = hrow(); rr.add(re);
            p.add(Box.createVerticalStrut(4)); p.add(rr);
            p.add(Box.createVerticalStrut(10)); sep(p); p.add(Box.createVerticalStrut(8));
        }

        p.add(sectionLabel("Voxel Spacing  (µm / pixel)"));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Voxel X (µm/px):", spVoxelX));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Voxel Y (µm/px):", spVoxelY));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Voxel Z (µm/px):", spVoxelZ));
        p.add(Box.createVerticalStrut(14));
        JButton ok = blueBtn("OK"); ok.addActionListener(e -> d.dispose());
        JPanel br = hrow(); br.add(ok); p.add(br);

        d.add(new JScrollPane(p)); d.pack();
        d.setSize(Math.max(d.getWidth(),400), d.getHeight());
        d.setLocationRelativeTo(this); d.setVisible(true);
    }

    private void showFilterDialog() {
        JDialog d = popup("Filtering & Thresholds");
        JPanel p = formPanel();

        p.add(sectionLabel("Minimum size thresholds  (0 = no filter)"));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Min fiber volume (µm³):", spMinVolume));
        p.add(Box.createVerticalStrut(6));
        p.add(formRow("Min fiber length (µm):",  spMinLength));
        p.add(Box.createVerticalStrut(14));
        JButton ok = blueBtn("OK"); ok.addActionListener(e -> d.dispose());
        JPanel br = hrow(); br.add(ok); p.add(br);

        d.add(new JScrollPane(p)); d.pack();
        d.setSize(Math.max(d.getWidth(),380), d.getHeight());
        d.setLocationRelativeTo(this); d.setVisible(true);
    }

    private void showOutputDialog() {
        JDialog d = popup("Output Options");
        JPanel p = formPanel();

        p.add(sectionLabel("Computation options"));
        p.add(Box.createVerticalStrut(8));
        for (JCheckBox cb : new JCheckBox[]{cbSurfaceArea, cbCrossSection}) {
            JPanel r = hrow(); r.add(cb); p.add(r); p.add(Box.createVerticalStrut(4));
        }
        p.add(Box.createVerticalStrut(8)); sep(p); p.add(Box.createVerticalStrut(8));
        p.add(sectionLabel("Additional outputs"));
        p.add(Box.createVerticalStrut(8));
        for (JCheckBox cb : new JCheckBox[]{cbSaveCL, cbSaveDMap}) {
            JPanel r = hrow(); r.add(cb); p.add(r); p.add(Box.createVerticalStrut(4));
        }
        p.add(Box.createVerticalStrut(12));

        JLabel note = new JLabel("<html><small><i>All outputs (CSV, plots, QC log) are always saved.<br>"
                + "Use 'Save Results…' to copy to a permanent folder.</i></small></html>");
        note.setForeground(Color.GRAY); note.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.add(note); p.add(Box.createVerticalStrut(14));

        JButton ok = blueBtn("OK"); ok.addActionListener(e -> d.dispose());
        JPanel br = hrow(); br.add(ok); p.add(br);

        d.add(p); d.pack(); d.setLocationRelativeTo(this); d.setVisible(true);
    }

    // ── Image loading & preview ───────────────────────────────────────────────

    private void loadImageFromFile(String path) {
        setStatus("Loading: " + new File(path).getName() + " …");
        progressLabel.setText("  Loading…");
        new SwingWorker<ImagePlus, Void>() {
            protected ImagePlus doInBackground() { return IJ.openImage(path); }
            protected void done() {
                try {
                    ImagePlus imp = get();
                    if (imp != null) SwingUtilities.invokeLater(() -> {
                        populateFrom(imp); setStatus("Loaded: " + imp.getTitle());
                        progressLabel.setText("  Image loaded — ready to run.");
                    });
                    else { setStatus("Failed to load."); progressLabel.setText("  Load failed."); }
                } catch (Exception ex) { setStatus("Error: " + ex.getMessage()); }
            }
        }.execute();
    }

    private void refreshDropdown() {
        String sel = (String) cbOpenImages.getSelectedItem();
        cbOpenImages.removeAllItems(); cbOpenImages.addItem("-- select open image --");
        for (String t : WindowManager.getImageTitles()) cbOpenImages.addItem(t);
        if (sel != null) cbOpenImages.setSelectedItem(sel);
    }

    private void onImageSelected() {
        String title = (String) cbOpenImages.getSelectedItem();
        if (title == null || title.startsWith("--")) return;
        ImagePlus imp = WindowManager.getImage(title);
        if (imp != null) populateFrom(imp);
    }

    private void autoFill() {
        ImagePlus imp = WindowManager.getCurrentImage();
        if (imp == null) return;
        cbOpenImages.setSelectedItem(imp.getTitle()); populateFrom(imp);
    }

    private void populateFrom(ImagePlus imp) {
        currentImp = imp;
        FileInfo fi = imp.getOriginalFileInfo();
        if (fi != null && fi.fileName != null) inputMapPath = fi.directory + fi.fileName;
        importCalibration(imp);

        Calibration cal = imp.getCalibration();
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("Title : %s%n", imp.getTitle()));
        sb.append(String.format("Dims  : %d × %d × %d  (%d-bit)%n",
                imp.getWidth(), imp.getHeight(), imp.getNSlices(), imp.getBitDepth()));
        if (cal != null)
            sb.append(String.format("Cal   : %.4f × %.4f × %.4f  %s%n",
                    cal.pixelWidth, cal.pixelHeight, cal.pixelDepth, cal.getUnit()));
        if (fi != null && fi.fileName != null)
            sb.append(String.format("File  : %s%s", fi.directory, fi.fileName));
        taImageInfo.setText(sb.toString());

        int nz = Math.max(1, imp.getNSlices());
        sliceSlider.setMinimum(1); sliceSlider.setMaximum(nz);
        sliceSlider.setValue(Math.min(imp.getZ(), nz));
        updatePreview();
    }

    private void importCalibration(ImagePlus imp) {
        if (imp == null) return;
        Calibration cal = imp.getCalibration(); if (cal == null) return;
        double sc = unitScale(cal.getUnit());
        if (cal.pixelWidth  > 0) setSpinner(spVoxelX, cal.pixelWidth  * sc);
        if (cal.pixelHeight > 0) setSpinner(spVoxelY, cal.pixelHeight * sc);
        if (cal.pixelDepth  > 0) setSpinner(spVoxelZ, cal.pixelDepth  * sc);
    }

    private void updatePreview() {
        if (currentImp == null) return;
        int z = sliceSlider.getValue();
        sliceLabel.setText(String.format("  Slice: %d / %d  ", z, currentImp.getNSlices()));
        currentImp.setZ(z);
        ij.process.ImageProcessor ip = currentImp.getProcessor();
        if (ip == null) return;
        BufferedImage raw = renderGlasbey(ip);
        int pw = imgPreview.getParent() != null ? imgPreview.getParent().getWidth() : raw.getWidth();
        if (pw <= 0) pw = raw.getWidth();
        Image scaled = raw.getScaledInstance(pw, (int)(raw.getHeight()*((double)pw/raw.getWidth())), Image.SCALE_FAST);
        imgPreview.setIcon(new ImageIcon(scaled)); imgPreview.setText(null);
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

    // ── Run / Stop / Save ─────────────────────────────────────────────────────

    private void onRun() {
        if (!validateInputs()) return;
        savePrefs();

        String ts = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
        currentOutputDir = System.getProperty("java.io.tmpdir")
                + File.separator + "fiber_morph_" + ts;
        new File(currentOutputDir).mkdirs();

        runningLog.setText("[FM] Starting pipeline …\n[FM] Output: " + currentOutputDir + "\n");
        clearResultsUI();
        setStatus("Running Morphometry pipeline …");
        progressLabel.setText("  Running …");
        btnRun.setEnabled(false); btnStop.setEnabled(true); btnSave.setEnabled(false);

        Consumer<String> lineCb = line -> SwingUtilities.invokeLater(() -> {
            runningLog.append(line + "\n");
            runningLog.setCaretPosition(runningLog.getDocument().getLength());
        });
        Consumer<Boolean> doneCb = ok -> SwingUtilities.invokeLater(() -> {
            btnRun.setEnabled(true); btnStop.setEnabled(false); activeRunner = null;
            if (ok) {
                setStatus("Done! Results in the Results tab.");
                progressLabel.setText("  Completed successfully.");
                btnSave.setEnabled(true);
                loadResultsIntoUI();
                topTabs.setSelectedIndex(1);
            } else {
                setStatus("Pipeline failed — see Pipeline Log.");
                progressLabel.setText("  Failed. Check the log above.");
            }
        });

        activeRunner = new FiberMorphRunner(
                tfPythonExe.getText().trim(), inputMapPath, currentOutputDir,
                (double)spVoxelX.getValue(), (double)spVoxelY.getValue(), (double)spVoxelZ.getValue(),
                (double)spMinVolume.getValue(), (double)spMinLength.getValue(),
                cbSurfaceArea.isSelected(), cbCrossSection.isSelected(),
                cbSaveCL.isSelected(), cbSaveDMap.isSelected(),
                lineCb, doneCb);
        activeRunner.execute();
    }

    private void onStop() {
        if (activeRunner != null) { activeRunner.stopProcess(); activeRunner = null; }
        btnRun.setEnabled(true); btnStop.setEnabled(false);
        setStatus("Stopped."); progressLabel.setText("  Stopped by user.");
        runningLog.append("\n[FM] Pipeline stopped by user.\n");
    }

    private void onSave() {
        if (currentOutputDir.isEmpty()) return;
        JFileChooser fc = new JFileChooser(System.getProperty("user.home"));
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        fc.setDialogTitle("Save Results To Folder …");
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File dest = fc.getSelectedFile();
        try {
            copyDir(new File(currentOutputDir), dest);
            setStatus("Saved to: " + dest.getAbsolutePath());
            JOptionPane.showMessageDialog(this, "Results saved to:\n" + dest.getAbsolutePath(),
                    "Saved", JOptionPane.INFORMATION_MESSAGE);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "Save failed: " + ex.getMessage(),
                    "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    // ── Results loading ───────────────────────────────────────────────────────

    private void loadResultsIntoUI() {
        // Morphometry plots
        loadPlot("hist_diameter.png",                    "hist_diameter");
        loadPlot("hist_length.png",                      "hist_length");
        loadPlot("hist_aspect_ratio.png",                "hist_aspect_ratio");
        loadPlot("hist_tortuosity.png",                  "hist_tortuosity");
        loadPlot("hist_volume.png",                      "hist_volume");
        loadPlot("hist_cv_diameter.png",                 "hist_cv_diameter");
        loadPlot("hist_surface_area.png",                "hist_surface_area");
        loadPlot("hist_sphericity.png",                  "hist_sphericity");
        loadPlot("scatter_length_vs_diameter.png",       "scatter_length_vs_diameter");
        loadPlot("scatter_aspectratio_vs_tortuosity.png","scatter_aspectratio_vs_tortuosity");
        loadPlot("scatter_sa_vs_volume.png",             "scatter_sa_vs_volume");
        loadPlot("scatter_cv_vs_diameter.png",           "scatter_cv_vs_diameter");
        // Tables
        loadCsvIntoTable("fiber_morphometry.csv",  fiberTable);
        loadSummaryCsv("summary_statistics.csv");
        loadQCLog("quality_control_log.txt");
        resultTabs.setSelectedIndex(0);
    }

    private void loadPlot(String filename, String key) {
        File f = new File(currentOutputDir, filename); if (!f.exists()) return;
        try { BufferedImage img = ImageIO.read(f); if (img==null) return; rawImages.put(key,img); rescalePlot(key); }
        catch (IOException ignored) {}
    }

    private void loadCsvIntoTable(String filename, JTable table) {
        File f = new File(currentOutputDir, filename); if (!f.exists()) return;
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            String header = br.readLine(); if (header==null) return;
            DefaultTableModel model = (DefaultTableModel) table.getModel();
            model.setColumnIdentifiers(header.split(",")); model.setRowCount(0);
            String line;
            while ((line = br.readLine()) != null) model.addRow(line.split(",", -1));
        } catch (IOException ignored) {}
    }

    private void loadSummaryCsv(String filename) {
        File f = new File(currentOutputDir, filename); if (!f.exists()) return;
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            DefaultTableModel model = (DefaultTableModel) summaryTable.getModel();
            model.setColumnIdentifiers(new Object[]{"metric","mean","std","min","max","median"});
            model.setRowCount(0);
            br.readLine(); // header
            String line;
            while ((line = br.readLine()) != null) {
                String[] parts = line.split(",", -1);
                if (parts.length >= 6) model.addRow(parts);
            }
        } catch (IOException ignored) {}
    }

    private void loadQCLog(String filename) {
        File f = new File(currentOutputDir, filename); if (!f.exists()) return;
        try { qcArea.setText(new String(Files.readAllBytes(f.toPath()))); }
        catch (IOException ignored) {}
    }

    private void clearResultsUI() {
        rawImages.clear();
        for (JLabel lbl : imgLabels.values()) { lbl.setIcon(null); lbl.setText("Waiting for pipeline …"); }
        if (fiberTable   != null) ((DefaultTableModel)fiberTable.getModel()).setRowCount(0);
        if (summaryTable != null) ((DefaultTableModel)summaryTable.getModel()).setRowCount(0);
        if (qcArea != null) qcArea.setText("Waiting for pipeline …");
    }

    // ── Validation & prefs ────────────────────────────────────────────────────

    private boolean validateInputs() {
        if (tfPythonExe.getText().trim().isEmpty()) { err("Python executable path is required.\nClick 'Input Files & Python'."); return false; }
        if (inputMapPath.isEmpty() || !new File(inputMapPath).exists()) { err("No valid instance label map.\nClick 'Input Files & Python'."); return false; }
        String lc = inputMapPath.toLowerCase();
        if (!lc.endsWith(".tif") && !lc.endsWith(".tiff")) { err("Label map must be .tif / .tiff."); return false; }
        if ((double)spVoxelX.getValue()<=0||(double)spVoxelY.getValue()<=0||(double)spVoxelZ.getValue()<=0) {
            err("Voxel sizes must be > 0.\nClick 'Voxel Size & Calibration'."); return false;
        }
        return true;
    }

    private void err(String msg) { JOptionPane.showMessageDialog(this, msg, "Input Error", JOptionPane.ERROR_MESSAGE); }

    private void loadPrefs() {
        tfPythonExe.setText(FiberMorphPrefs.get(FiberMorphPrefs.KEY_PYTHON_EXE, FiberMorphPrefs.DEF_PYTHON_EXE));
        setSpinner(spVoxelX,    FiberMorphPrefs.getDouble(FiberMorphPrefs.KEY_VOXEL_X,    FiberMorphPrefs.DEF_VOXEL_X));
        setSpinner(spVoxelY,    FiberMorphPrefs.getDouble(FiberMorphPrefs.KEY_VOXEL_Y,    FiberMorphPrefs.DEF_VOXEL_Y));
        setSpinner(spVoxelZ,    FiberMorphPrefs.getDouble(FiberMorphPrefs.KEY_VOXEL_Z,    FiberMorphPrefs.DEF_VOXEL_Z));
        setSpinner(spMinVolume, FiberMorphPrefs.getDouble(FiberMorphPrefs.KEY_MIN_VOLUME, FiberMorphPrefs.DEF_MIN_VOLUME));
        setSpinner(spMinLength, FiberMorphPrefs.getDouble(FiberMorphPrefs.KEY_MIN_LENGTH, FiberMorphPrefs.DEF_MIN_LENGTH));
        cbSurfaceArea.setSelected(FiberMorphPrefs.getBoolean(FiberMorphPrefs.KEY_SURFACE_AREA,  FiberMorphPrefs.DEF_SURFACE_AREA));
        cbCrossSection.setSelected(FiberMorphPrefs.getBoolean(FiberMorphPrefs.KEY_CROSS_SECTION,FiberMorphPrefs.DEF_CROSS_SECTION));
        cbSaveCL.setSelected(FiberMorphPrefs.getBoolean(FiberMorphPrefs.KEY_SAVE_CL,            FiberMorphPrefs.DEF_SAVE_CL));
        cbSaveDMap.setSelected(FiberMorphPrefs.getBoolean(FiberMorphPrefs.KEY_SAVE_DMAP,        FiberMorphPrefs.DEF_SAVE_DMAP));
    }

    private void savePrefs() {
        FiberMorphPrefs.saveAll(
                tfPythonExe.getText().trim(),
                (double)spVoxelX.getValue(), (double)spVoxelY.getValue(), (double)spVoxelZ.getValue(),
                (double)spMinVolume.getValue(), (double)spMinLength.getValue(),
                cbSurfaceArea.isSelected(), cbCrossSection.isSelected(),
                cbSaveCL.isSelected(), cbSaveDMap.isSelected());
    }

    // ── Utilities ─────────────────────────────────────────────────────────────

    private void copyDir(File src, File dst) throws IOException {
        if (!dst.exists()) dst.mkdirs();
        for (File f : Objects.requireNonNull(src.listFiles())) {
            File d = new File(dst, f.getName());
            if (f.isDirectory()) copyDir(f, d);
            else Files.copy(f.toPath(), d.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private double unitScale(String unit) {
        if (unit == null) return 1.0;
        switch (unit.toLowerCase().replaceAll("[^a-z]","")) {
            case "mm": return 1000.0; case "cm": return 10000.0; case "nm": return 0.001;
            default:   return 1.0;
        }
    }

    private void setStatus(String msg) { if (statusBar != null) statusBar.setText(msg); }

    private void setSpinner(JSpinner sp, double v) {
        SpinnerNumberModel m = (SpinnerNumberModel) sp.getModel();
        if (m.getMinimum() instanceof Integer) sp.setValue((int)v); else sp.setValue(v);
    }

    // ── Widget factories ──────────────────────────────────────────────────────

    private JSpinner dblSpinner(double v, double mn, double mx, double step) {
        JSpinner s = new JSpinner(new SpinnerNumberModel(v, mn, mx, step));
        ((JSpinner.DefaultEditor) s.getEditor()).getTextField().setColumns(9); return s;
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
        b.setPreferredSize(new Dimension(220, 32));
    }

    private JButton navBtn(String text, Runnable action) {
        JButton b = new JButton("<html><center>" + text.replace("\n","<br>") + "</center></html>");
        b.setBackground(C_NAV_BG); b.setForeground(Color.WHITE);
        b.setOpaque(true); b.setBorderPainted(false); b.setFocusPainted(false);
        b.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
        b.setAlignmentX(Component.CENTER_ALIGNMENT);
        b.setMaximumSize(new Dimension(Integer.MAX_VALUE, 52));
        b.setPreferredSize(new Dimension(164, 52));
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
        JPanel r = new JPanel(new BorderLayout(8,0));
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
    private JDialog popup(String title) {
        JDialog d = new JDialog(this, title, true);
        d.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE); return d;
    }
    private JPanel infoBanner(String text) {
        JPanel b = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 2));
        b.setBackground(new Color(0xE3F2FD));
        b.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(C_SEC_BOR, 1),
                BorderFactory.createEmptyBorder(4, 8, 4, 8)));
        b.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel l = new JLabel(text); l.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));
        l.setForeground(new Color(0x0D47A1)); b.add(l); return b;
    }
    private JLabel pathLabel(String path) {
        JLabel l = new JLabel(path.isEmpty() ? "No file selected" : new File(path).getName());
        l.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10)); l.setForeground(new Color(0x444444)); return l;
    }
    private JTextArea infoArea() {
        JTextArea ta = new JTextArea(3, 0); ta.setEditable(false);
        ta.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));
        ta.setBackground(new Color(0xF5F5F5)); ta.setForeground(C_LBL);
        ta.setBorder(BorderFactory.createEmptyBorder(3, 6, 3, 6));
        ta.setText("No image selected."); return ta;
    }
    private void sep(JPanel p) {
        JSeparator s = new JSeparator(); s.setAlignmentX(Component.LEFT_ALIGNMENT); p.add(s);
    }
}
