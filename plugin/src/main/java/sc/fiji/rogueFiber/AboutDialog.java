package sc.fiji.rogueFiber;

import javax.swing.*;
import java.awt.*;

/**
 * About dialog for the CAPE-RFQ: Fiber Architecture Quantification plugin.
 */
public class AboutDialog extends JDialog {

    public AboutDialog() {
        super((Frame) null, "About — CAPE-RFQ: Fiber Architecture Quantification", true);
        buildUI();
        pack();
        setResizable(false);
        setLocationRelativeTo(null);
    }

    private void buildUI() {
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        JPanel content = new JPanel(new BorderLayout(10, 10));
        content.setBorder(BorderFactory.createEmptyBorder(18, 18, 14, 18));

        // Header row: icon + title
        JPanel header = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 0));
        JLabel iconLabel = new JLabel();
        iconLabel.setPreferredSize(new Dimension(48, 48));
        iconLabel.setBorder(BorderFactory.createLineBorder(new Color(0x00aa33), 2));
        iconLabel.setOpaque(true);
        iconLabel.setBackground(new Color(0x1e1e1e));
        JLabel rfLabel = new JLabel("<html><span style='color:#00aa33;font-size:18pt;'><b>RFC</b></span></html>");
        rfLabel.setPreferredSize(new Dimension(48, 48));
        rfLabel.setHorizontalAlignment(SwingConstants.CENTER);
        iconLabel.add(rfLabel);

        JPanel titlePanel = new JPanel(new GridLayout(2, 1, 0, 2));
        JLabel nameLabel = new JLabel("CAPE-RFQ: Fiber Architecture Quantification");
        nameLabel.setFont(nameLabel.getFont().deriveFont(Font.BOLD, 16f));
        JLabel versionLabel = new JLabel("Version 1.0.0");
        versionLabel.setForeground(Color.GRAY);
        titlePanel.add(nameLabel);
        titlePanel.add(versionLabel);

        header.add(iconLabel);
        header.add(titlePanel);
        content.add(header, BorderLayout.NORTH);

        // Body
        JTextArea body = new JTextArea();
        body.setEditable(false);
        body.setLineWrap(true);
        body.setWrapStyleWord(true);
        body.setBackground(UIManager.getColor("Panel.background"));
        body.setFont(UIManager.getFont("Label.font"));
        body.setColumns(48);
        body.setText(
                "Author:  Raj Kumar, Clemson University\n\n" +
                "Description:\n" +
                "This plugin quantifies fiber misalignment in micro-CT label maps using " +
                "PCA-based orientation tensors. Individual fiber label objects are extracted " +
                "from a 3D segmentation, their principal axes are computed, and the deviation " +
                "angle from the global preferred direction is classified against user-defined " +
                "threshold bins. Outputs include per-fiber CSV tables, summary metrics, and " +
                "publication-quality histograms.\n\n" +
                "GitHub / DOI:  https://github.com/placeholder/rogue-fiber-classifier\n\n" +
                "Citation:  Kumar R. et al. (2026) — placeholder DOI"
        );

        JScrollPane scrollBody = new JScrollPane(body);
        scrollBody.setBorder(BorderFactory.createEtchedBorder());
        scrollBody.setPreferredSize(new Dimension(440, 240));
        content.add(scrollBody, BorderLayout.CENTER);

        // Close button
        JButton btnClose = new JButton("Close");
        btnClose.addActionListener(e -> dispose());
        JPanel btnRow = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        btnRow.add(btnClose);
        content.add(btnRow, BorderLayout.SOUTH);

        add(content);
    }
}
