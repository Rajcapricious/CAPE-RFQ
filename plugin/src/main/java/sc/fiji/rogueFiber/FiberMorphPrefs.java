package sc.fiji.rogueFiber;

import ij.Prefs;

/**
 * Persistent preferences for the Fiber 3D Morphometry plugin.
 * Keys are namespaced under "RogueFiber.fm.*" to avoid collision.
 */
public class FiberMorphPrefs {

    static final String KEY_PYTHON_EXE      = "RogueFiber.fm.pythonExe";
    static final String KEY_VOXEL_X         = "RogueFiber.fm.voxelX";
    static final String KEY_VOXEL_Y         = "RogueFiber.fm.voxelY";
    static final String KEY_VOXEL_Z         = "RogueFiber.fm.voxelZ";
    static final String KEY_MIN_VOLUME      = "RogueFiber.fm.minVolume";
    static final String KEY_MIN_LENGTH      = "RogueFiber.fm.minLength";
    static final String KEY_SURFACE_AREA    = "RogueFiber.fm.surfaceArea";
    static final String KEY_CROSS_SECTION   = "RogueFiber.fm.crossSection";
    static final String KEY_SAVE_CL         = "RogueFiber.fm.saveCenterlinePoints";
    static final String KEY_SAVE_DMAP       = "RogueFiber.fm.saveDiameterMap";
    static final String KEY_OUTPUT_DIR      = "RogueFiber.fm.outputDir";

    static final String  DEF_PYTHON_EXE     = "python";
    static final double  DEF_VOXEL_X        = 1.895;
    static final double  DEF_VOXEL_Y        = 1.895;
    static final double  DEF_VOXEL_Z        = 1.895;
    static final double  DEF_MIN_VOLUME     = 0.0;
    static final double  DEF_MIN_LENGTH     = 0.0;
    static final boolean DEF_SURFACE_AREA   = true;
    static final boolean DEF_CROSS_SECTION  = false;
    static final boolean DEF_SAVE_CL        = true;
    static final boolean DEF_SAVE_DMAP      = false;

    static String  get(String key, String def)         { return Prefs.get(key, def); }
    static double  getDouble(String key, double def)   { return Prefs.get(key, def); }
    static boolean getBoolean(String key, boolean def) { return Prefs.get(key, def); }

    static void saveAll(
            String pythonExe,
            double voxelX, double voxelY, double voxelZ,
            double minVolume, double minLength,
            boolean surfaceArea, boolean crossSection,
            boolean saveCL, boolean saveDMap) {
        Prefs.set(KEY_PYTHON_EXE,   pythonExe);
        Prefs.set(KEY_VOXEL_X,      voxelX);
        Prefs.set(KEY_VOXEL_Y,      voxelY);
        Prefs.set(KEY_VOXEL_Z,      voxelZ);
        Prefs.set(KEY_MIN_VOLUME,   minVolume);
        Prefs.set(KEY_MIN_LENGTH,   minLength);
        Prefs.set(KEY_SURFACE_AREA, surfaceArea);
        Prefs.set(KEY_CROSS_SECTION,crossSection);
        Prefs.set(KEY_SAVE_CL,      saveCL);
        Prefs.set(KEY_SAVE_DMAP,    saveDMap);
        Prefs.savePreferences();
    }
}
