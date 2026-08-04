package sc.fiji.rogueFiber;

import ij.Prefs;

/**
 * Persists Centerline Comparator settings under the "RogueFiber.cl.*" prefix,
 * keeping them namespaced away from the existing RogueFiberPrefs keys.
 */
public class CenterlinePrefs {

    private static final String P = "RogueFiber.cl.";

    public static final String KEY_PYTHON_EXE    = P + "pythonExe";
    public static final String KEY_RAW_MASK      = P + "rawMaskPath";
    public static final String KEY_INSTANCE_MAP  = P + "instanceMapPath";
    public static final String KEY_OUTPUT_DIR    = P + "outputDir";
    public static final String KEY_VOXEL_X       = P + "voxelX";
    public static final String KEY_VOXEL_Y       = P + "voxelY";
    public static final String KEY_VOXEL_Z       = P + "voxelZ";
    public static final String KEY_TOLERANCE_UM  = P + "toleranceUm";
    public static final String KEY_TOL_IN_VOXELS = P + "toleranceInVoxels";
    public static final String KEY_MIN_BRANCH    = P + "minBranchLength";
    public static final String KEY_DO_OVERLAYS   = P + "doOverlays";
    public static final String KEY_DO_TABLES     = P + "doTables";
    public static final String KEY_DO_COMP_MAPS  = P + "doCompMaps";
    public static final String KEY_DO_CSV        = P + "doCsv";

    public static final String  DEF_PYTHON_EXE    = "python";
    public static final double  DEF_VOXEL_X       = 1.895;
    public static final double  DEF_VOXEL_Y       = 1.895;
    public static final double  DEF_VOXEL_Z       = 1.895;
    public static final double  DEF_TOLERANCE_UM  = 5.0;
    public static final boolean DEF_TOL_IN_VOXELS = false;
    public static final double  DEF_MIN_BRANCH    = 0.0;
    public static final boolean DEF_DO_OVERLAYS   = true;
    public static final boolean DEF_DO_TABLES     = true;
    public static final boolean DEF_DO_COMP_MAPS  = true;
    public static final boolean DEF_DO_CSV        = true;

    public static String  get(String key, String def)       { return Prefs.get(key, def); }
    public static double  getDouble(String key, double def) { return Prefs.get(key, def); }
    public static boolean getBoolean(String key, boolean def){ return Prefs.get(key, def); }

    public static void saveAll(
            String pythonExe, String rawMask, String instanceMap, String outputDir,
            double voxelX, double voxelY, double voxelZ,
            double toleranceUm, boolean tolInVoxels, double minBranch,
            boolean doOverlays, boolean doTables, boolean doCompMaps, boolean doCsv) {
        Prefs.set(KEY_PYTHON_EXE,    pythonExe);
        Prefs.set(KEY_RAW_MASK,      rawMask);
        Prefs.set(KEY_INSTANCE_MAP,  instanceMap);
        Prefs.set(KEY_OUTPUT_DIR,    outputDir);
        Prefs.set(KEY_VOXEL_X,       voxelX);
        Prefs.set(KEY_VOXEL_Y,       voxelY);
        Prefs.set(KEY_VOXEL_Z,       voxelZ);
        Prefs.set(KEY_TOLERANCE_UM,  toleranceUm);
        Prefs.set(KEY_TOL_IN_VOXELS, tolInVoxels);
        Prefs.set(KEY_MIN_BRANCH,    minBranch);
        Prefs.set(KEY_DO_OVERLAYS,   doOverlays);
        Prefs.set(KEY_DO_TABLES,     doTables);
        Prefs.set(KEY_DO_COMP_MAPS,  doCompMaps);
        Prefs.set(KEY_DO_CSV,        doCsv);
        Prefs.savePreferences();
    }
}
