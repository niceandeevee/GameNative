package com.winlator.container;

import android.content.Context;
import android.util.Log;

import com.winlator.contents.ContentsManager;
import com.winlator.core.FileUtils;
import com.winlator.core.WineInfo;

import java.io.File;
import java.nio.file.StandardCopyOption;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;

public final class ContainerOverlayMigrator {
    private static final String TAG = "ContainerOverlayMigrator";
    private static final String LEGACY_DEDUPE_EXTRA = "dedupeVersion";
    static final String[] PRUNE_ROOTS = {
            "drive_c/windows",
            "drive_c/Program Files",
            "drive_c/Program Files (x86)",
            "drive_c/ProgramData",
    };

    public static class Result {
        public int filesPruned;
        public long bytesFreed;
        public int filesKept;
        public boolean completed;

        @Override
        public String toString() {
            return "filesPruned=" + filesPruned + " bytesFreed=" + bytesFreed +
                   " filesKept=" + filesKept + " completed=" + completed;
        }
    }

    private ContainerOverlayMigrator() {}

    public static boolean migrateIfNeeded(Context context, ContentsManager contentsManager, Container container) {
        try {
            if (context == null || container == null || container.getRootDir() == null) return true;
            if (!ContainerOverlay.isEligible(container)) return true;
            boolean thin = !container.getBasePrefix().isEmpty();
            if (!thin && !ContainerOverlay.bionicLibFile(context).isFile()) {
                Log.e(TAG, "Overlay library missing, container " + container.id + " stays a full prefix");
                return true;
            }

            File baseWine = BasePrefix.ensure(context, contentsManager, container.getWineVersion());
            if (baseWine == null) {
                Log.e(TAG, "No base prefix for " + container.getWineVersion() + ", container " + container.id);
                return !thin;
            }

            if (!thin) {
                ContainerOverlay.splash("Migrating Wine prefix...");
                migrate(container, baseWine, protonLibDirs(context, contentsManager, container.getWineVersion()));
                return true;
            }

            ContainerFiles.markOpaque(new File(container.getRootDir(), ".wine"), ContainerFiles.DOSDEVICES);
            String basePath = ContainerOverlay.canonicalHostPath(baseWine);
            if (!basePath.equals(container.getBasePrefix())) {
                refreshSkeleton(new File(container.getRootDir(), ".wine"), baseWine, new File(container.getBasePrefix()));
                container.setBasePrefix(basePath);
                container.saveData();
            }
        }
        catch (Throwable t) {
            Log.w(TAG, "migrateIfNeeded failed", t);
        }
        return true;
    }

    static final String USER_HIVE = "user.reg";
    static final String PREVIOUS_SUFFIX = ".prev";

    /**
     * What Wine sets a prefix up from, for the Proton that [baseWine] belongs to, or null when it can't be told (only
     * our own builds say what they were built from): the source version, the prefix pack, wine.inf, and a number that
     * rises when one of our changes alters what a DLL registers.
     */
    static String prefixSource(File baseWine) {
        File share = new File(protonOf(baseWine), "share/wine");
        String build = readText(new File(share, "build-commit"));
        int patches = build != null ? build.indexOf(" + GameNative tools/proton") : -1;
        String inf = sha256(new File(protonOf(baseWine), WINE_INF));
        // The hash of the pack as published: ours is packed anew to unpack faster.
        String pack = readText(new File(share, "prefix-pack.sha256"));
        if (pack == null) pack = sha256(new File(protonOf(baseWine), "prefixPack.txz"));
        if (patches <= 0 || inf == null || pack == null) return null;
        String number = readText(new File(share, "prefix-number"));
        return build.substring(0, patches) + "|" + pack + "|" + inf + "|" + (number != null ? number : "0");
    }

    /** The folder of the Proton whose base prefix [baseWine] is: <proton>/base_prefix/.wine. */
    private static File protonOf(File baseWine) {
        File dir = baseWine.getAbsoluteFile().getParentFile();
        return dir != null && dir.getParentFile() != null ? dir.getParentFile() : baseWine;
    }

    private static String readText(File file) {
        if (!file.isFile()) return null;
        try {
            String text = new String(Files.readAllBytes(file.toPath()), java.nio.charset.StandardCharsets.UTF_8).trim();
            return text.isEmpty() ? null : text;
        }
        catch (IOException e) {
            return null;
        }
    }

    private static String sha256(File file) {
        if (!file.isFile()) return null;
        try (java.io.InputStream in = Files.newInputStream(file.toPath())) {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[1 << 16];
            int n;
            while ((n = in.read(buffer)) > 0) digest.update(buffer, 0, n);
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest()) hex.append(String.format("%02x", b & 0xff));
            return hex.toString();
        }
        catch (IOException | java.security.NoSuchAlgorithmException e) {
            return null;
        }
    }

    private static final String WINE_INF = "share/wine/wine.inf";
    private static final String UPDATE_STAMP = ".update-timestamp";

    /**
     * Wine runs its prefix update (18 s) when wine.inf has another date than the last time, which an install always
     * gives it. With the same source the result is already there: note the new date, if the last update did run.
     */
    static boolean keepUpdateStamp(File upperWine, File baseWine, File previousBaseWine) {
        File stamp = new File(upperWine, UPDATE_STAMP);
        long previous = new File(protonOf(previousBaseWine), WINE_INF).lastModified() / 1000;
        long current = new File(protonOf(baseWine), WINE_INF).lastModified() / 1000;
        if (current == 0 || !String.valueOf(previous).equals(readText(stamp))) return false;
        return FileUtils.writeString(stamp, current + "\n");
    }

    static void refreshSkeleton(File upperWine, File baseWine, File previousBaseWine) throws IOException {
        String source = prefixSource(baseWine);
        boolean sameSource = source != null && source.equals(prefixSource(previousBaseWine));
        ContainerOverlay.copyTree(new File(baseWine, ContainerFiles.DOSDEVICES), new File(upperWine, ContainerFiles.DOSDEVICES), true);
        for (String name : ContainerOverlay.REGISTRY_FILES) {
            File src = new File(baseWine, name);
            File dst = new File(upperWine, name);
            if (!src.isFile()) continue;
            // user.reg holds what games stored in HKCU (Unity PlayerPrefs, settings, saves): keep it.
            if (USER_HIVE.equals(name) && dst.isFile()) continue;
            // Same starting point in both bases: nothing to update, and installed programs keep their entries.
            if (dst.isFile() && (sameSource || FileUtils.contentEquals(src, new File(previousBaseWine, name)))) continue;
            if (dst.isFile()) Files.copy(dst.toPath(), new File(upperWine, name + PREVIOUS_SUFFIX).toPath(), StandardCopyOption.REPLACE_EXISTING);
            Files.copy(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        dropStaleBuiltins(upperWine, baseWine);
        if (sameSource && keepUpdateStamp(upperWine, baseWine, previousBaseWine))
            Log.i(TAG, "Same Wine setup as before in " + upperWine + ", no prefix update needed");
    }

    static final String[] BUILTIN_DIRS = {"drive_c/windows/system32", "drive_c/windows/syswow64"};
    private static final byte[] BUILTIN_MARKER = "Wine builtin DLL".getBytes();

    static int dropStaleBuiltins(File upperWine, File baseWine) {
        int dropped = 0;
        for (String dir : BUILTIN_DIRS) {
            File[] files = new File(upperWine, dir).listFiles();
            if (files == null) continue;
            for (File file : files) {
                if (!file.isFile()) continue;
                String rel = dir + "/" + file.getName();
                if (ContainerFiles.isAppManaged(rel) || !new File(baseWine, rel).isFile()) continue;
                if (!isWineBuiltin(file)) continue;
                if (file.delete()) dropped++;
            }
        }
        if (dropped > 0) Log.i(TAG, "Dropped " + dropped + " stale Wine builtins from " + upperWine);
        return dropped;
    }

    static boolean isWineBuiltin(File file) {
        String name = file.getName().toLowerCase();
        if (name.endsWith(".json") || name.endsWith(".nls") || name.endsWith(".inf")) return true;
        try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
            byte[] head = new byte[4096];
            int n = in.read(head);
            if (n < 2 || head[0] != 'M' || head[1] != 'Z') return false;
            outer:
            for (int i = 0; i + BUILTIN_MARKER.length <= n; i++) {
                for (int j = 0; j < BUILTIN_MARKER.length; j++) {
                    if (head[i + j] != BUILTIN_MARKER[j]) continue outer;
                }
                return true;
            }
        }
        catch (IOException e) {
            return false;
        }
        return false;
    }

    public static Result migrate(Container container, File baseWine, List<File> protonLibDirs) {
        File upper = new File(container.getRootDir(), ".wine");
        Result result = prune(upper, baseWine, protonLibDirs);
        Log.i(TAG, "Overlay migration for container " + container.id + ": " + result);
        if (result.completed) {
            ContainerFiles.deleteRecursively(new File(container.getRootDir(), ".cache/original_dlls"));
            new File(upper, ContainerOverlay.OVERLAY_DIR).mkdirs();
            ContainerFiles.markOpaque(upper, ContainerFiles.DOSDEVICES);
            container.setBasePrefix(ContainerOverlay.canonicalHostPath(baseWine));
            container.putExtra(LEGACY_DEDUPE_EXTRA, null);
            container.saveData();
        }
        return result;
    }

    static Result prune(File upper, File baseWine, List<File> protonLibDirs) {
        final Result result = new Result();
        final Path upperRoot = upper.toPath();
        final Path baseRoot = baseWine.toPath();
        try {
            for (String root : PRUNE_ROOTS) {
                Path start = upperRoot.resolve(root);
                if (!Files.isDirectory(start, LinkOption.NOFOLLOW_LINKS)) continue;
                Files.walkFileTree(start, new SimpleFileVisitor<Path>() {
                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                        if (!attrs.isRegularFile()) return FileVisitResult.CONTINUE;
                        String rel = upperRoot.relativize(file).toString();
                        if (ContainerFiles.isAppManaged(rel)) {
                            result.filesKept++;
                            return FileVisitResult.CONTINUE;
                        }
                        Path baseFile = baseRoot.resolve(rel);
                        BasicFileAttributes baseAttrs;
                        try {
                            baseAttrs = Files.readAttributes(baseFile, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                        }
                        catch (IOException e) {
                            baseAttrs = null;
                        }
                        if (baseAttrs == null || !baseAttrs.isRegularFile()) {
                            result.filesKept++;
                            return FileVisitResult.CONTINUE;
                        }
                        int links = linkCount(file);
                        boolean prunable = (links > 1 && isLinkedInto(file, protonLibDirs))
                                || (attrs.size() == baseAttrs.size() && FileUtils.contentEquals(file.toFile(), baseFile.toFile()));
                        if (!prunable) {
                            result.filesKept++;
                            return FileVisitResult.CONTINUE;
                        }
                        try {
                            Files.delete(file);
                            result.filesPruned++;
                            if (links <= 1) result.bytesFreed += attrs.size();
                        }
                        catch (IOException e) {
                            result.filesKept++;
                        }
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFileFailed(Path file, IOException exc) {
                        return FileVisitResult.CONTINUE;
                    }
                });
            }
            result.completed = true;
        }
        catch (IOException e) {
            result.completed = false;
        }
        return result;
    }

    static List<File> protonLibDirs(Context context, ContentsManager contentsManager, String wineVersion) {
        List<File> dirs = new ArrayList<>();
        WineInfo wineInfo = WineInfo.fromIdentifier(context, contentsManager, wineVersion);
        if (wineInfo.path == null || wineInfo.path.isEmpty()) return dirs;
        File wineLib = new File(wineInfo.path, "lib/wine");
        dirs.add(new File(wineLib, "aarch64-windows"));
        dirs.add(new File(wineLib, "x86_64-windows"));
        dirs.add(new File(wineLib, "i386-windows"));
        return dirs;
    }

    private static boolean isLinkedInto(Path file, List<File> dirs) {
        if (dirs == null) return false;
        String name = file.getFileName().toString();
        for (File dir : dirs) {
            Path candidate = new File(dir, name).toPath();
            try {
                if (Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS) && Files.isSameFile(candidate, file)) return true;
            }
            catch (IOException ignored) {
            }
        }
        return false;
    }

    private static int linkCount(Path file) {
        try {
            return ((Number) Files.getAttribute(file, "unix:nlink", LinkOption.NOFOLLOW_LINKS)).intValue();
        }
        catch (Throwable t) {
            return 1;
        }
    }
}
