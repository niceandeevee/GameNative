package com.winlator.core;

import android.content.Context;
import android.util.Log;

import com.winlator.container.Container;
import com.winlator.core.envvars.EnvVars;
import com.winlator.xenvironment.ImageFs;

import java.io.File;

public class DXVKHelper {
    private static final String TAG = "DXVKHelper";
    /** A method: DefaultVersion.DXVK is set at app start, possibly after this class is loaded. */
    public static String defaultConfig() {
        return "version="+DefaultVersion.DXVK+",framerate=0,maxDeviceMemory=0";
    }

    public static KeyValueSet parseConfig(Object config) {
        String data = config != null && !config.toString().isEmpty() ? config.toString() : defaultConfig();
        return new KeyValueSet(data);
    }

    public static void setEnvVars(Context context, KeyValueSet config, EnvVars envVars) {
        ImageFs imageFs = ImageFs.find(context);
        // DXVK opens this through Wine like DXVK_CONFIG_FILE below: a bare "/data/..." is read against the
        // current drive (C:\data\data\...), which doesn't exist, and DXVK only creates the last directory,
        // so the state cache (which gplasync's DXVK_GPLASYNCCACHE also lives in) was never written and every
        // launch rebuilt its pipelines. Pass it as a Wine path (see toWinePath) and make sure it exists.
        File stateCacheDir = new File(imageFs.cache_path);
        if (!stateCacheDir.isDirectory() && !stateCacheDir.mkdirs()) Log.w(TAG, "Could not create " + stateCacheDir);
        envVars.put("DXVK_STATE_CACHE_PATH", toWinePath(imageFs.getRootDir(), stateCacheDir));
        envVars.put("DXVK_LOG_LEVEL", "none");

        File dxvkConfigFile = new File(imageFs.config_path+"/dxvk.conf");

        // DXVK_CONFIG is split on ';' by DXVK and read raw from the environment (execve, no shell),
        // so entries must be ';'-separated with no surrounding quotes. The old "\"...\n...\"" form
        // made DXVK see a key starting with '"' and silently drop every option.
        StringBuilder content = new StringBuilder();
        // Keep any DXVK_CONFIG the user set in the container env vars instead of overwriting it.
        String userConfig = envVars.get("DXVK_CONFIG").trim();
        if (userConfig.length() >= 2 && userConfig.startsWith("\"") && userConfig.endsWith("\""))
            userConfig = userConfig.substring(1, userConfig.length() - 1);
        for (String option : userConfig.split("[;\n]")) {
            if (!option.trim().isEmpty()) appendOption(content, option.trim());
        }
        // DXVK spawns one shader-compiler thread per core by default; leave two cores for the game's
        // render/main threads and the emulator so compile bursts don't stall frames.
        if (!userConfig.contains("numCompilerThreads"))
            appendOption(content, "dxvk.numCompilerThreads = " + defaultCompilerThreads(Runtime.getRuntime().availableProcessors()));
        String maxDeviceMemory = config.get("maxDeviceMemory");
        // The default only keeps games from filling the phone's memory, so a lower limit that DXVK has for a game holds:
        // d3d9.maxAvailableMemory is 4096 in DXVK itself, and options in the file can be set per program.
        boolean defaultMemory = Container.DEFAULT_VIDEO_MEMORY.equals(maxDeviceMemory);
        if (isOn(maxDeviceMemory) && !defaultMemory) {
            appendOption(content, "dxgi.maxDeviceMemory = " + maxDeviceMemory);
            appendOption(content, "dxgi.maxSharedMemory = " + maxDeviceMemory);
            // dxgi.* only covers D3D10/11; D3D9 titles read their reported VRAM from this one.
            appendOption(content, "d3d9.maxAvailableMemory = " + maxDeviceMemory);
        }

        String maxFeatureLevel = config.get("maxFeatureLevel");
        if (!maxFeatureLevel.isEmpty() && !maxFeatureLevel.equals("0")) {
            appendOption(content, "d3d11.maxFeatureLevel = " + maxFeatureLevel);
            envVars.put("DXVK_FEATURE_LEVEL", maxFeatureLevel);
        }

        String framerate = config.get("framerate");
        if (!framerate.isEmpty() && !framerate.equals("0")) {
            envVars.put("DXVK_FRAME_RATE", framerate);
        }
        String customDevice = config.get("customDevice");
        String[] parts = customDevice.split(":", 3);
        if (parts.length == 3) {
            String desc = parts[2].replace("\"", "").replace(";", "");
            appendOption(content, "dxgi.customDeviceId = " + parts[0]);
            appendOption(content, "dxgi.customVendorId = " + parts[1]);
            appendOption(content, "d3d9.customDeviceId = " + parts[0]);
            appendOption(content, "d3d9.customVendorId = " + parts[1]);
            appendOption(content, "dxgi.customDeviceDesc = \"" + desc + "\"");
            appendOption(content, "d3d9.customDeviceDesc = \"" + desc + "\"");
        }
        if (config.getBoolean("constantBufferRangeCheck")) {
            appendOption(content, "d3d11.constantBufferRangeCheck = True");
        }

        // What the loaded DXVK supports decides async: a config from the server or an import keeps the keys of the
        // DXVK it was recorded with.
        String version = config.get("version").toLowerCase(java.util.Locale.ROOT);
        boolean gameNative = java.util.regex.Pattern.compile("-gn\\d+(-|$)").matcher(version).find();
        boolean async = version.isEmpty() ? isOn(config.get("async")) : version.contains("async") || gameNative;
        boolean asyncCache = version.isEmpty()
                ? isOn(config.get("asyncCache")) : version.contains("gplasync") || gameNative;
        if (async) envVars.put("DXVK_ASYNC", "1");
        if (asyncCache) envVars.put("DXVK_GPLASYNCCACHE", "1");


        // DXVK 1.x never reads DXVK_CONFIG (added in 2.1): it only reads DXVK_CONFIG_FILE, so the same
        // options also go to that file. DXVK is a Windows DLL and opens the path through Wine, which
        // resolves a bare "/data/..." against the current drive (C:), so the path goes through z: (/).
        // Without this, Black Ops on async-1.10.3 saw ~4 GB of texture memory instead of the 1 GB cap,
        // loaded full-resolution textures and ran its 32-bit address space out in the intro movie.
        writeConfigFile(dxvkConfigFile, content + (defaultMemory ? DEFAULT_MEMORY_OPTIONS : "") + LAUNCHER_OPTIONS);
        envVars.put("DXVK_CONFIG_FILE", toWinePath(imageFs.getRootDir(), dxvkConfigFile));
        if (content.length() > 0) envVars.put("DXVK_CONFIG", content.toString());
        else envVars.remove("DXVK_CONFIG");
    }

    /**
     * Battle.net redraws its window as fast as it can, 900 times a second while it downloads. The section holds for
     * that program alone and must stay last in the file; games it starts keep their own frame rate. Options in
     * DXVK_CONFIG are read after the file, so a limit set there wins.
     */
    static final String LAUNCHER_OPTIONS = "; [Battle.net.exe]; dxgi.maxFrameRate = 60; d3d9.maxFrameRate = 60";

    /**
     * The default video memory, and the programs DXVK's own list gives less through dxgi.maxDeviceMemory (an option
     * from the app would win over that list). Sections match the program's name exactly.
     */
    static final String DEFAULT_MEMORY_OPTIONS = "; dxgi.maxDeviceMemory = " + Container.DEFAULT_VIDEO_MEMORY +
            "; dxgi.maxSharedMemory = " + Container.DEFAULT_VIDEO_MEMORY +
            "; [GTAIV.exe]; dxgi.maxDeviceMemory = 128; [EFLC.exe]; dxgi.maxDeviceMemory = 128" +
            "; [prototypef.exe]; dxgi.maxDeviceMemory = 2047; [MgsGroundZeroes.exe]; dxgi.maxDeviceMemory = 4095";

    static int defaultCompilerThreads(int cores) {
        return Math.max(1, cores - 2);
    }

    /** dxvk.conf form of the ';'-separated DXVK_CONFIG options: one "key = value" per line. */
    static String toConfigFileContent(String options) {
        StringBuilder file = new StringBuilder();
        for (String option : options.split(";")) {
            if (!option.trim().isEmpty()) file.append(option.trim()).append('\n');
        }
        return file.toString();
    }

    /**
     * Path of a file inside imagefs as Wine programs open it. Z: is the imagefs root, not "/"
     * (WineUtils.createDosdevicesSymlinks), so "Z:/data/user/0/..." pointed at a folder that doesn't
     * exist and DXVK never read its config or wrote its state cache. A file outside imagefs goes
     * through W:, the "/" catch-all drive.
     */
    static String toWinePath(File root, File file) {
        String rootPath = canonical(root);
        String path = canonical(file);
        if (path.startsWith(rootPath + "/")) return "Z:\\" + path.substring(rootPath.length() + 1).replace('/', '\\');
        return "W:" + path.replace('/', '\\');
    }

    private static String canonical(File file) {
        try {
            return file.getCanonicalPath();
        } catch (java.io.IOException e) {
            return file.getAbsolutePath();
        }
    }

    /**
     * Writes this launch's options, or deletes the file when there are none so a cap set for one game
     * doesn't carry over to the next (the imagefs config dir is shared by every container).
     */
    static void writeConfigFile(File file, String options) {
        String text = toConfigFileContent(options);
        try {
            if (text.isEmpty()) {
                if (file.exists() && !file.delete()) Log.w(TAG, "Could not delete " + file);
                return;
            }
            File dir = file.getParentFile();
            if (dir != null && !dir.isDirectory() && !dir.mkdirs()) Log.w(TAG, "Could not create " + dir);
            try (java.io.Writer writer = new java.io.OutputStreamWriter(
                    new java.io.FileOutputStream(file), java.nio.charset.StandardCharsets.UTF_8)) {
                writer.write(text);
            }
        } catch (java.io.IOException | SecurityException e) {
            Log.w(TAG, "Could not write " + file + ": " + e);
        }
    }

    private static void appendOption(StringBuilder content, String option) {
        if (content.length() > 0) content.append("; ");
        content.append(option);
    }

    private static boolean isOn(String value) {
        return !value.isEmpty() && !value.equals("0");
    }

    public static void setVKD3DEnvVars(Context context, KeyValueSet config, EnvVars envVars) {
        String featureLevel = config.get("vkd3dFeatureLevel", "12_1");
        envVars.put("VKD3D_FEATURE_LEVEL", featureLevel);
        // D3D12 games read the video memory from DXVK's dxgi.dll, so the setting has to reach that one too.
        String maxDeviceMemory = config.get("maxDeviceMemory");
        String options = envVars.get("DXVK_CONFIG");
        if (isOn(maxDeviceMemory) && !options.contains("dxgi.maxDeviceMemory")) {
            StringBuilder content = new StringBuilder(options);
            appendOption(content, "dxgi.maxDeviceMemory = " + maxDeviceMemory);
            appendOption(content, "dxgi.maxSharedMemory = " + maxDeviceMemory);
            envVars.put("DXVK_CONFIG", content.toString());
        }
    }
}
