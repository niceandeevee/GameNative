package com.winlator.fexcore;

import app.gamenative.R;

import android.content.Context;
import com.winlator.container.Shortcut;

import android.widget.ArrayAdapter;
import android.widget.Spinner;

import com.winlator.container.Container;
import com.winlator.contents.ContentProfile;
import com.winlator.contents.ContentsManager;
import com.winlator.core.AppUtils;
import com.winlator.core.DefaultVersion;
import com.winlator.core.FileUtils;
import com.winlator.core.envvars.EnvVars;
import com.winlator.xenvironment.ImageFs;
import java.io.File;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import timber.log.Timber;

public final class FEXCoreManager {

    private static final String[] APP_CONFIG_EXE_NAMES = {
        "AssettoCorsa.exe",
        "RockstarService.exe",
        "RockstarSteamHelper.exe",
        "SocialClubHelper.exe",
        "UplayWebCore.exe",
        "steamservice.exe",
        "steamwebhelper.exe",
        "steam.exe",
    };

    private static final String[][] APP_CONFIG_OPTIONS = {
        {"Multiblock", "0"},
        {"X87ReducedPrecision", "0"},
        {"TSOEnabled", "1"},
        {"VectorTSOEnabled", "1"},
        {"MemcpySetTSOEnabled", "1"},
        {"HalfBarrierTSOEnabled", "1"},
        {"MonoHacks", "0"},
        {"EnableCodeCachingWIP", "0"},
    };

    static final String APP_CONFIG_CONTENT = appConfigContent();

    /**
     * .NET programs run by Wine Mono. Mono's JIT writes code on one thread that others then run, which
     * needs x86 memory ordering (TSO) and FEX's Mono handling; the fast presets turn TSO off. Plutonium's
     * plutonium.exe (Black Ops II) crashed in a thread-pool thread jumping to JIT memory that wasn't
     * written yet ("page fault on execute access to 00D86490") on the EXTREME preset.
     */
    private static final String[] MONO_APP_CONFIG_EXE_NAMES = {
        "plutonium.exe",
        // The launcher plutonium.exe installs and starts; harmless if it turns out to be native code.
        "plutonium-launcher-win32.exe",
        // Zombies Declassified (Black Ops II Plutonium mod) updater: x64 .NET 8 (CoreCLR) JIT, same memory-ordering needs.
        "ZombiesDeclassified-Updater.exe",
    };

    private static final String MONO_APP_CONFIG_CONTENT =
        "{\n  \"Config\": {\n" +
        "    \"Multiblock\": \"0\",\n" +
        "    \"X87ReducedPrecision\": \"0\",\n" +
        "    \"TSOEnabled\": \"1\",\n" +
        "    \"VectorTSOEnabled\": \"1\",\n" +
        "    \"MemcpySetTSOEnabled\": \"1\",\n" +
        "    \"HalfBarrierTSOEnabled\": \"1\",\n" +
        "    \"MonoHacks\": \"1\",\n" +
        "    \"EnableCodeCachingWIP\": \"0\"\n" +
        "  }\n}\n";

    /**
     * Plutonium's own native programs: the bootstrapper the game runs inside (32-bit) and VibeCheck.exe
     * (64-bit). Both are packed, multi-threaded anti-tamper code. The bootstrapper (Black Ops II Zombies) stalls
     * in a busy loop right after its environment checks (debugger queries, a process/thread snapshot), before it
     * loads any game DLL or contacts Plutonium's servers, on every FEX version tried and with TSO on. They run as
     * close to a real x86 PC as FEX allows:
     * - HideHypervisorBit: CPUID leaf 1 otherwise reports a hypervisor (and leaf 0x40000000 names FEX), the
     *   classic "running in a VM or emulator" signal that anti-tamper code answers by hanging.
     * - X87ReducedPrecision off: the EXTREME preset computes x87 maths at 64-bit precision; self-checking
     *   code that hashes or decrypts with x87 then gets different results.
     * - Multiblock off, x86 memory ordering, no code cache.
     * The game itself runs inside the bootstrapper, so this costs some speed under Plutonium (not under Steam).
     */
    private static final String[] PROTECTED_APP_CONFIG_EXE_NAMES = {
        "plutonium-bootstrapper-win32.exe",
        "VibeCheck.exe",
    };

    private static final String PROTECTED_APP_CONFIG_CONTENT =
        "{\n  \"Config\": {\n" +
        "    \"HideHypervisorBit\": \"1\",\n" +
        "    \"X87ReducedPrecision\": \"0\",\n" +
        "    \"Multiblock\": \"0\",\n" +
        "    \"TSOEnabled\": \"1\",\n" +
        "    \"VectorTSOEnabled\": \"0\",\n" +
        "    \"MemcpySetTSOEnabled\": \"1\",\n" +
        "    \"HalfBarrierTSOEnabled\": \"1\",\n" +
        "    \"EnableCodeCachingWIP\": \"0\"\n" +
        "  }\n}\n";

    /**
     * Battle.net's own programs. The browser runs in several processes at once and FEX loads code caches into the
     * memory of each one, which ended the whole app, so they run without them. They keep the full x86 memory ordering
     * of the Compatibility preset, which the games started from the launcher do without ({@link #relaxForBattleNetGames}).
     */
    private static final String[] BATTLE_NET_APP_CONFIG_EXE_NAMES = {
        "Battle.net.exe",
        "Battle.net Launcher.exe",
        "Battle.net Helper.exe",
        "Agent.exe",
    };

    static final String BATTLE_NET_APP_CONFIG_CONTENT =
        "{\n  \"Config\": {\n" +
        "    \"Multiblock\": \"1\",\n" +
        "    \"X87ReducedPrecision\": \"0\",\n" +
        "    \"TSOEnabled\": \"1\",\n" +
        "    \"VectorTSOEnabled\": \"1\",\n" +
        "    \"MemcpySetTSOEnabled\": \"1\",\n" +
        "    \"HalfBarrierTSOEnabled\": \"1\",\n" +
        "    \"EnableCodeCachingWIP\": \"0\"\n" +
        "  }\n}\n";

    /**
     * The container of Battle.net is on the Compatibility preset for the launcher, and every game it starts got the
     * same: ordering on vector and block copies costs the most and games hardly ever rely on it. Ordinary memory
     * accesses stay ordered. Any other preset is the user's choice and stays.
     */
    public static void relaxForBattleNetGames(String preset, EnvVars options) {
        if (!FEXCorePreset.COMPATIBILITY.equals(preset)) return;
        options.put("FEX_VECTORTSOENABLED", "0");
        options.put("FEX_MEMCPYSETTSOENABLED", "0");
    }

    private static final String CONTAINER_CONFIG_PATH = ".fex-emu/Config.json";

    FEXCoreManager() {
    }

    private static String appConfigContent() {
        EnvVars options = new EnvVars();
        for (String[] option : APP_CONFIG_OPTIONS) options.put(envName(option[0]), option[1]);
        return containerConfigContent(options);
    }

    private static String envName(String option) {
        return "FEX_" + option.toUpperCase(Locale.ROOT);
    }

    /**
     * FEX ranks FEX_* environment variables above the per-app files, so an option those files set
     * only reaches them when every other process gets it from the container's Config.json instead.
     * Removes those options from envVars and returns them.
     */
    public static EnvVars takeAppConfigOptions(EnvVars envVars) {
        EnvVars taken = new EnvVars();
        for (String[] option : APP_CONFIG_OPTIONS) {
            String name = envName(option[0]);
            if (!envVars.has(name)) continue;
            taken.put(name, envVars.get(name));
            envVars.remove(name);
        }
        return taken;
    }

    /** Config.json content for options named by their FEX_* environment variables. */
    public static String containerConfigContent(EnvVars options) {
        StringBuilder json = new StringBuilder("{\n  \"Config\": {");
        String separator = "\n";
        for (String[] option : APP_CONFIG_OPTIONS) {
            String name = envName(option[0]);
            if (!options.has(name)) continue;
            json.append(separator).append("    ").append(JSONObject.quote(option[0])).append(": ").append(JSONObject.quote(options.get(name)));
            separator = ",\n";
        }
        return json.append("\n  }\n}\n").toString();
    }

    public static boolean writeContainerConfig(File containerRootDir, EnvVars options) {
        String content = containerConfigContent(options);
        if (!FileUtils.writeString(new File(containerRootDir, CONTAINER_CONFIG_PATH), content)) return false;
        Timber.i("FEX container config: %s", content.replaceAll("\\s+", " "));
        return true;
    }

    public static void deleteContainerConfig(File containerRootDir) {
        new File(containerRootDir, CONTAINER_CONFIG_PATH).delete();
    }

    public static File ensureAppConfigOverrides(Context context) {
        try {
            ImageFs imageFs = ImageFs.find(context);
            File rootDir = imageFs.getRootDir();
            File baseDir = new File(rootDir, "/home/xuser/.fex-emu");
            File appConfigDir = new File(baseDir, "AppConfig");

            for (String exeName : APP_CONFIG_EXE_NAMES) {
                File appConfigFile = new File(appConfigDir, exeName + ".json");
                FileUtils.writeString(appConfigFile, APP_CONFIG_CONTENT);
            }
            for (String exeName : MONO_APP_CONFIG_EXE_NAMES) {
                FileUtils.writeString(new File(appConfigDir, exeName + ".json"), MONO_APP_CONFIG_CONTENT);
            }
            for (String exeName : PROTECTED_APP_CONFIG_EXE_NAMES) {
                FileUtils.writeString(new File(appConfigDir, exeName + ".json"), PROTECTED_APP_CONFIG_CONTENT);
            }
            for (String exeName : BATTLE_NET_APP_CONFIG_EXE_NAMES) {
                FileUtils.writeString(new File(appConfigDir, exeName + ".json"), BATTLE_NET_APP_CONFIG_CONTENT);
            }

            return baseDir;
        } catch (Exception e) {
            Timber.e(e, "Failed to write FEX app config overrides");
            return null;
        }
    }

    public static String findAppConfigExeName(String commandLine) {
        if (commandLine == null || commandLine.isEmpty()) return null;
        String lowerCommand = commandLine.toLowerCase(Locale.ENGLISH);
        for (String exeName : APP_CONFIG_EXE_NAMES) {
            if (lowerCommand.contains(exeName.toLowerCase(Locale.ENGLISH))) {
                return exeName;
            }
        }
        for (String exeName : MONO_APP_CONFIG_EXE_NAMES) {
            if (lowerCommand.contains(exeName.toLowerCase(Locale.ENGLISH))) {
                return exeName;
            }
        }
        for (String exeName : PROTECTED_APP_CONFIG_EXE_NAMES) {
            if (lowerCommand.contains(exeName.toLowerCase(Locale.ENGLISH))) {
                return exeName;
            }
        }
        for (String exeName : BATTLE_NET_APP_CONFIG_EXE_NAMES) {
            if (lowerCommand.contains(exeName.toLowerCase(Locale.ENGLISH))) {
                return exeName;
            }
        }
        return null;
    }

    /** Whether an image file name (no directory) runs with its own FEX app config, which turns code caching off. */
    public static boolean hasOwnAppConfig(String fileName) {
        if (fileName == null) return false;
        for (String[] names : new String[][] {APP_CONFIG_EXE_NAMES, MONO_APP_CONFIG_EXE_NAMES, PROTECTED_APP_CONFIG_EXE_NAMES, BATTLE_NET_APP_CONFIG_EXE_NAMES}) {
            for (String exeName : names) {
                if (exeName.equalsIgnoreCase(fileName)) return true;
            }
        }
        return false;
    }

    /**
     * Delete existing FEXCore config files for the given container.
     * Removes both container-level config files and app-level config directories.
     */
    public static void deleteConfigFiles(Context context, String containerId) {
        try {
            ImageFs imageFs = ImageFs.find(context);
            // Delete container-level config
            File containerConfig = new File(imageFs.home_path + "-" + containerId + "/.fex-emu/Config.json");
            if (containerConfig.exists()) {
                containerConfig.delete();
            }
            // Delete app-level config directory
            File appConfigDir = new File(context.getFilesDir(), "imagefs/home/xuser/.fex-emu/AppConfig");
            if (appConfigDir.exists() && appConfigDir.isDirectory()) {
                FileUtils.delete(appConfigDir);
            }
        } catch (Exception e) {
            Timber.e(e, "Failed to delete FEXCore config files");
        }
    }

    public static void loadFEXCoreVersion(Context context, ContentsManager contentsManager, Spinner spinner, Container container) {
        String[] originalItems = context.getResources().getStringArray(R.array.fexcore_version_entries);
        List<String> itemList = new ArrayList<>(Arrays.asList(originalItems));
        for (ContentProfile profile : contentsManager.getProfiles(ContentProfile.ContentType.CONTENT_TYPE_FEXCORE)) {
            String entryName = ContentsManager.getEntryName(profile);
            int firstDashIndex = entryName.indexOf('-');
            itemList.add(entryName.substring(firstDashIndex + 1));
        }
        spinner.setAdapter(new ArrayAdapter<>(context, android.R.layout.simple_spinner_dropdown_item, itemList));
        if (container != null)
            AppUtils.setSpinnerSelectionFromValue(spinner, container.getFEXCoreVersion());
        else
            AppUtils.setSpinnerSelectionFromValue(spinner, DefaultVersion.FEXCORE);
    }

    public static void loadFEXCoreVersion(Context context, ContentsManager contentsManager, Spinner spinner, Shortcut shortcut) {
        String[] originalItems = context.getResources().getStringArray(R.array.fexcore_version_entries);
        List<String> itemList = new ArrayList<>(Arrays.asList(originalItems));
        for (ContentProfile profile : contentsManager.getProfiles(ContentProfile.ContentType.CONTENT_TYPE_FEXCORE)) {
            String entryName = ContentsManager.getEntryName(profile);
            int firstDashIndex = entryName.indexOf('-');
            itemList.add(entryName.substring(firstDashIndex + 1));
        }
        spinner.setAdapter(new ArrayAdapter<>(context, android.R.layout.simple_spinner_dropdown_item, itemList));
        AppUtils.setSpinnerSelectionFromValue(spinner, shortcut.getExtra("fexcoreVersion", shortcut.container.getFEXCoreVersion()));
    }
}
