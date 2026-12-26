package com.winlator.xenvironment.components;

import android.app.Service;
import android.content.Context;
import android.net.ConnectivityManager;
import android.os.Process;
import android.system.Os;
import android.util.Log;
import android.view.Display;

import androidx.annotation.NonNull;

import com.winlator.PrefManager;

import app.gamenative.PluviaApp;
import app.gamenative.display.GameNativeDrm;
import app.gamenative.display.GamescopeSettings;
import app.gamenative.utils.FexCodeCaches;
import app.gamenative.utils.FexCodeMaps;
import app.gamenative.utils.LsfgQuickMenuHelper;
import app.gamenative.utils.LsfgVkManager;
import app.gamenative.neuralscale.NeuralscaleSettings;
import com.winlator.container.Container;
import com.winlator.container.ContainerOverlay;
import com.winlator.contents.ContentProfile;
import com.winlator.contents.ContentsManager;
import com.winlator.core.Callback;
import com.winlator.core.DefaultVersion;
import com.winlator.core.envvars.EnvVarRedaction;
import com.winlator.core.envvars.EnvVars;
import com.winlator.core.AppUtils;
import com.winlator.core.FileUtils;
import com.winlator.core.GPUInformation;
import com.winlator.core.ProcessHelper;
import com.winlator.core.SharedComponents;
import com.winlator.core.TarCompressorUtils;
import com.winlator.core.WineImageCache;
import com.winlator.core.WineInfo;
import com.winlator.fexcore.FEXCoreManager;
import com.winlator.fexcore.FEXCorePreset;
import com.winlator.fexcore.FEXCorePresetManager;
import com.winlator.xconnector.UnixSocketConfig;
import com.winlator.xenvironment.ImageFs;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;

import app.gamenative.BuildConfig;
import app.gamenative.utils.ExtractionFingerprint;
import app.gamenative.PluviaApp;
import app.gamenative.service.SteamService;

public class BionicProgramLauncherComponent extends GuestProgramLauncherComponent {
    private String guestExecutable;
    private static int pid = -1;
    private String[] bindingPaths;
    private EnvVars envVars;
    private WineInfo wineInfo;
    private String fexcorePreset = FEXCorePreset.PERFORMANCE;
    private Callback<Integer> terminationCallback;
    private static final Object lock = new Object();
    private boolean wow64Mode = true;
    private final ContentsManager contentsManager;
    private final ContentProfile wineProfile;
    private Container container;
    private File workingDir;

    public void setWineInfo(WineInfo wineInfo) {
        this.wineInfo = wineInfo;
    }
    public WineInfo getWineInfo() {
        return this.wineInfo;
    }

    public Container getContainer() { return this.container; }
    public void setContainer(Container container) {
        this.container = container;
        // A session that was killed leaves its file behind; helper commands run before the next write.
        if (container != null) FEXCoreManager.deleteContainerConfig(container.getRootDir());
    }

    // Wine processes preload only the minimal W^X shim (required to run Wine on a strict W^X kernel).
    // "Faster loading from external storage" works through the full redirect shim, so it is loaded
    // instead when that option is on and the game is on external storage (upstream #2532).
    private String resolveLibredirectPreload(ImageFs imageFs) {
        return imageFs.getLibDir() + (fastExternalLoadingActive() ? "/" + BuildConfig.PRELOAD_BIONIC_SO : "/libredirect-bionic-wx-minimal.so");
    }

    private boolean fastExternalLoadingActive() {
        if (container == null || !container.isFasterExternalLoading()) return false;
        String gameDir = null;
        for (String[] drive : Container.drivesIterator(container.getDrives())) {
            if (drive[0].equals("A")) {
                try {
                    gameDir = new File(drive[1]).getCanonicalPath();
                } catch (IOException e) {
                    gameDir = drive[1];
                }
                break;
            }
        }
        return gameDir != null && gameDir.startsWith("/storage/") && !gameDir.startsWith("/storage/emulated/");
    }

    public BionicProgramLauncherComponent(ContentsManager contentsManager, ContentProfile wineProfile) {
        this.contentsManager = contentsManager;
        this.wineProfile = wineProfile;
    }

    private Runnable preUnpack;
    public void setPreUnpack(Runnable r) { this.preUnpack = r; }
    // Runs after each guest launch, with the guest's own wine already spawned.
    private Runnable onGuestStarted;
    private volatile boolean gamescopeWrapped;
    public void setOnGuestStarted(Runnable r) { this.onGuestStarted = r; }
    private static final Object startState = new Object();
    private static Thread startingThread;
    private static final List<BionicProgramLauncherComponent> deferredStops = new ArrayList<>();

    @Override
    public void start() {
        synchronized (lock) {
            synchronized (startState) {
                startingThread = Thread.currentThread();
            }
            try {
                FexCodeCaches.onGuestStarting(environment.getContext(), contentsManager, this, true);
                stop();
                if (wineInfo.isArm64EC())
                    extractEmulatorsDlls();
                else
                    Log.e("BionicProgramLauncherComponent", wineInfo.identifier() + " is not an arm64ec Wine; this build runs games on FEX only");
                if (preUnpack != null) preUnpack.run();
                FexCodeCaches.onGuestReady(this);
                gamescopeWrapped = false;
                pid = execGuestProgram();
                Log.d("BionicProgramLauncherComponent", "Process " + pid + " started");
                if (pid != -1 && gamescopeWrapped) app.gamenative.display.GamescopePriority.raiseWhenGuestUp(pid);
                if (pid != -1 && onGuestStarted != null) onGuestStarted.run();
                SteamService.setKeepAlive(true);
            } finally {
                List<BionicProgramLauncherComponent> stops;
                synchronized (startState) {
                    startingThread = null;
                    stops = new ArrayList<>(deferredStops);
                    deferredStops.clear();
                }
                for (BionicProgramLauncherComponent component : stops) {
                    try {
                        component.stop();
                    } catch (RuntimeException e) {
                        Log.e("BionicProgramLauncherComponent", "Deferred stop failed", e);
                    }
                }
            }
        }
    }

    @Override
    public void stop() {
        synchronized (startState) {
            if (startingThread != null && startingThread != Thread.currentThread()) {
                if (!deferredStops.contains(this)) deferredStops.add(this);
                Log.w("BionicProgramLauncherComponent", "Stop requested while " + startingThread.getName() + " is starting the guest; it stops once start ends");
                return;
            }
        }
        synchronized (lock) {
            if (pid != -1) {
                Process.killProcess(pid);
                Log.d("BionicProgramLauncherComponent", "Stopped process " + pid);
                List<ProcessHelper.ProcessInfo> subProcesses = ProcessHelper.listSubProcesses();
                for (ProcessHelper.ProcessInfo subProcess : subProcesses) {
                    Process.killProcess(subProcess.pid);
                }
                SteamService.setKeepAlive(false);
            }
            execShellCommand("wineserver -k");
            if (container != null) FEXCoreManager.deleteContainerConfig(container.getRootDir());
        }
    }

    public Callback<Integer> getTerminationCallback() {
        return terminationCallback;
    }

    public void setTerminationCallback(Callback<Integer> terminationCallback) {
        this.terminationCallback = terminationCallback;
    }

    public String getGuestExecutable() {
        return guestExecutable;
    }

    public void setGuestExecutable(String guestExecutable) {
        this.guestExecutable = guestExecutable;
    }

    public boolean isWoW64Mode() {
        return wow64Mode;
    }

    public void setWoW64Mode(boolean wow64Mode) {
        this.wow64Mode = wow64Mode;
    }

    public String[] getBindingPaths() {
        return bindingPaths;
    }

    public void setBindingPaths(String[] bindingPaths) {
        this.bindingPaths = bindingPaths;
    }

    public EnvVars getEnvVars() {
        return envVars;
    }

    public void setEnvVars(EnvVars envVars) {
        this.envVars = envVars;
    }

    public void setFEXCorePreset (String fexcorePreset) { this.fexcorePreset = fexcorePreset; }
    public String getFexCorePreset() { return this.fexcorePreset; }

    public File getWorkingDir() {
        return workingDir;
    }

    public void setWorkingDir(File workingDir) {
        this.workingDir = workingDir;
    }

    private int execGuestProgram() {

        // Only Player 1 is supported, so evshim gets one virtual gamepad and one shared-memory file.
        final int MAX_PLAYERS = 1;

        File memFile = new File("/data/data/app.gamenative/files/imagefs/tmp/gamepad.mem");
        memFile.getParentFile().mkdirs();
        // Older versions also made gamepad1.mem..gamepad3.mem for players 2-4; remove the leftovers.
        for (int i = 1; i <= 3; i++) {
            new File(memFile.getParentFile(), "gamepad" + i + ".mem").delete();
        }
        try (RandomAccessFile raf = new RandomAccessFile(memFile, "rw")) {
            raf.setLength(64);
        } catch (IOException e) {
            Log.e("EVSHIM_HOST", "Failed to create mem file for player 1", e);
        }
        Context context = environment.getContext();
        ImageFs imageFs = ImageFs.find(context);
        File rootDir = imageFs.getRootDir();

        PrefManager.init(context);
        boolean shareAndroidClipboard = PrefManager.getBoolean("share_android_clipboard", false);
        boolean enablePebLogs = PrefManager.getBoolean("enable_peb_logs", false);

        // Always set this to defer handling to WineRequestComponent
        envVars.put("WINE_OPEN_WITH_ANDROID_BROwSER", "1"); // Pipetto wine has a typo, so we need 2 envvar for it to work
        envVars.put("WINE_OPEN_WITH_ANDROID_BROWSER", "1");

        if (shareAndroidClipboard) {
            envVars.put("WINE_FROM_ANDROID_CLIPBOARD", "1");
            envVars.put("WINE_TO_ANDROID_CLIPBOARD", "1");
        }
        if (enablePebLogs) {
            envVars.put("WINE_LOG_PEB_DATA", "1");
        }

        EnvVars envVars = new EnvVars();

        envVars.put("EVSHIM_MAX_PLAYERS", String.valueOf(MAX_PLAYERS));
        if (true) {
            envVars.put("EVSHIM_SHM_ID", 1);
        }
        EnvVars fexPreset = FEXCorePresetManager.getEnvVars(context, fexcorePreset, container);
        boolean fexContainerConfig = wineInfo.isArm64EC() && container != null;
        EnvVars fexConfig = fexContainerConfig ? FEXCoreManager.takeAppConfigOptions(fexPreset) : new EnvVars();
        if (fexContainerConfig && app.gamenative.battlenet.BattleNetHost.INSTANCE.isHost(container)) {
            FEXCoreManager.relaxForBattleNetGames(fexcorePreset, fexConfig);
        }
        envVars.putAll(fexPreset);


        // Setting up essential environment variables for Wine
        envVars.put("HOME", imageFs.home_path);
        envVars.put("USER", ImageFs.USER);
        envVars.put("TMPDIR", rootDir.getPath() + "/usr/tmp");
        new File(imageFs.home_path + "/.wine/drive_c" + rootDir.getPath() + "/usr/tmp").mkdirs();

        // Gamescope owns DISPLAY for its children (its Xwayland); only X11 mode claims :0 here.
        final boolean gamescopeMode = isGamescopeMode();
        if (!gamescopeMode) {
            envVars.put("DISPLAY", ":0");
        }
        else {
            // Both are read on the GUEST side and must be in this envp: GNDRM_HDR is what makes KMS
            // serve the 10-bit PQ surface formats a title needs to see HDR at all, and DXVK_HDR is what makes
            // DXVK report an HDR10 output to the game.
            final boolean hdr = isHdrSession();
            envVars.put("GNDRM_HDR", hdr ? "1" : "0");
            if (hdr) envVars.put("DXVK_HDR", "1");
        }

        String winePath = imageFs.getWinePath() + "/bin";

        Log.d("BionicProgramLauncherComponent", "WinePath is " + winePath);

        envVars.put("PATH", winePath + ":" +
                rootDir.getPath() + "/usr/bin");
        envVars.put("REDIRECT_EXEC__PROC_SELF_EXE", winePath + "/wine");

        String ldLibraryPath = rootDir.getPath() + "/usr/lib" + ":" + "/system/lib64";
        ldLibraryPath += ":" + imageFs.getWinePath() + "/lib";
        envVars.put("LD_LIBRARY_PATH", ldLibraryPath);
        envVars.put("ANDROID_SYSVSHM_SERVER", rootDir.getPath() + UnixSocketConfig.SYSVSHM_SERVER_PATH);
        envVars.put("FONTCONFIG_PATH", rootDir.getPath() + "/usr/etc/fonts");

        envVars.put("XDG_DATA_DIRS", rootDir.getPath() + "/usr/share");
        envVars.put("XDG_CONFIG_DIRS", rootDir.getPath() + "/usr/etc/xdg");
        envVars.put("GST_PLUGIN_PATH", rootDir.getPath() + "/usr/lib/gstreamer-1.0");
        // GStreamer's built-in system path is the same folder spelled /data/data/..., so without this it
        // scanned (and dlopen-tested) every plugin a second time whenever Wine started a media pipeline.
        envVars.put("GST_PLUGIN_SYSTEM_PATH_1_0", "");
        removeUnloadableGstPlugin(rootDir);
        envVars.put("VK_LAYER_PATH", rootDir.getPath() + "/usr/share/vulkan/implicit_layer.d" + ":" + rootDir.getPath() + "/usr/share/vulkan/explicit_layer.d");
        envVars.put("WINE_NO_DUPLICATE_EXPLORER", "1");
        // The tuned Proton shares the read-only parts of large DLLs between processes through files in here.
        File wineImages = WineImageCache.prepare(context.getCacheDir());
        if (wineImages != null) envVars.put("WINE_IMAGE_CACHE_DIR", wineImages.getPath());
        envVars.put("PREFIX", rootDir.getPath() + "/usr");
        envVars.put("WINE_DISABLE_FULLSCREEN_HACK", "1");
        envVars.put("ENABLE_UTIL_LAYER", "1");
        envVars.put("GST_PLUGIN_FEATURE_RANK", "ximagesink:3000");
        envVars.put("ALSA_CONFIG_PATH", rootDir.getPath() + "/usr/share/alsa/alsa.conf" + ":" + rootDir.getPath() + "/usr/etc/alsa/conf.d/android_aserver.conf");
        envVars.put("ALSA_PLUGIN_DIR", rootDir.getPath() + "/usr/lib/alsa-lib");
        putTlsEnvVars(envVars, rootDir);
        envVars.put("WINE_X11FORCEGLX", "1");
        envVars.put("WINE_GST_NO_GL", "1");
        envVars.put("SteamGameId", "0");

        putNetworkEnvVars(context, envVars);

        String ld_preload = "";
        String sysvPath = imageFs.getLibDir() + "/libandroid-sysvshm.so";
        String evshimPath = context.getApplicationInfo().nativeLibraryDir + "/libevshim.so";
        String replacePath = resolveLibredirectPreload(imageFs);

        if (new File(sysvPath).exists()) {
            if (!ld_preload.isEmpty()) ld_preload += ":";
            ld_preload += sysvPath;
        }

        if (!ld_preload.isEmpty()) ld_preload += ":";
        ld_preload += evshimPath;
        String dnsV4MappedPath = dnsV4MappedPreload(context);
        if (dnsV4MappedPath != null) {
            ld_preload += ":" + dnsV4MappedPath;
        }
        if (replacePath != null) ld_preload += ":" + replacePath;

        envVars.put("LD_PRELOAD", ld_preload);
        envVars.put("EVSHIM_WINE", 1);
        envVars.put("EVSHIM_SHM_NAME", "controller-shm0");
        envVars.put("SDL_LINUX_JOYSTICK_CLASSIC", "1");

        if (container != null && container.isFasterExternalLoading()) {
            String ffpGameDir = null;
            for (String[] drive : Container.drivesIterator(container.getDrives())) {
                if (drive[0].equals("A")) {
                    try {
                        ffpGameDir = new File(drive[1]).getCanonicalPath();
                    } catch (IOException e) {
                        ffpGameDir = drive[1];
                    }
                    break;
                }
            }
            if (ffpGameDir != null && ffpGameDir.startsWith("/storage/")
                    && !ffpGameDir.startsWith("/storage/emulated/")) {
                envVars.put("FFP_ENABLE", "1");
                envVars.put("FFP_MARKERS", "/steamapps/common/;/dosdevices/a:");
            }
        }

        // Check for specific shared memory libraries
//        if ((new File(imageFs.getLibDir(), "libandroid-sysvshm.so")).exists()){
//            ld_preload = imageFs.getLibDir() + "/libandroid-sysvshm.so";
//        }

        //String nativeDir = context.getApplicationInfo().nativeLibraryDir; // e.g. /data/app/…/lib/arm64

        // Merge any additional environment variables from external sources
        if (this.envVars != null) {
            envVars.putAll(this.envVars);
        }

        // Code-map capture (the input for the on-device code caches) is decided here, after every preset and
        // container variable has been merged, so nothing can override the gate.
        envVars.remove("FEX_ENABLECODECACHINGWIP");
        fexConfig.remove("FEX_ENABLECODECACHINGWIP");
        envVars.remove("FEX_CODEMAPINDIRECTBRANCHES");
        fexConfig.remove("FEX_CODEMAPINDIRECTBRANCHES");
        if (container != null && FexCodeMaps.captureEnabled(context, contentsManager, container)) {
            (fexContainerConfig ? fexConfig : envVars).put("FEX_ENABLECODECACHINGWIP", "1");
            if (FexCodeMaps.indirectBranchesEnabled()) {
                (fexContainerConfig ? fexConfig : envVars).put("FEX_CODEMAPINDIRECTBRANCHES", "1");
            }
        }

        // Through Config.json so the per-app files of the Steam client and launcher helpers override these options.
        if (fexContainerConfig && !FEXCoreManager.writeContainerConfig(container.getRootDir(), fexConfig)) {
            Log.e("BionicProgramLauncherComponent", "Could not write the FEX container config; passing it as environment variables");
            for (String name : fexConfig) {
                if (!envVars.has(name)) envVars.put(name, fexConfig.get(name));
            }
        }

        if (LsfgVkManager.isSupported(container)) {
            LsfgVkManager.ensureRuntimeInstalled(environment.getContext(), container);
            LsfgVkManager.writeConfig(container);
            // A gamescope session must not load the lsfg-vk layer: its device init on this driver's
            // Turnip takes gamescope's own vkCreateDevice with it. Frame generation runs in the KMS
            // shim instead, configured through the daemon.
            if (gamescopeMode) {
                LsfgVkManager.disableLayer(container);
                // Sent again now that the DLL is in the container: the session screen's
                // push can predate the first install, and the presenter needs the path.
                if (LsfgVkManager.isArmed(container)) {
                    LsfgQuickMenuHelper.applyDrmSettings(container);
                }
            } else {
                LsfgVkManager.applyLaunchEnv(container, envVars);
                if (LsfgVkManager.isArmed(container)) {
                    final android.content.Context lsfgContext = environment.getContext();
                    new Thread(() -> LsfgVkManager.prepareNativeCache(lsfgContext, container),
                        "lsfg-native-cache").start();
                }
            }
        }

        // Post-processing effects: GameNative's vkBasalt (with depth capture) in place of the shipped one.
        app.gamenative.display.VkBasaltEffects.applyLaunchEnv(context.getFilesDir(), context.getApplicationInfo().nativeLibraryDir, envVars);

        // Returns at once when upscaling is off (the default).
        NeuralscaleSettings.apply(container, context.getFilesDir(), envVars, context.getApplicationInfo().nativeLibraryDir, context);

        try {
            ContainerOverlay.applyBionicLaunchEnv(context, container, envVars);
        }
        catch (IllegalStateException e) {
            Log.e("BionicProgramLauncherComponent", e.getMessage());
            return -1;
        }

        if (gamescopeMode) {
            applyGamescopeEnv(context, envVars, rootDir);
            // Keep 1.5 GB of the memory budget back from games, as the Vulkan wrapper does by default. A driver
            // package runs without the wrapper here, so DXVK does it; one of the two is enough.
            if (!envVars.has("DXVK_MEMORY_RESERVE_MB")) envVars.put("DXVK_MEMORY_RESERVE_MB", "1536");
            if (!envVars.has("WRAPPER_MEMORY_RESERVE_MB")) envVars.put("WRAPPER_MEMORY_RESERVE_MB", "0");
        }
        else if (!LinuxFexHybrid.isEnabled(container)) {
            app.gamenative.display.DirectDisplay.applyLaunchEnv(container, context.getFilesDir(),
                    context.getApplicationInfo().nativeLibraryDir, envVars);
        }

        if (LinuxFexHybrid.isEnabled(container) && !applyLinuxFexHybrid(context, imageFs, envVars)) {
            if (terminationCallback != null) terminationCallback.call(1);
            return -1;
        }

        Log.d("BionicProgramLauncherComponent", "env vars are " + EnvVarRedaction.redact(envVars));

        // The command runs the Wine executable directly; FEX handles x86 code inside Wine.
        String command = "";
        String overriddenCommand = envVars.get("GUEST_PROGRAM_LAUNCHER_COMMAND");
        if (!overriddenCommand.isEmpty()) {
            String[] parts = overriddenCommand.split(";");
            for (String part : parts)
                command += part + " ";
            command = command.trim();
        }
        else {
            command = getFinalCommand(winePath, envVars, guestExecutable, gamescopeMode);
        }

        return ProcessHelper.exec(command, envVars.toStringArray(), workingDir != null ? workingDir : rootDir, (status) -> {
            synchronized (lock) {
                pid = -1;
            }
            if (!environment.isWinetricksRunning()) {
                SteamService.setKeepAlive(false);
                if (terminationCallback != null)
                    terminationCallback.call(status);
            }
        });
    }

    private static String primaryDns(Context context) {
        String primaryDNS = "8.8.4.4";
        ConnectivityManager connectivityManager = (ConnectivityManager) context.getSystemService(Service.CONNECTIVITY_SERVICE);
        if (connectivityManager.getActiveNetwork() != null) {
            ArrayList<InetAddress> dnsServers = new ArrayList<>(connectivityManager.getLinkProperties(connectivityManager.getActiveNetwork()).getDnsServers());

            // Check if the dnsServers list is not empty before getting an item
            if (!dnsServers.isEmpty()) {
                InetAddress selectedDNS = dnsServers.get(0);
                for (InetAddress dnsServer : dnsServers) {
                    if (dnsServer instanceof Inet4Address) {
                        selectedDNS = dnsServer;
                        break;
                    }
                }
                primaryDNS = selectedDNS.getHostAddress();
            }
        }
        return primaryDNS;
    }

    /**
     * Adds the hybrid routing variables (see {@link LinuxFexHybrid}) to this launch's environment and
     * starts FEXServer for the x86-64 side. Returns false when a piece is missing; the launch
     * dependency checks the same pieces first and stops the launch with a message.
     */
    private boolean applyLinuxFexHybrid(Context context, ImageFs imageFs, EnvVars envVars) {
        File protonDir = new File(imageFs.getWinePath());
        LinuxFexHybrid.Layout layout = LinuxFexHybrid.layout(context.getFilesDir(), new File(context.getApplicationInfo().nativeLibraryDir), LinuxFexHybrid.wineCommit(protonDir));
        List<String> missing = LinuxFexHybrid.missing(layout, protonDir, envVars.has(ContainerOverlay.ENV_UPPER));
        if (!wineInfo.isArm64EC()) missing.add(wineInfo.identifier() + " (not an arm64ec Wine)");
        if (!missing.isEmpty()) {
            Log.e("BionicProgramLauncherComponent", "Linux FEX hybrid launch: missing " + missing);
            return false;
        }
        LinuxFexHybrid.prepare(layout, primaryDns(context));

        String x11Socket = LinuxFexHybrid.sessionX11Socket(envVars, imageFs.getRootDir().getPath());
        List<String> skipped = new ArrayList<>();
        EnvVars fexServerEnv = LinuxFexHybrid.applyLaunch(container, envVars, layout, context.getFilesDir(), protonDir, x11Socket, imageFs.wineprefix, skipped);
        if (!skipped.isEmpty()) Log.w("BionicProgramLauncherComponent", "Linux FEX hybrid: not passed (';' in a value): " + skipped);
        if (envVars.get("WINE_HYBRID_X64_EXES").isEmpty()) Log.w("BionicProgramLauncherComponent", "Linux FEX hybrid: no game directory, no process is selected");
        Log.i("BionicProgramLauncherComponent", "Linux FEX hybrid: PROTON_EAC_RUNTIME=" + envVars.get("PROTON_EAC_RUNTIME")
                + " PROTON_BATTLEYE_RUNTIME=" + envVars.get("PROTON_BATTLEYE_RUNTIME"));
        Log.i("BionicProgramLauncherComponent", "Linux FEX hybrid: x86-64 for " + envVars.get("WINE_HYBRID_X64_EXES") + " via " + envVars.get("WINE_HYBRID_X64_LOADER"));

        ProcessHelper.exec(layout.fexServer.getPath() + " -f -p 30", fexServerEnv.toStringArray(), layout.root, null);
        return true;
    }

    // Gamescope payload paths: everything is payload-relative (build-host prefixes don't exist on device).
    private void applyGamescopeEnv(Context context, EnvVars envVars, File rootDir) {
        String gsDir = context.getFilesDir().getPath() + "/gamescope";

        // Append the shim, never prepend: its opens pass straight through to syscalls, so going first would hide the base prefix's DLLs from libgnoverlay/wine.
        String preload = envVars.get("LD_PRELOAD");
        envVars.put("LD_PRELOAD", preload.isEmpty()
                ? gsDir + "/lib/libgndrm_shim.so"
                : preload + ":" + gsDir + "/lib/libgndrm_shim.so");
        String gamescopeLibPath = gsDir + "/lib";
        String libPath = envVars.get("LD_LIBRARY_PATH");
        envVars.put("LD_LIBRARY_PATH", libPath.isEmpty() ? gamescopeLibPath : gamescopeLibPath + ":" + libPath);
        boolean kopperGl = GamescopeSettings.GUEST_GL_KOPPER.equals(
                container.getExtra(GamescopeSettings.EXTRA_GUEST_GL, GamescopeSettings.GUEST_GL_DEFAULT));
        if (kopperGl && new File(gsDir, "lib/gl/libGL.so.1").exists()) {
            envVars.put("LD_LIBRARY_PATH", gsDir + "/lib/gl:" + envVars.get("LD_LIBRARY_PATH"));
            envVars.put("LIBGL_DRIVERS_PATH", gsDir + "/lib/gl/dri:" + gsDir + "/lib/dri");
            envVars.put("MESA_LOADER_DRIVER_OVERRIDE", "zink");
            envVars.put("MESA_GLX_FORCE_DIRECT", "1");
        } else {
            File legacyGl = new File(rootDir, "usr/lib/libGL.so.1");
            if (legacyGl.exists()) {
                File zinkGlDir = new File(gsDir, "tmp/zink-gl");
                zinkGlDir.mkdirs();
                FileUtils.symlink(legacyGl, new File(zinkGlDir, "libGL.so.1"));
                FileUtils.symlink(legacyGl, new File(zinkGlDir, "libGL.so"));
                envVars.put("LD_LIBRARY_PATH", zinkGlDir.getPath() + ":" + envVars.get("LD_LIBRARY_PATH"));
            }
        }
        // gamescope execvp's gamescopereaper and wlroots spawns xkbcomp.
        String path = envVars.get("PATH");
        envVars.put("PATH", path.isEmpty() ? gsDir + "/bin" : gsDir + "/bin:" + path);

        File xdgRunDir = new File(rootDir, "tmp/xdg-run");
        xdgRunDir.mkdirs();
        FileUtils.chmod(xdgRunDir, 0700);
        envVars.put("XDG_RUNTIME_DIR", xdgRunDir.getPath());
        envVars.put("GAMENATIVE_DRM_SOCKET", "gndrm");
        if (!envVars.has("GNDRM_SCANOUT_LAYOUT"))
            envVars.put("GNDRM_SCANOUT_LAYOUT", scanoutLayout(context));
        // gamescope shows a game's frame without redrawing it once the display takes it, but it remembers refusals by
        // size and position alone. The desktop window drawn before the game has the same size in a layout the display
        // refuses, so every frame of the game after it was redrawn without being tried.
        if (!app.gamenative.display.DirectDisplay.isSwitchedOff(envVars) && !envVars.has("GAMESCOPE_LIFTOFF_CACHE_DISABLE"))
            envVars.put("GAMESCOPE_LIFTOFF_CACHE_DISABLE", "1");

        envVars.put("XKB_CONFIG_ROOT", gsDir + "/share/xkeyboard-config-2");
        envVars.put("GAMESCOPE_PNP_IDS_PATH", gsDir + "/share/hwdata/pnp.ids");
        envVars.put("__EGL_VENDOR_LIBRARY_DIRS", gsDir + "/share/glvnd/egl_vendor.d");
        envVars.put("WLR_XWAYLAND", gsDir + "/bin/Xwayland");

        // wlroots binds the X11 sockets here; gamescope's libX11 would resolve ":0" to a build-host dir, so it gets the socket path.
        String x11SocketDir = rootDir.getPath() + "/usr/tmp";
        new File(x11SocketDir).mkdirs();
        envVars.put("WLR_X11_SOCKET_DIR", x11SocketDir);
        envVars.put(LinuxFexHybrid.GAMESCOPE_X11_DISPLAY, x11SocketDir + "/.X11-unix/X0");

        File sessionIcd = new File(context.getFilesDir(), "gamescope/share/vulkan/icd.d/adrenotools_gamescope.aarch64.json");
        envVars.put("VK_ICD_FILENAMES", sessionIcd.getAbsolutePath());

        if (container != null && container.getGraphicsDriver() != null)
            envVars.put("GNDRM_DRIVER_TYPE", container.getGraphicsDriver());

        // Same source as gamescope's -W/-H and the daemon's mode; the panel is the fallback when the resolution is unreadable.
        int[] scanoutOutput = GamescopeSettings.scanoutSize(container);
        if (scanoutOutput == null)
            scanoutOutput = displaySize();
        if (scanoutOutput == null)
            scanoutOutput = gamescopeNestedSize();
        if (scanoutOutput != null)
            envVars.put("GNDRM_SCANOUT", scanoutOutput[0] + "x" + scanoutOutput[1]);

        // The nested (-w/-h) geometry, seeded the same way: Xwayland's first window-sized allocations
        // reach the daemon as a bare length, and without this it learns that size only from a later
        // commit, so those early buffers stay kernel-owned and get copied in.
        int[] nested = gamescopeNestedSize();
        if (nested != null)
            envVars.put("GNDRM_SCANOUT_NESTED", nested[0] + "x" + nested[1]);

        Log.i("BionicProgramLauncherComponent", "Gamescope display server active; bin="
                + new File(gsDir, "bin/gamescope").exists() + " shim="
                + new File(gsDir, "lib/libgndrm_shim.so").exists() + " xwayland="
                + new File(gsDir, "bin/Xwayland").exists() + " xdg=" + xdgRunDir.getPath());
    }

    private static String scanoutLayout(Context context) {
        try {
            return GameNativeDrm.nativeScanoutLayout();
        } catch (LinkageError e) {
            return "bgra";
        }
    }

    /** Mirrors XServerScreen.resolveGamescopeMode; a session override (setGamescopeModeOverride) wins to force X11 for the open-container session (the setup/pre-install session has no separate arm and follows the game arm). */
    private boolean isGamescopeMode() {
        if (gamescopeModeOverride != null) return gamescopeModeOverride;
        if (container == null || LinuxFexHybrid.isEnabled(container)) return false;
        return Container.DISPLAY_SERVER_GAMESCOPE.equalsIgnoreCase(container.getDisplayServer());
    }

    /** null = decide from the container/profile (see isGamescopeMode). */
    private Boolean gamescopeModeOverride = null;

    public void setGamescopeModeOverride(Boolean override) {
        gamescopeModeOverride = override;
    }

    /** @param isGamescope true only for the guest launch; shell commands (e.g. wineserver -k) run with a different env and would fail to load the gamescope binary. */
    @NonNull
    private String getFinalCommand(String winePath, EnvVars envVars, String guestExecutable, boolean isGamescope) {
        // arm64ec Wine: 64-bit x86 code runs on FEX's arm64ec DLL, 32-bit code on FEX's WoW64 DLL.
        String command = winePath + "/" + guestExecutable;
        envVars.put("HODLL", "libwow64fex.dll");

        if (isGamescope) {
            // -W/-H = output (Surface/mode) size, not the game size; --expose-wayland keeps gamescope's socket for KMS; XWayland (count 1) serves wine's X11.
            command = wrapWithGamescope(command);
        }

        return command;
    }

    /** Prefix {@code command} with the gamescope wrapper used for guest launches. */
    /**
     * GStreamer's OpenSL ES sink fails to load on Android 16 ("dlopen failed: cannot locate symbol
     * OpenSSL_add_all_algorithms referenced by /system/lib64/libsqlite.so"), and it was tried again in every
     * session that started a media pipeline. Wine's GStreamer pipelines decode into appsinks and never use
     * an audio sink, so the plugin has no user.
     */
    private static void removeUnloadableGstPlugin(File rootDir) {
        File plugin = new File(rootDir, "usr/lib/gstreamer-1.0/libgstopensles.so");
        if (plugin.exists() && plugin.delete())
            Log.i("BionicProgramLauncher", "Removed " + plugin.getPath() + " (unused, and fails to load)");
    }

    private String wrapWithGamescope(String command) {
        gamescopeWrapped = true;
        String gamescope = environment.getContext().getFilesDir().getPath() + "/gamescope/bin/gamescope";
        linkReshadeShaders();
        File home = new File(environment.getContext().getFilesDir(), "imagefs/home/xuser");
        try {
            if (GamescopeSettings.syncCompositeCursorScript(container, home))
                Log.i("BionicProgramLauncher", "gamescope composite cursor script in place");
        }
        catch (Exception e) {
            Log.w("BionicProgramLauncher", "gamescope composite cursor script: " + e.getMessage());
        }
        // HDR output is asked for only when the container asks AND the panel reports HDR types.
        Display.HdrCapabilities hdrCaps = PluviaApp.getDisplayHdrCapabilities();
        final boolean hdr = isHdrSession(hdrCaps);
        setGndrmHdrEnv(hdr, hdrCaps);
        // No --hdr-itm-enabled: inverse tone mapping is for SDR input and forces full composition on every
        // frame.
        // The effect the QuickMenu last chose is applied here too, so a relaunch keeps it. A path the
        // manifest no longer lists is dropped rather than handed to gamescope as a missing file.
        String reshade = container != null ? container.getExtra(GamescopeSettings.EXTRA_RESHADE, "") : "";
        if (!reshade.isEmpty() && !manifestShaders(environment.getContext()).contains(reshade)) reshade = "";
        return gamescope + " --backend drm --expose-wayland"
                + (hdr ? " --hdr-enabled" : "")
                + (reshade.isEmpty() ? "" : " --reshade-effect " + reshade)
                + GamescopeSettings.scalerArg(container)
                + GamescopeSettings.forceGrabCursorArg(container)
                + gamescopeModeGeometry() + " -- " + command;
    }

    /** The effect paths `all_shaders.json` lists, as staged in `<files>/reshade`. */
    private static java.util.Set<String> manifestShaders(Context context) {
        java.util.Set<String> paths = new java.util.HashSet<>();
        try {
            java.io.File manifest = new java.io.File(context.getFilesDir(), "reshade/all_shaders.json");
            org.json.JSONArray entries = new org.json.JSONArray(FileUtils.readString(manifest));
            for (int i = 0; i < entries.length(); i++) {
                org.json.JSONObject entry = entries.optJSONObject(i);
                if (entry == null) continue;
                String path = entry.optString("path");
                if (!path.isEmpty()) paths.add(path);
            }
        }
        catch (Exception e) {
            Log.w("BionicProgramLauncher", "ReShade manifest unreadable: " + e.getMessage());
        }
        return paths;
    }

    /**
     * Copy each pack under `assets/reshade` to `<files>/reshade/Shaders/<pack>` and the manifest to
     * the root, the layout gamescope resolves an effect path against. The staged copy is rebuilt every
     * launch so it cannot drift from the APK.
     */
    public static void stageReshadeShaders(Context context, File root) {
        // The staged copy can only drift from the APK when the APK changes, so key it on the install
        // time instead of deleting and re-copying every shader pack on every gamescope launch.
        File stamp = new File(root, ".staged");
        String stampValue;
        try {
            stampValue = String.valueOf(context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).lastUpdateTime);
        }
        catch (Exception e) {
            stampValue = "";
        }
        if (!stampValue.isEmpty() && stamp.isFile() && new File(root, "all_shaders.json").isFile()
                && stampValue.equals(FileUtils.readString(stamp).trim())) {
            return;
        }
        // The APK is the source of truth: a shader removed from it must disappear on device too.
        if (root.exists()) FileUtils.delete(root);
        root.mkdirs();
        try {
            String[] entries = context.getAssets().list("reshade");
            if (entries == null) return;
            for (String entry : entries) {
                // copy() appends the asset's own name only when the destination is a directory
                // already, so each destination is built rather than left to it.
                if (FileUtils.isDirectory(context, "reshade/" + entry))
                    FileUtils.copy(context, "reshade/" + entry, new File(new File(root, "Shaders"), entry));
                else FileUtils.copy(context, "reshade/" + entry, new File(root, entry));
            }
            if (!stampValue.isEmpty()) FileUtils.writeString(stamp, stampValue);
        }
        catch (java.io.IOException e) {
            Log.w("BionicProgramLauncher", "ReShade staging failed: " + e.getMessage());
        }
    }

    /**
     * Stage the bundled ReShade shaders and point the container home at them. gamescope resolves an
     * effect name against `$HOME/.local/share/gamescope/reshade/Shaders`, and `$HOME` is the shared
     * `home/xuser` link, so the shaders are copied out of the APK once per launch and only the link
     * varies by container.
     */
    private void linkReshadeShaders() {
        Context context = environment.getContext();
        File shaders = new File(context.getFilesDir(), "reshade");
        stageReshadeShaders(context, shaders);
        File target = new File(new File(context.getFilesDir(), "imagefs/home/xuser"), ".local/share/gamescope/reshade");
        try {
            File parent = target.getParentFile();
            if (parent != null) parent.mkdirs();
            if (java.nio.file.Files.isSymbolicLink(target.toPath()) || target.isFile())
                target.delete();
            else if (target.isDirectory())
                com.winlator.core.FileUtils.delete(target);
            com.winlator.core.FileUtils.symlink(shaders.getAbsolutePath(), target.getPath());
            Log.i("BionicProgramLauncher", "ReShade shaders linked from " + shaders);
        }
        catch (Exception e) {
            Log.w("BionicProgramLauncher", "ReShade shader link failed: " + e.getMessage());
        }
    }

    /** HDR output is ours to ask for only when the container asks AND the panel reports HDR types. */
    private boolean isHdrSession() {
        return container != null && container.isHdrEnabled() && PluviaApp.getDisplayHdrCapabilities() != null;
    }

    /** Same test, against a capability read the caller already has. */
    private boolean isHdrSession(Display.HdrCapabilities hdrCaps) {
        return container != null && container.isHdrEnabled() && hdrCaps != null;
    }

    /** Set the daemon's HDR-output intent and the panel luminances in this process's environment. */
    private static void setGndrmHdrEnv(boolean hdr, Display.HdrCapabilities caps) {
        try {
            Os.setenv("GNDRM_HDR", hdr ? "1" : "0", true);
            if (hdr && caps != null) {
                Os.setenv("GNDRM_HDR_MAX_NITS", Float.toString(caps.getDesiredMaxLuminance()), true);
                Os.setenv("GNDRM_HDR_FALL_NITS", Float.toString(caps.getDesiredMaxAverageLuminance()), true);
                Os.setenv("GNDRM_HDR_MIN_NITS", Float.toString(caps.getDesiredMinLuminance()), true);
            }
        }
        catch (Exception ignored) {
            // The daemon reads the variable defensively; a failure leaves SDR output.
        }
    }

    /** " -W <w> -H <h> -w <w> -h <h>": -W/-H from the container's output resolution (the container screen size when Off, the panel when Device's), -w/-h from the container screen size; either pair omitted if unknown. */
    private String gamescopeModeGeometry() {
        int[] containerSize = gamescopeNestedSize();
        StringBuilder args = new StringBuilder(GamescopeSettings.outputGeometryArg(container));
        if (containerSize != null) args.append(" -w ").append(containerSize[0]).append(" -h ").append(containerSize[1]);
        return args.toString();
    }

    /** The container's screen size — the nested (-w/-h) geometry of a gamescope session — or null if unreadable. */
    private int[] gamescopeNestedSize() {
        return AppUtils.parseScreenSize(container != null ? container.getScreenSize() : null);
    }

    /** The panel's real pixel size, or null if unreadable; only the shim seed's last-resort fallback. */
    private static int[] displaySize() {
        int[] nativeSize = AppUtils.parseScreenSize(PluviaApp.getNativeDisplaySize());
        if (nativeSize != null) return nativeSize;
        return AppUtils.parseScreenSize(PluviaApp.getDefaultScreenSize());
    }

    private void extractEmulatorsDlls() {
        Context context = environment.getContext();
        File rootDir = environment.getImageFs().getRootDir();
        File system32dir = new File(rootDir + "/home/xuser/.wine/drive_c/windows/system32");
        boolean containerDataChanged = false;

        ImageFs imageFs = ImageFs.find(context);

        String fexcoreVersion = container.getFEXCoreVersion();

        Log.d("Extraction", "fexcoreVersion in use: " + fexcoreVersion);

        ContentProfile fexprofile = contentsManager.getProfileByEntryName("fexcore-" + fexcoreVersion);
        if (fexprofile != null) {
            contentsManager.applyContent(fexprofile);
        } else {
            Log.d("Extraction", "Extracting fexcoreVersion: " + fexcoreVersion);
            SharedComponents.extractAndLink(environment.getContext(), "fexcore-" + fexcoreVersion, TarCompressorUtils.Type.ZSTD, "fexcore/fexcore-" + fexcoreVersion + ".tzst", system32dir, null);
        }
        container.putExtra("fexcoreVersion", fexcoreVersion);

        containerDataChanged = true;
        if (containerDataChanged) container.saveData();
    }

    /** TLS trust settings Wine and native TLS stacks need to verify servers (Steam, EOS, winhttp...). */
    private static void putTlsEnvVars(EnvVars envVars, File rootDir) {
        envVars.put("OPENSSL_CONF", rootDir.getPath() + "/usr/etc/tls/openssl.cnf");
        envVars.put("SSL_CERT_FILE", rootDir.getPath() + "/usr/etc/tls/cert.pem");
        envVars.put("SSL_CERT_DIR", rootDir.getPath() + "/usr/etc/tls/certs");
        // Wine's crypt32 imports this bundle into the Windows ROOT certificate store. Without it
        // the store only holds Wine's built-in Microsoft roots: Android 14+ moved the system CAs
        // to an APEX path Wine does not scan, so TLS verification fails for anything that trusts
        // via the Windows store (e.g. the EOS SDK's websockets, winhttp/wininet callers).
        envVars.put("WINE_ADDITIONAL_CERTS_DIR", rootDir.getPath() + "/usr/etc/tls/cert.pem");
    }

    /** DNS server and network-adapter settings this Wine build needs to reach the network on Android. */
    private static void putNetworkEnvVars(Context context, EnvVars envVars) {
        String primaryDNS = "8.8.4.4";
        ConnectivityManager connectivityManager = (ConnectivityManager) context.getSystemService(Service.CONNECTIVITY_SERVICE);
        // The active network can drop between calls, and getLinkProperties() is then null; that used to crash the launch.
        android.net.Network activeNetwork = connectivityManager != null ? connectivityManager.getActiveNetwork() : null;
        android.net.LinkProperties linkProperties = activeNetwork != null ? connectivityManager.getLinkProperties(activeNetwork) : null;
        if (linkProperties != null) {
            ArrayList<InetAddress> dnsServers = new ArrayList<>(linkProperties.getDnsServers());

            // Check if the dnsServers list is not empty before getting an item
            if (!dnsServers.isEmpty()) {
                InetAddress selectedDNS = dnsServers.get(0);
                for (InetAddress dnsServer : dnsServers) {
                    if (dnsServer instanceof Inet4Address) {
                        selectedDNS = dnsServer;
                        break;
                    }
                }
                primaryDNS = selectedDNS.getHostAddress();
            }
        }
        envVars.put("ANDROID_RESOLV_DNS", primaryDNS);
        envVars.put("WINE_NEW_NDIS", "1");
    }

    private static String dnsV4MappedPreload(Context context) {
        String path = context.getApplicationInfo().nativeLibraryDir + "/libgamenative_dns_v4mapped.so";
        return new File(path).exists() ? path : null;
    }

    public String execShellCommand(String command) {
        return execShellCommand(command, true);
    }

    public String execShellCommand(String command, boolean includeStderr) {
        return execShellCommand(command, includeStderr, null, null);
    }

    public String execShellCommand(String command, boolean includeStderr, EnvVars extraEnv, String[] unsetEnv) {
        Context context = environment.getContext();
        ImageFs imageFs = ImageFs.find(context);
        File rootDir = imageFs.getRootDir();
        EnvVars envVars = new EnvVars();

        envVars.put("HOME", imageFs.home_path);
        envVars.put("USER", ImageFs.USER);
        envVars.put("TMPDIR", imageFs.getRootDir().getPath() + "/tmp");
        envVars.put("DISPLAY", ":0");

        String winePath = imageFs.getWinePath() + "/bin";

        Log.d("BionicProgramLauncherComponent", "WinePath is " + winePath);

        envVars.put("PATH", winePath + ":" + rootDir.getPath() + "/usr/bin");
        envVars.put("REDIRECT_EXEC__PROC_SELF_EXE", winePath + "/wine");

        String ldLibraryPath = rootDir.getPath() + "/usr/lib" + ":" + "/system/lib64";
        ldLibraryPath += ":" + imageFs.getWinePath() + "/lib";
        envVars.put("LD_LIBRARY_PATH", ldLibraryPath);
        envVars.put("ANDROID_SYSVSHM_SERVER", rootDir.getPath() + UnixSocketConfig.SYSVSHM_SERVER_PATH);
        envVars.put("WINE_NO_DUPLICATE_EXPLORER", "1");
        envVars.put("PREFIX", rootDir.getPath() + "/usr");
        envVars.put("WINE_DISABLE_FULLSCREEN_HACK", "1");
        envVars.put("SteamGameId", "0");
        // Shell commands also run networked programs (the steamhost CEG pass runs steam.exe, which must
        // sign in to Steam), so they need the same DNS and TLS setup as a game launch. Without it steam.exe
        // never got past "signing in" and steamhost gave up after its own timeout.
        putTlsEnvVars(envVars, rootDir);
        putNetworkEnvVars(context, envVars);

        String ld_preload = "";
        String sysvPath = imageFs.getLibDir() + "/libandroid-sysvshm.so";
        String replacePath = resolveLibredirectPreload(imageFs);

        if (new File(sysvPath).exists()) ld_preload += sysvPath;

        if (replacePath != null) ld_preload += (ld_preload.isEmpty() ? "" : ":") + replacePath;

        String dnsV4MappedPath = dnsV4MappedPreload(context);
        if (dnsV4MappedPath != null) ld_preload += (ld_preload.isEmpty() ? "" : ":") + dnsV4MappedPath;

        envVars.put("LD_PRELOAD", ld_preload);

        if (this.envVars != null) envVars.putAll(this.envVars);
        try {
            ContainerOverlay.applyBionicLaunchEnv(context, container, envVars);
        }
        catch (IllegalStateException e) {
            Log.e("BionicProgramLauncherComponent", e.getMessage());
            return "";
        }
        if (extraEnv != null) envVars.putAll(extraEnv);
        if (unsetEnv != null) for (String name : unsetEnv) envVars.remove(name);

        // Never gamescope-wrap shell commands (wineserver -k, winetricks, ...): they run wine directly with this method's env.
        String finalCommand = getFinalCommand(winePath, envVars, command, false);

        Log.d("BionicProgramLauncherComponent", "Shell command is " + finalCommand);
        return ProcessHelper.execWithOutput(finalCommand, envVars.toStringArray(),
                workingDir != null ? workingDir : imageFs.getRootDir(), includeStderr);
    }

    public void restartWineServer() {
        ProcessHelper.terminateAllWineProcesses();
        pid = execGuestProgram();
        Log.d("BionicProgramLauncherComponent", "Wine restarted successfully");

    }
}
