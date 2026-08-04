package sc.fiji.rogueFiber;

import ij.IJ;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.*;
import java.nio.charset.StandardCharsets;

/**
 * Floating log window that streams Python process output in real time.
 * Dark terminal look: #1e1e1e background, #00cc44 text.
 */
public class LogPanel extends JFrame {

    private static final Color BG    = new Color(0x1e1e1e);
    private static final Color FG    = new Color(0x00cc44);
    private static final Color GREEN = new Color(0x00aa33);

    private final JTextArea   textArea;
    private final JProgressBar progressBar;
    private final JLabel      statusLabel;
    private final JButton     btnStop;
    private final PythonRunner runner;

    public LogPanel(PythonRunner runner) {
        super("Rogue Fiber — Pipeline Log");
        this.runner = runner;
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) {
                if (runner != null) runner.stopProcess();
                dispose();
            }
        });

        textArea = new JTextArea();
        textArea.setEditable(false);
        textArea.setBackground(BG);
        textArea.setForeground(FG);
        textArea.setCaretColor(FG);
        textArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));

        JScrollPane scroll = new JScrollPane(textArea);
        scroll.setBackground(BG);
        scroll.getViewport().setBackground(BG);
        scroll.setPreferredSize(new Dimension(760, 420));

        progressBar = new JProgressBar();
        progressBar.setIndeterminate(true);
        progressBar.setString("Running...");
        progressBar.setStringPainted(true);

        statusLabel = new JLabel("Running...");
        statusLabel.setFont(statusLabel.getFont().deriveFont(Font.BOLD));

        btnStop = new JButton("Stop Process");
        JButton btnClear   = new JButton("Clear");
        JButton btnSaveLog = new JButton("Save Log");

        btnStop.addActionListener(e -> {
            if (runner != null) runner.stopProcess();
            btnStop.setEnabled(false);
        });
        btnClear.addActionListener(e -> textArea.setText(""));
        btnSaveLog.addActionListener(e -> saveLog());

        JPanel bottomPanel = new JPanel(new BorderLayout(6, 4));
        bottomPanel.setBorder(BorderFactory.createEmptyBorder(4, 6, 6, 6));

        JPanel btnPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        btnPanel.add(btnStop);
        btnPanel.add(btnClear);
        btnPanel.add(btnSaveLog);

        JPanel statusRow = new JPanel(new BorderLayout(6, 0));
        statusRow.add(statusLabel, BorderLayout.WEST);

        bottomPanel.add(progressBar, BorderLayout.CENTER);
        bottomPanel.add(statusRow,   BorderLayout.NORTH);
        bottomPanel.add(btnPanel,    BorderLayout.SOUTH);

        getContentPane().setLayout(new BorderLayout());
        getContentPane().add(scroll,      BorderLayout.CENTER);
        getContentPane().add(bottomPanel, BorderLayout.SOUTH);

        pack();
        setLocationRelativeTo(null);
    }

    public void appendLine(String line) {
        SwingUtilities.invokeLater(() -> {
            textArea.append(line + "\n");
            textArea.setCaretPosition(textArea.getDocument().getLength());
        });
    }

    public void onComplete(boolean success) {
        SwingUtilities.invokeLater(() -> {
            progressBar.setIndeterminate(false);
            progressBar.setValue(100);
            if (success) {
                progressBar.setForeground(GREEN);
                progressBar.setString("Complete");
                statusLabel.setText("Complete");
                statusLabel.setForeground(GREEN);
                IJ.beep();
            } else {
                progressBar.setForeground(Color.RED);
                progressBar.setString("Failed");
                statusLabel.setText("Failed");
                statusLabel.setForeground(Color.RED);
            }
            btnStop.setEnabled(false);
        });
    }

    private void saveLog() {
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle("Save Log As...");
        fc.setFileFilter(new FileNameExtensionFilter("Text files", "txt"));
        fc.setSelectedFile(new File("rogue_fiber_log.txt"));
        if (fc.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
            File f = fc.getSelectedFile();
            try (Writer w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8)) {
                w.write(textArea.getText());
            } catch (IOException ex) {
                JOptionPane.showMessageDialog(this,
                        "Could not save log:\n" + ex.getMessage(),
                        "Error", JOptionPane.ERROR_MESSAGE);
            }
        }
    }
}
