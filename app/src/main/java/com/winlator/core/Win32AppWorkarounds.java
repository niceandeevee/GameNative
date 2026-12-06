package com.winlator.core;

import app.gamenative.powercontrol.ContainerAffinity;
import app.gamenative.powercontrol.PowerManager;
import com.winlator.core.envvars.EnvVars;
import com.winlator.winhandler.WinHandler;
import com.winlator.xserver.ScreenInfo;
import com.winlator.xserver.Window;
import com.winlator.xserver.XServer;
import java.util.Locale;

import timber.log.Timber;

/* loaded from: classes.dex */
public class Win32AppWorkarounds {
    private final XServer xServer;
    private volatile short taskAffinityMask;
    private volatile short taskAffinityMaskWoW64;
    // The 32-bit CPU list only when the user set it; 0 means it falls back to the default.
    private volatile short explicitTaskAffinityMaskWoW64;

    private interface DXWrapperConfigWorkaround extends Workaround {
        void setValue(String str, KeyValueSet keyValueSet);
    }

    /* JADX INFO: Access modifiers changed from: private */
    interface DXWrapperWorkaround extends Workaround {
        String getValue();
    }

    /* JADX INFO: Access modifiers changed from: private */
    interface EnvVarsWorkaround extends Workaround {
        void apply(EnvVars envVars);
    }

    /* JADX INFO: Access modifiers changed from: private */
    interface GraphicsDriverWorkaround extends Workaround {
        String getValue();
    }

    /* JADX INFO: Access modifiers changed from: private */
    interface ScreenSizeWorkaround extends Workaround {
        String getValue();
    }

    private interface WinComponentsWorkaround extends Workaround {
        void setValue(KeyValueSet keyValueSet);
    }

    /* JADX INFO: Access modifiers changed from: private */
    interface WindowWorkaround extends Workaround {
        void apply(Window window);
    }

    private interface Workaround {
    }

    private static class MultiWorkaround implements Workaround {
        private final Workaround[] list;

        public MultiWorkaround(Workaround... list) {
            this.list = list;
        }
    }

    public Win32AppWorkarounds(XServer xServer) {
        this.xServer = xServer;
    }

    public void setTaskAffinityMasks(int taskAffinityMask, int taskAffinityMaskWoW64) {
        this.taskAffinityMask = (short) taskAffinityMask;
        this.taskAffinityMaskWoW64 = (short) taskAffinityMaskWoW64;
    }

    public void setExplicitTaskAffinityMaskWoW64(int mask) {
        this.explicitTaskAffinityMaskWoW64 = (short) mask;
    }

    private void applyWorkaround(Workaround workaround) {
        // Note: Most workarounds that require activity-level changes (env vars, screen size, etc.)
        // are now handled at the container/environment setup level in XServerScreen.kt
        // This class now focuses primarily on window-level workarounds
        if (workaround instanceof WindowWorkaround) {
            // Window workarounds can still be applied here
            // They will be applied in applyWindowWorkarounds when the window is created
        }
        // Other workaround types (EnvVars, ScreenSize, DXWrapper, etc.) are now handled
        // during environment setup phase rather than at window creation time
    }

    public void applyStartupWorkarounds(String className) {
        Workaround workaround = getWorkaroundFor(className);
        if (workaround == null) {
            return;
        }
        if (workaround instanceof MultiWorkaround) {
            for (Workaround workaround2 : ((MultiWorkaround) workaround).list) {
                applyWorkaround(workaround2);
            }
            return;
        }
        applyWorkaround(workaround);
    }

    private void setProcessAffinity(Window window, int processAffinity) {
        int processId = window.getProcessId();
        String className = window.getClassName();
        WinHandler winHandler = this.xServer.getWinHandler();
        if (className.equals("steam.exe")) {
            Timber.i("Steam.exe found, not applying affinity!");
            return;
        }
        String pinnedProcessName = PowerManager.INSTANCE.getPinnedGameProcessName();
        if (PowerManager.INSTANCE.getOwnsGameAffinity() && pinnedProcessName != null
                && pinnedProcessName.equalsIgnoreCase(className)) {
            Timber.tag("PowerManager").i("Power control holds the affinity of %s, container CPU list not applied", className);
            return;
        }
        boolean pinSteam = !className.equalsIgnoreCase("explorer.exe");
        if (processId > 0 && !window.hasWoW64Property()) {
            // Proton 10 and later set no _NET_WM_WOW64, so ask the winhandler whether the process is
            // 32-bit. Only matters when a 32-bit list was set; otherwise the main list is sent at once.
            ContainerAffinity.INSTANCE.applyToWindowProcess(winHandler, processId, className,
                    this.taskAffinityMask & 0xFFFF, this.explicitTaskAffinityMaskWoW64 & 0xFFFF, applied -> {
                        if (pinSteam) pinSteamWithGame(winHandler, applied);
                        return kotlin.Unit.INSTANCE;
                    });
            return;
        }
        if (processId > 0) {
            winHandler.setProcessAffinity(processId, processAffinity);
        } else if (!className.isEmpty()) {
            winHandler.setProcessAffinity(window.getClassName(), processAffinity);
        }
        if (pinSteam) pinSteamWithGame(winHandler, processAffinity);
    }

    /**
     * Games on the real Steam client call into it over a pipe, synchronously, from their main thread.
     * Steam has no window, so it never got the container's CPU list and ran wherever the scheduler put
     * short bursts of work: the little cores. Black Ops Multiplayer's Create-a-Class screen spent ~75%
     * of each second waiting on ~250 such calls (~3 ms each, 1.15 ms of it inside Steam), which held
     * it at ~5 fps. Once the game's own window is pinned, give steam.exe the same cores. Steam itself
     * is still never pinned before the game starts (the game would inherit its mask at launch).
     */
    private volatile int steamAffinity;

    private void pinSteamWithGame(WinHandler winHandler, int processAffinity) {
        if (steamAffinity == processAffinity) return;
        steamAffinity = processAffinity;
        winHandler.setProcessAffinity("steam.exe", processAffinity);
        Timber.i("Pinned steam.exe to the game's cores (mask 0x%x)", processAffinity);
    }

    public void applyWindowWorkarounds(Window window) {
        Workaround workaround = getWorkaroundFor(window.getClassName());
        boolean canApplyProcessAffinity = false;
        if (workaround instanceof WindowWorkaround) {
            ((WindowWorkaround) workaround).apply(window);
        } else if (workaround instanceof MultiWorkaround) {
            Workaround[] workaroundArr = ((MultiWorkaround) workaround).list;
            int length = workaroundArr.length;
            int i = 0;
            while (true) {
                if (i >= length) {
                    break;
                }
                Workaround workaround2 = workaroundArr[i];
                if (!(workaround2 instanceof WindowWorkaround)) {
                    i++;
                } else {
                    ((WindowWorkaround) workaround2).apply(window);
                    break;
                }
            }
        }
        int windowGroup = window.getWMHintsValue(Window.WMHints.WINDOW_GROUP);
        if (window.isRenderable() && !window.getClassName().isEmpty() && windowGroup == window.id) {
            canApplyProcessAffinity = true;
        }
        if (canApplyProcessAffinity) {
            int processAffinity = window.isWoW64() ? this.taskAffinityMaskWoW64 : this.taskAffinityMask;
            if (processAffinity != 0) {
                setProcessAffinity(window, processAffinity);
            }
        }
    }

    private Workaround getWorkaroundFor(String className) {
        switch (className.toLowerCase(Locale.ENGLISH)) {
            default:
                return null;
        }
    }
}
