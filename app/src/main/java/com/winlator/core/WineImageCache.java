package com.winlator.core;

import java.io.File;
import java.util.Arrays;
import java.util.Comparator;

/**
 * The folder where the tuned Proton keeps large DLLs laid out for sharing between processes (tools/proton,
 * patch 0024). Every file can be made again, so it lives in the app's cache folder, which Android may empty.
 */
public final class WineImageCache {
    static final long MAX_BYTES = 2L * 1024 * 1024 * 1024;
    static final long MAX_AGE_MS = 30L * 24 * 60 * 60 * 1000;

    private WineImageCache() {}

    /** Creates the folder and removes what is old or left over from an earlier session. Null if it can't be used. */
    public static File prepare(File cacheDir) {
        File dir = new File(cacheDir, "wine-images");
        if (!dir.isDirectory() && !dir.mkdirs()) return null;
        File[] files = dir.listFiles();
        if (files == null) return null;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed());
        long oldest = System.currentTimeMillis() - MAX_AGE_MS;
        long total = 0;
        for (File file : files) {
            String name = file.getName();
            // Notes on which process has a DLL loaded, and unfinished files: only valid while that session runs.
            boolean leftover = name.endsWith(".pid") || name.endsWith(".tmp");
            if (!leftover) total += file.length();
            if (leftover || file.lastModified() < oldest || total > MAX_BYTES) file.delete();
        }
        return dir;
    }
}
