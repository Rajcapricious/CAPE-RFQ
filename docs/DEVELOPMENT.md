# Fiji Plugin Development Guide
## From Zero to Deployed — Complete Reference
**Rogue Fiber Quantification | Clemson University | Raj Kumar**

---

## 1. What This Guide Covers

Everything needed to build, modify, and redeploy this Fiji plugin (or any new plugin with the same structure) on a Windows machine — even after a long gap.

---

## 2. Prerequisites

### 2.1 Software to Install

| Tool | Version Used | Where |
|------|-------------|--------|
| Java JDK | 8 (1.8) | https://adoptium.net — download "Temurin 8 LTS" |
| Apache Maven | 3.9.x | https://maven.apache.org/download.cgi |
| Fiji (ImageJ2) | Latest | https://fiji.sc |
| Python | 3.9+ | https://python.org |
| VS Code or IntelliJ IDEA | Any | Optional IDE |

### 2.2 Java JDK — Verify Install
```powershell
java -version        # should print: openjdk version "1.8.x"
javac -version       # should print: javac 1.8.x
```

### 2.3 Maven — Verify Install
```powershell
# Maven was installed at:
C:\Program Files\apache-maven-3.9.15\bin\mvn.cmd

# Test:
& "C:\Program Files\apache-maven-3.9.15\bin\mvn.cmd" -version
# Should print: Apache Maven 3.9.x
```

### 2.4 Python Packages
```bash
pip install numpy pandas tifffile matplotlib
```

### 2.5 Fiji Install Location
```
C:\Fiji\          <-- actual Fiji root
C:\Fiji\plugins\  <-- where .jar files are deployed
C:\Fiji\luts\     <-- where LUT files live (e.g. Glasbey_on_dark.lut)
```

---

## 3. Project Structure

```
rogue-fiber-classifier/
├── pom.xml                                  # Maven build config (THE key file)
├── PLUGIN_DEVELOPMENT_GUIDE.md             # This file
│
├── src/
│   └── main/
│       ├── java/
│       │   └── sc/fiji/rogueFiber/
│       │       ├── RogueFiberClassifier.java   # Plugin entry point (implements PlugIn)
│       │       ├── RogueFiberDialog.java        # Main GUI window (JFrame)
│       │       ├── PythonRunner.java            # Background Python process (SwingWorker)
│       │       ├── RogueFiberPrefs.java         # Persistent settings (IJ.Prefs)
│       │       ├── ResultsLoader.java           # Loads CSV/PNG results into UI
│       │       └── AboutDialog.java             # About dialog
│       │
│       └── resources/
│           ├── plugins.config                   # Registers menu entry in Fiji
│           └── sc/fiji/rogueFiber/
│               ├── fiber_analysis_pipeline.py   # Bundled Python script (patched at runtime)
│               └── clemson_logo.png             # (optional) Logo displayed in bottom bar
│
└── target/
    └── Rogue_Fiber_Classifier-1.0.0.jar        # Built plugin — copy this to Fiji/plugins/
```

---

## 4. The pom.xml — Key Settings

```xml
<parent>
    <groupId>org.scijava</groupId>
    <artifactId>pom-scijava</artifactId>
    <version>37.0.0</version>   <!-- SciJava parent POM — handles all Fiji deps -->
</parent>

<groupId>sc.fiji</groupId>
<artifactId>Rogue_Fiber_Classifier</artifactId>
<version>1.0.0</version>
<packaging>jar</packaging>
```

The `pom-scijava` parent automatically provides:
- `ij` (ImageJ1) dependency
- `imagej` (ImageJ2) dependency  
- `scijava-common` dependency
- Java 8 compiler settings
- Reproducible build enforcement

**You do NOT need to declare `<dependencies>` for ImageJ/Fiji APIs** — the parent POM injects them all.

To add a third-party dependency (e.g., Apache Commons):
```xml
<dependencies>
    <dependency>
        <groupId>commons-io</groupId>
        <artifactId>commons-io</artifactId>
        <version>2.13.0</version>
    </dependency>
</dependencies>
```

---

## 5. The plugins.config — Menu Registration

**File:** `src/main/resources/plugins.config`

```
Plugins, "Rogue Fiber Quantification", sc.fiji.rogueFiber.RogueFiberClassifier("run")
```

**Format:** `Menu>Submenu, "Display Name", FullyQualifiedClass("arg")`

| Example | Result |
|---------|--------|
| `Plugins, "My Tool"` | Plugins > My Tool |
| `Plugins>Analysis, "My Tool"` | Plugins > Analysis > My Tool |
| `Analyze>Tools, "My Tool"` | Analyze > Tools > My Tool |

The string in parentheses `("run")` is passed to `PlugIn.run(String arg)`.  
To add multiple menu entries pointing to different sub-functions:
```
Plugins, "Rogue Fiber Quantification", sc.fiji.rogueFiber.RogueFiberClassifier("run")
Plugins, "Rogue Fiber - About",        sc.fiji.rogueFiber.RogueFiberClassifier("about")
```

---

## 6. The Plugin Entry Point

**File:** `RogueFiberClassifier.java`

```java
public class RogueFiberClassifier implements PlugIn {
    @Override
    public void run(String arg) {
        switch (arg.trim().toLowerCase()) {
            case "run":   showRunDialog(); break;
            case "about": showAbout();     break;
            default:      showRunDialog(); break;
        }
    }

    private void showRunDialog() {
        SwingUtilities.invokeLater(() -> {
            RogueFiberDialog dialog = new RogueFiberDialog();
            dialog.setAlwaysOnTop(true);
            dialog.setVisible(true);
            dialog.setAlwaysOnTop(false);
            dialog.toFront();
        });
    }
}
```

**Key rules:**
- Must implement `ij.plugin.PlugIn`
- Must override `run(String arg)`
- ALL Swing UI must be created on the Event Dispatch Thread — always wrap in `SwingUtilities.invokeLater()`
- Multiple calls = multiple independent windows (each `new RogueFiberDialog()` is a separate JFrame)

---

## 7. The GUI Window

**File:** `RogueFiberDialog.java`

Extends `JFrame` (not `JDialog`) so the OS shows native min/max/close buttons.

### 7.1 Layout Overview
```
JFrame
├── NORTH:  buildHeader()     — orange Clemson header with title
├── CENTER: buildMainTabs()   — JTabbedPane with Analysis + Results tabs
│   ├── Analysis tab
│   │   ├── CENTER: JSplitPane
│   │   │   ├── LEFT:  buildSidebar()      — 4 nav buttons (open settings popups)
│   │   │   └── RIGHT: buildPreviewPanel() — Glasbey image + Z-slider
│   │   └── SOUTH: buildRunLogPanel()      — pipeline log strip
│   └── Results tab
│       └── JTabbedPane (5 sub-tabs): Histogram | CDF | Bar Chart | Data Table | Statistics
└── SOUTH: buildBottomBar()  — Clemson logo + status + Run/Stop/Save buttons
```

### 7.2 Settings Popups (nav buttons)
Each nav button opens a modal `JDialog` for that settings group:
- **Input-Instance level map** — file browse / open Fiji image / Python exe
- **Image Parameters** — voxel sizes X/Y/Z, hist bins, plot DPI
- **Filtering** — min voxels, min anisotropy, weight mode
- **Classification Threshold** — list of angle thresholds in degrees

### 7.3 Color Scheme (Clemson Brand)
```java
Color ORANGE  = new Color(0xF56600);  // Clemson Orange — header, bottom bar, active sub-tab
Color PURPLE  = new Color(0x522D80);  // Clemson Purple — nav buttons, sidebar, active main tab
```

### 7.4 Glasbey Preview
For instance label maps (uint16), each slice is rendered by mapping each pixel's label ID to a distinct color using the Glasbey-on-dark palette. The plugin loads the LUT from `C:\Fiji\luts\Glasbey_on_dark.lut` if present; otherwise generates an equivalent golden-ratio hue sequence.

---

## 8. Background Python Execution

**File:** `PythonRunner.java`

Extends `SwingWorker<Integer, String>` to run Python off the EDT.

### 8.1 How It Works
1. Reads the bundled `fiber_analysis_pipeline.py` from the JAR via `getResourceAsStream()`
2. Patches all parameter lines (INPUT_LABELMAP, VOXEL_SIZE_X, etc.) using regex
3. Writes the patched script to a temp file in `java.io.tmpdir`
4. Launches via `ProcessBuilder(pythonExe, scriptPath)`
5. Streams stdout line-by-line back to the GUI via `publish()` / `Consumer<String>` callback
6. On finish calls `Consumer<Boolean>` done callback (true = exit 0)

### 8.2 Constructor Signature
```java
new PythonRunner(
    pythonExe,    // String  — path to python.exe or "python"
    inputMap,     // String  — path to .tif label map
    outputDir,    // String  — where to write results
    voxelX/Y/Z,   // double  — µm per voxel
    minVoxels,    // int
    minAniso,     // Double  — null to disable
    weightMode,   // String  — "length" | "voxels" | "none"
    thresholds,   // List<Double>
    histBins,     // int
    plotDpi,      // int
    lineCallback, // Consumer<String>  — called per stdout line
    doneCallback  // Consumer<Boolean> — called when process exits
)
```

### 8.3 Unicode Safety (Windows)
The ProcessBuilder sets:
```java
pb.environment().put("PYTHONIOENCODING", "utf-8");
pb.environment().put("PYTHONUTF8", "1");
```
And the Python script reconfigures stdout:
```python
if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8', errors='replace')
```
This prevents `UnicodeEncodeError` on Windows cp1252 consoles.

---

## 9. The Python Pipeline

**File:** `src/main/resources/sc/fiji/rogueFiber/fiber_analysis_pipeline.py`

Bundled inside the JAR. At runtime, Java extracts it, patches the parameter block, and runs it.

### 9.1 Parameter Block (patched at runtime)
```python
INPUT_LABELMAP       = r""       # patched to actual file path
OUTPUT_DIR           = r""       # patched to temp dir
VOXEL_SIZE_X         = 1.895
VOXEL_SIZE_Y         = 1.895
VOXEL_SIZE_Z         = 1.895
MIN_VOXELS_PER_FIBER = 50
MIN_ANISOTROPY_L1_L2 = 2.0
WEIGHT_MODE          = "length"
THRESHOLDS_DEG       = [5, 10, 15, 20]
HIST_BINS            = 60
PLOT_DPI             = 250
```

### 9.2 Pipeline Steps
1. Load uint16 TIFF stack with `tifffile.imread()`
2. For each fiber label: extract voxel coords → PCA → orientation axis + length
3. Filter by min_voxels and min_anisotropy (L1/L2 eigenvalue ratio)
4. Compute global orientation tensor (weighted sum of outer products)
5. Compute misalignment angle between each fiber axis and the global direction
6. Output:
   - `per_fiber_orientation_misalignment.csv`
   - `summary_alignment_metrics.csv`
   - `misalignment_histogram.png`
   - `cumulative_misalignment_distribution.png`
   - `threshold_alignment_summary.png`

### 9.3 Adding a New Output
1. Edit `fiber_analysis_pipeline.py` — add computation and save step
2. In `RogueFiberDialog.java` → `loadResultsIntoUI()` — load and display the new file
3. Add a new sub-tab in `buildResultsTab()` if it's a new plot

---

## 10. Persistent Settings

**File:** `RogueFiberPrefs.java`

Uses `ij.Prefs` to save/restore all settings between Fiji sessions:
```java
// Save
IJ.Prefs.set("rogueFiber.pythonExe", value);

// Load
String v = IJ.Prefs.get("rogueFiber.pythonExe", defaultValue);
```
Settings are stored in `~/.imagej/IJ_Prefs.txt` on Windows.

---

## 11. Build Commands

### 11.1 Standard Build
```powershell
$mvn  = "C:\Program Files\apache-maven-3.9.15\bin\mvn.cmd"
$proj = "C:\Users\rkumar3\OneDrive - Clemson University\Desktop\CT_and_Segmentation\Ben_stacks\CCF (T4) CT Tiff Stacks\90 Degree CCF Center ROI T4 (0)\Python_code\Seg_to_mesh\working_code\rogue-fiber-classifier"

& $mvn -f "$proj\pom.xml" clean package
```

### 11.2 Build + Deploy (one-liner)
```powershell
$mvn  = "C:\Program Files\apache-maven-3.9.15\bin\mvn.cmd"
$proj = "C:\Users\rkumar3\OneDrive - Clemson University\Desktop\CT_and_Segmentation\Ben_stacks\CCF (T4) CT Tiff Stacks\90 Degree CCF Center ROI T4 (0)\Python_code\Seg_to_mesh\working_code\rogue-fiber-classifier"

& $mvn -f "$proj\pom.xml" clean package -q
Copy-Item "$proj\target\Rogue_Fiber_Classifier-1.0.0.jar" "C:\Fiji\plugins\" -Force
```

### 11.3 Verify Deployment
```powershell
Get-Item "C:\Fiji\plugins\Rogue_Fiber_Classifier-1.0.0.jar" | Select Name, LastWriteTime
```

### 11.4 Test in Fiji
1. Restart Fiji completely (not just the plugin)
2. Plugins > Rogue Fiber Quantification
3. Check Fiji's Log window (`Window > Log`) for any error messages

---

## 12. Creating a Brand-New Plugin from Scratch

### Step 1 — Create folder structure
```powershell
mkdir MyPlugin\src\main\java\sc\fiji\myPlugin
mkdir MyPlugin\src\main\resources\sc\fiji\myPlugin
mkdir MyPlugin\src\main\resources
```

### Step 2 — Create pom.xml
Copy the `pom.xml` from this project and change:
```xml
<artifactId>MyPlugin</artifactId>
<version>1.0.0</version>
<name>My Plugin</name>
<groupId>sc.fiji</groupId>
```

### Step 3 — Create plugins.config
```
Plugins, "My Plugin Name", sc.fiji.myPlugin.MyPluginEntry("run")
```

### Step 4 — Create the entry class
```java
package sc.fiji.myPlugin;
import ij.IJ;
import ij.plugin.PlugIn;
import javax.swing.SwingUtilities;

public class MyPluginEntry implements PlugIn {
    @Override
    public void run(String arg) {
        SwingUtilities.invokeLater(() -> {
            MyDialog dlg = new MyDialog();
            dlg.setVisible(true);
        });
    }
}
```

### Step 5 — Create the GUI class
```java
package sc.fiji.myPlugin;
import javax.swing.*;
import java.awt.*;

public class MyDialog extends JFrame {
    public MyDialog() {
        super("My Plugin");
        setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        setLayout(new BorderLayout());
        add(new JLabel("Hello from My Plugin!", SwingConstants.CENTER), BorderLayout.CENTER);
        setSize(400, 300);
        setLocationRelativeTo(null);
    }
}
```

### Step 6 — Build and deploy
```powershell
& "C:\Program Files\apache-maven-3.9.15\bin\mvn.cmd" -f "path\to\MyPlugin\pom.xml" clean package -q
Copy-Item "path\to\MyPlugin\target\MyPlugin-1.0.0.jar" "C:\Fiji\plugins\" -Force
```

---

## 13. Common Errors and Fixes

| Error | Cause | Fix |
|-------|-------|-----|
| `cannot find symbol: class ImageProcessor` | Used `java.awt.image.ImageProcessor` | Use `ij.process.ImageProcessor` |
| `String.repeat()` compile error | Java 11+ method, project uses Java 8 | Use `"======"` literal or `StringUtils.repeat()` |
| Plugin not showing in menu after deploy | Old JAR cached, or wrong Fiji dir | Restart Fiji; verify path is `C:\Fiji\plugins\` not `C:\Users\...\Fiji\plugins\` |
| `UnicodeEncodeError` from Python on Windows | cp1252 console can't handle UTF-8 chars | Set `PYTHONIOENCODING=utf-8` in ProcessBuilder; add `sys.stdout.reconfigure()` in Python |
| Dialog opens behind Fiji window | Focus issue | Call `setAlwaysOnTop(true)` then `setAlwaysOnTop(false)` after `setVisible(true)` |
| `BUILD FAILURE: RequireReproducibleBuilds` | Snapshot dependency | Ensure all versions in pom.xml are release versions, not `-SNAPSHOT` |
| Python script not found in JAR | Wrong resource path | File must be at `src/main/resources/sc/fiji/rogueFiber/filename.py`; load with `getClass().getResourceAsStream("filename.py")` |

---

## 14. Adding a Clemson Logo Image

1. Save the Clemson paw logo as `clemson_logo.png`
2. Copy to: `src/main/resources/sc/fiji/rogueFiber/clemson_logo.png`
3. Rebuild and redeploy — the code in `buildClemsonLogo()` auto-detects and loads it at 44px height
4. If the file is absent, a styled text fallback ("CLEMSON UNIVERSITY") is shown instead

---

## 15. File Locations — Quick Reference

```
Plugin source:    rogue-fiber-classifier\src\main\java\sc\fiji\rogueFiber\
Resources:        rogue-fiber-classifier\src\main\resources\sc\fiji\rogueFiber\
Built JAR:        rogue-fiber-classifier\target\Rogue_Fiber_Classifier-1.0.0.jar
Deployed to:      C:\Fiji\plugins\Rogue_Fiber_Classifier-1.0.0.jar
Fiji executable:  C:\Fiji\ImageJ-win64.exe
Maven:            C:\Program Files\apache-maven-3.9.15\bin\mvn.cmd
User prefs:       C:\Users\rkumar3\.imagej\IJ_Prefs.txt
```

---

*Last updated: 2026-05-17 | Raj Kumar | Clemson University*
