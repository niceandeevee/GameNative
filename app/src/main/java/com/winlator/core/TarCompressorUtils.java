package com.winlator.core;

import android.content.Context;
import android.content.res.AssetManager;
import android.net.Uri;
import android.util.Log;

import org.apache.commons.compress.archivers.ArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.archivers.tar.TarConstants;
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream;
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream;
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorInputStream;
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorOutputStream;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;

public abstract class TarCompressorUtils {
    public enum Type {XZ, ZSTD}

    private static void addFile(TarArchiveOutputStream tar, File file, String entryName) throws IOException {
        tar.putArchiveEntry(tar.createArchiveEntry(file, entryName));
        try (BufferedInputStream inStream = new BufferedInputStream(new FileInputStream(file), StreamUtils.BUFFER_SIZE)) {
            if (!StreamUtils.copy(inStream, tar)) throw new IOException("could not read " + file);
        }
        tar.closeArchiveEntry();
    }

    private static void addLinkFile(TarArchiveOutputStream tar, File file, String entryName) throws IOException {
        TarArchiveEntry entry = new TarArchiveEntry(entryName, TarConstants.LF_SYMLINK);
        entry.setLinkName(FileUtils.readSymlink(file));
        tar.putArchiveEntry(entry);
        tar.closeArchiveEntry();
    }

    private static void addDirectory(TarArchiveOutputStream tar, File folder, String basePath) throws IOException {
        File[] files = folder.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (FileUtils.isSymlink(file)) {
                addLinkFile(tar, file, basePath+file.getName());
            }
            else if (file.isDirectory()) {
                String entryName = basePath+file.getName() + "/";
                tar.putArchiveEntry(tar.createArchiveEntry(folder, entryName));
                tar.closeArchiveEntry();
                addDirectory(tar, file, entryName);
            }
            else addFile(tar, file, basePath+file.getName());
        }
    }

    /** Returns false (and deletes the partial output) if any file could not be added or written. */
    public static boolean compress(Type type, File file, File destination) {
        return compress(type, file, destination, 3);
    }

    public static boolean compress(Type type, File file, File destination, int level) {
        return compress(type, new File[]{file}, destination, level);
    }

    public static boolean compress(Type type, File[] files, File destination, int level) {
        try (OutputStream outStream = getCompressorOutputStream(type, destination, level);
             TarArchiveOutputStream tar = new TarArchiveOutputStream(outStream)) {
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_GNU);
            for (File file : files) {
                if (FileUtils.isSymlink(file)) {
                    addLinkFile(tar, file, file.getName());
                }
                else if (file.isDirectory()) {
                    String basePath = file.getName() + "/";
                    tar.putArchiveEntry(tar.createArchiveEntry(file, basePath));
                    tar.closeArchiveEntry();
                    addDirectory(tar, file, basePath);
                }
                else addFile(tar, file, file.getName());
            }
            tar.finish();
        }
        catch (IOException | RuntimeException e) {
            Log.e("TarCompressorUtils", "Failed to compress: " + e);
            destination.delete();
            return false;
        }
        return true;
    }

    public static boolean extract(Type type, AssetManager assetManager, String assetFile, File destination) {
        return extract(type, assetManager, assetFile, destination, null);
    }

    public static boolean extract(Type type, AssetManager assetManager, String assetFile, File destination, OnExtractFileListener onExtractFileListener) {
        try {
            return extract(type, assetManager.open(assetFile), destination, onExtractFileListener);
        }
        catch (IOException e) {
            return false;
        }
    }

    public static boolean extract(Type type, Context context, String assetFile, File destination) {
        return extract(type, context, assetFile, destination, null);
    }

    public static boolean extract(Type type, Context context, String assetFile, File destination, OnExtractFileListener onExtractFileListener) {
        try {
            return extract(type, context.getAssets().open(assetFile), destination, onExtractFileListener);
        }
        catch (IOException e) {
            return false;
        }
    }

    public static boolean extract(Type type, Context context, Uri source, File destination) {
        return extract(type, context, source, destination, null);
    }

    public static boolean extract(Type type, Context context, Uri source, File destination, OnExtractFileListener onExtractFileListener) {
        if (source == null) return false;
        try {
            if (source.toString().startsWith("/")) {
                return extract(type, new FileInputStream(source.toString()), destination, onExtractFileListener);
            } else {
            return extract(type, context.getContentResolver().openInputStream(source), destination, onExtractFileListener);
            }
        }
        catch (FileNotFoundException e) {
            return false;
        }
    }

    public static boolean extract(Type type, File source, File destination) {
        return extract(type, source, destination, null);
    }

    public static boolean extract(Type type, InputStream source, File destination) {
        return extract(type, source, destination, null);
    }

    public static boolean extract(Type type, File source, File destination, OnExtractFileListener onExtractFileListener) {
        if (source == null || !source.isFile()) return false;
        try {
            return extract(type, new BufferedInputStream(new FileInputStream(source), StreamUtils.BUFFER_SIZE), destination, onExtractFileListener);
        }
        catch (FileNotFoundException e) {
            return false;
        }
    }

    private static boolean extract(Type type, InputStream source, File destination, OnExtractFileListener onExtractFileListener) {
        if (source == null) return false;
        try (InputStream inStream = getCompressorInputStream(type, source);
             ArchiveInputStream tar = new TarArchiveInputStream(inStream)) {
            byte[] copyBuffer = new byte[StreamUtils.BUFFER_SIZE];
            // Symlinks this archive created (normalized relative paths): no later entry may be written through one.
            HashSet<String> createdLinks = new HashSet<>();
            TarArchiveEntry entry;
            while ((entry = (TarArchiveEntry)tar.getNextEntry()) != null) {
                if (!tar.canReadEntryData(entry)) continue;

                // Skip macOS metadata files (._{filename}) and __MACOSX directories
                String entryName = entry.getName();
                String fileName = new File(entryName).getName();
                if(isMacPrefixFile(entryName, fileName))
                    continue;

                if (!isSafeEntryPath(entryName, createdLinks)) {
                    Log.w("TarCompressorUtils", "Skipping entry outside the destination: " + entryName);
                    continue;
                }

                File file = new File(destination, entryName);

                if (onExtractFileListener != null) {
                    file = onExtractFileListener.onExtractFile(file, entry.getSize());
                    if (file == null) continue;
                }

                if (entry.isDirectory()) {
                    if (!file.isDirectory()) file.mkdirs();
                }
                else {
                    // Archives without explicit directory entries would otherwise fail mid-extract.
                    File parent = file.getParentFile();
                    if (parent != null && !parent.isDirectory()) parent.mkdirs();
                    if (entry.isSymbolicLink()) {
                        FileUtils.symlink(entry.getLinkName(), file.getAbsolutePath());
                        String linkPath = normalizeEntryPath(entryName);
                        if (linkPath != null && !linkPath.isEmpty()) createdLinks.add(linkPath);
                    }
                    else {
                        if (file.exists() && !file.isDirectory()) file.delete();
                        // One copy buffer per extract (not two 64 KB allocations per file); the copy already
                        // writes in 64 KB chunks, so no BufferedOutputStream is needed.
                        try (FileOutputStream outStream = new FileOutputStream(file)) {
                            if (!StreamUtils.copy(tar, outStream, copyBuffer)) return false;
                        }
                    }
                }

                // chmod follows symlinks, and a link's target may not be extracted yet (ENOENT); links carry no mode of their own
                if (!entry.isSymbolicLink()) FileUtils.chmod(file, 0771);
            }
            return true;
        }
        catch (IOException e) {
            e.printStackTrace();
            return false;
        }
    }

    /**
     * Entry paths are checked lexically, not with getCanonicalPath: the destination legitimately holds
     * symlinks the app made to other places (imagefs/home, opt/proton-*), and Wine prefixes carry absolute
     * links (dosdevices/z: -> /), so following links would reject good archives. What is rejected is a path
     * that climbs out with "..", and a path that goes through a symlink this same archive created (the
     * classic "link to /, then write link/etc/file" escape). The common case (no "..", no links yet) costs
     * one indexOf.
     */
    static boolean isSafeEntryPath(String entryName, Set<String> createdLinks) {
        if (createdLinks.isEmpty() && !entryName.contains("..")) return true;
        if (!entryName.contains("..")) {
            String normalized = normalizeEntryPath(entryName);
            // Every proper prefix (each parent directory) must not be a link the archive made.
            int slash = normalized.indexOf('/');
            while (slash >= 0) {
                if (createdLinks.contains(normalized.substring(0, slash))) return false;
                slash = normalized.indexOf('/', slash + 1);
            }
            return true;
        }
        // Walk the segments as the kernel would: every directory passed through, including one a later
        // ".." leaves again (the kernel resolves "link/.." through the link's target), must not be an
        // archive-made link, and ".." may not climb above the destination.
        ArrayDeque<String> parts = new ArrayDeque<>();
        String[] segments = entryName.split("/");
        for (int i = 0; i < segments.length; i++) {
            String part = segments[i];
            if (part.isEmpty() || part.equals(".")) continue;
            if (!parts.isEmpty() && createdLinks.contains(String.join("/", parts))) return false;
            if (part.equals("..")) {
                if (parts.isEmpty()) return false;
                parts.removeLast();
            }
            else parts.addLast(part);
        }
        return true;
    }

    /** Relative path with "", "." and ".." segments resolved, or null if it climbs above the destination. */
    static String normalizeEntryPath(String entryName) {
        // Fast path for the usual "usr/lib/x" / "./usr/lib/x" names: no segment needs resolving.
        String n = entryName;
        while (n.startsWith("./")) n = n.substring(2);
        if (!n.contains("..") && !n.contains("//") && !n.contains("/./") && !n.endsWith("/.") && !n.equals(".")) {
            int start = n.startsWith("/") ? 1 : 0;
            int end = n.endsWith("/") ? n.length() - 1 : n.length();
            return start < end ? n.substring(start, end) : "";
        }
        ArrayDeque<String> parts = new ArrayDeque<>();
        for (String part : entryName.split("/")) {
            if (part.isEmpty() || part.equals(".")) continue;
            if (part.equals("..")) {
                if (parts.isEmpty()) return null;
                parts.removeLast();
            }
            else parts.addLast(part);
        }
        return String.join("/", parts);
    }

    //! Detects Mac Prefixes - Some builds are done with Macs and it trips up extraction algorithm
    private static boolean isMacPrefixFile(String entryName, String fileName) {
        return fileName.startsWith("._") || entryName.contains("__MACOSX/");
    }

    private static InputStream getCompressorInputStream(Type type, InputStream source) throws IOException {
        if (type == Type.XZ) {
            return new XZCompressorInputStream(source);
        }
        else if (type == Type.ZSTD) {
            return new ZstdCompressorInputStream(source);
        }
        return null;
    }

    @SuppressWarnings("deprecation") // the level-taking constructors are the simplest form; behaviour is unchanged
    private static OutputStream getCompressorOutputStream(Type type, File destination, int level) throws IOException {
        if (type == Type.XZ) {
            return new XZCompressorOutputStream(new BufferedOutputStream(new FileOutputStream(destination), StreamUtils.BUFFER_SIZE), level);
        }
        else if (type == Type.ZSTD) {
            return new ZstdCompressorOutputStream(new BufferedOutputStream(new FileOutputStream(destination), StreamUtils.BUFFER_SIZE), level);
        }
        return null;
    }
}
