package sc.fiji.rogueFiber;

import ij.IJ;
import ij.plugin.PlugIn;

import javax.swing.SwingUtilities;

/**
 * Main entry point for the CAPE-RFQ: Fiber Architecture Quantification Fiji plugin.
 * Dispatches to sub-commands based on the argument passed via plugins.config.
 */
public class RogueFiberClassifier implements PlugIn {

    @Override
    public void run(String arg) {
        IJ.log("[RogueFiber] run() called with arg: '" + arg + "'");
        if (arg == null) arg = "";
        switch (arg.trim().toLowerCase()) {
            case "about":
                showAbout();
                break;
            case "morph":
                showMorphDialog();
                break;
            default:
                showMainDialog();
                break;
        }
    }

    private void showMorphDialog() {
        IJ.log("[FiberMorph] Opening Fiber 3D Morphometry dialog...");
        try {
            SwingUtilities.invokeLater(() -> {
                try {
                    FiberMorphDialog dialog = new FiberMorphDialog();
                    dialog.setAlwaysOnTop(true);
                    dialog.setVisible(true);
                    dialog.setAlwaysOnTop(false);
                    dialog.toFront();
                    dialog.requestFocus();
                } catch (Throwable t) {
                    IJ.log("[FiberMorph] ERROR: " + t.getClass().getName() + ": " + t.getMessage());
                    IJ.handleException(t);
                }
            });
        } catch (Throwable t) {
            IJ.log("[FiberMorph] ERROR launching dialog: " + t.getMessage());
            IJ.handleException(t);
        }
    }

    private void showMainDialog() {
        IJ.log("[CAPE-RFQ] Opening CAPE-RFQ: Fiber Architecture Quantification dialog...");
        try {
            SwingUtilities.invokeLater(() -> {
                try {
                    FiberArchDialog dialog = new FiberArchDialog();
                    dialog.setAlwaysOnTop(true);
                    dialog.setVisible(true);
                    dialog.setAlwaysOnTop(false);
                    dialog.toFront();
                    dialog.requestFocus();
                } catch (Throwable t) {
                    IJ.log("[CAPE-RFQ] ERROR: " + t.getClass().getName() + ": " + t.getMessage());
                    IJ.handleException(t);
                }
            });
        } catch (Throwable t) {
            IJ.log("[CAPE-RFQ] ERROR launching dialog: " + t.getMessage());
            IJ.handleException(t);
        }
    }

    private void showAbout() {
        SwingUtilities.invokeLater(() -> {
            AboutDialog about = new AboutDialog();
            about.setAlwaysOnTop(true);
            about.setVisible(true);
            about.setAlwaysOnTop(false);
            about.toFront();
        });
    }
}
