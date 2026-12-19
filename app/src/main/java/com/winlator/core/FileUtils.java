package com.winlator.core;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.net.Uri;
import android.os.Environment;
import android.os.StatFs;
import android.system.ErrnoException;
import android.system.Os;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Stack;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public abstract class FileUtils {
    public static byte[] read(Context context, String assetFile) {
        try (InputStream inStream = context.getAssets().open(assetFile)) {
            return StreamUtils.copyToByteArray(inStream);
        }
        catch (IOException e) {
            return null;
        }
    }

    public static byte[] read(File file) {
        try (InputStream inStream = new BufferedInputStream(new FileInputStream(file))) {
            return StreamUtils.copyToByteArray(inStream);
        }
        catch (IOException e) {
            return null;
        }
    }

    public static String readString(Context context, String assetFile) {
        return new String(read(context, assetFile), StandardCharsets.UTF_8);
    }

    public static String readString(File file) {
        return new String(read(file), StandardCharsets.UTF_8);
    }

    public static String readString(Context context, Uri uri) {
        StringBuilder sb = new StringBuilder();
        try (InputStream inputStream = context.getContentResolver().openInputStream(uri);
             BufferedReader reader = new BufferedReader(new InputStreamReader(inputStream))) {
            String line;
            while ((line = reader.readLine()) != null) sb.append(line);
            return sb.toString();
        }
        catch (IOException e) {
            return null;
        }
    }

    public static boolean write(File file, byte[] data) {
        if (file.exists()) file.delete();
        try (OutputStream os = new FileOutputStream(file)) {
            os.write(data, 0, data.length);
            return true;
        }
        catch (IOException e) {
            e.printStackTrace();
        }
        return false;
    }

    public static boolean writeString(File file, String data) {
        // Ensure parent directory exists
        File parentDir = file.getParentFile();
        if (parentDir != null && !parentDir.exists()) {
            parentDir.mkdirs();
        }

        // Create temporary file in same directory
        File tempFile = createTempFile(parentDir != null ? parentDir : file.getAbsoluteFile().getParentFile(),
                                        getBasename(file.getPath()));

        boolean success = false;
        try (BufferedWriter bw = new BufferedWriter(new FileWriter(tempFile))) {
            bw.write(data);
            bw.flush();
            success = true;
        }
        catch (IOException e) {
            e.printStackTrace();
            // Clean up temp file on failure
            tempFile.delete();
            return false;
        }

        // Atomically replace original file with temp file
        if (success) {
            try {
                // Atomic move - replaces target if it exists
                Files.move(tempFile.toPath(), file.toPath(),
                          StandardCopyOption.ATOMIC_MOVE,
                          StandardCopyOption.REPLACE_EXISTING);
                return true;
            }
            catch (IOException e) {
                Log.e("FileUtils", "Failed to atomically move temp file: " + e);
                tempFile.delete();
                return false;
            }
        }

        return false;
    }

    public static void symlink(File linkTarget, File linkFile) {
        symlink(linkTarget.getAbsolutePath(), linkFile.getAbsolutePath());
    }

    public static void symlink(String linkTarget, String linkFile) {
        try {
            (new File(linkFile)).delete();
            Os.symlink(linkTarget, linkFile);
        }
        catch (ErrnoException e) {
            Log.e("FileUtils", "Failed to symlink: " + e);
        }
    }

    public static boolean isSymlink(File file) {
        return Files.isSymbolicLink(file.toPath());
    }

    public static boolean isSameFile(File a, File b) {
        try {
            return Files.isSameFile(a.toPath(), b.toPath());
        }
        catch (IOException e) {
            return false;
        }
    }

    /**
     * Deletes a file, a symlink (never followed) or a whole directory tree. Best effort: an entry
     * that can't be removed doesn't stop the rest from going, and a directory without write or
     * search permission (as Wine prefixes and game installs can leave) is made writable and tried
     * again. Returns true only when nothing is left at the path.
     */
    public static boolean delete(File targetFile) {
        if (targetFile == null) return false;
        if (targetFile.isDirectory() && !isSymlink(targetFile)) clear(targetFile);
        if (targetFile.delete()) return true;
        File parent = targetFile.getParentFile();
        if (parent != null) {
            // Removing an entry needs write permission on the directory holding it.
            parent.setWritable(true, true);
            parent.setExecutable(true, true);
            if (targetFile.delete()) return true;
        }
        return !targetFile.exists() && !isSymlink(targetFile);
    }

    /** Empties a directory, best effort as [delete]; true when every entry went. */
    public static boolean clear(File targetFile) {
        if (targetFile == null) return false;
        if (!targetFile.isDirectory()) return true;
        File[] files = targetFile.listFiles();
        if (files == null) {
            // Unreadable directory: make it listable and try once more.
            targetFile.setReadable(true, true);
            targetFile.setExecutable(true, true);
            files = targetFile.listFiles();
        }
        if (files == null) return false;
        targetFile.setWritable(true, true);
        boolean allDeleted = true;
        for (File file : files) {
            if (!delete(file)) allDeleted = false;
        }
        return allDeleted;
    }

    public static boolean isEmpty(File targetFile) {
        if (targetFile == null) return true;
        if (targetFile.isDirectory()) {
            String[] files = targetFile.list();
            return files == null || files.length == 0;
        }
        else return targetFile.length() == 0;
    }

    /**
     * Copies [source] to [target] unless target already is an untouched copy (same length and
     * mtime as the source). The copy takes the source's mtime, so the next call can skip it; a
     * target modified since gets a new mtime and is copied again.
     */
    public static boolean copyIfChanged(File source, File target) {
        if (!source.isFile()) return false;
        if (target.isFile()) {
            // A hardlink to the source shares its length and mtime but must still become its own copy;
            // writing through it would also corrupt the source.
            boolean sameFile;
            try {
                sameFile = java.nio.file.Files.isSameFile(source.toPath(), target.toPath());
            }
            catch (IOException e) {
                sameFile = false;
            }
            if (sameFile) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
            }
            else if (target.length() == source.length() && target.lastModified() == source.lastModified()) {
                return true;
            }
        }
        if (!copy(source, target)) return false;
        //noinspection ResultOfMethodCallIgnored
        target.setLastModified(source.lastModified());
        return true;
    }

    public static boolean copy(File srcFile, File dstFile) {
        return copy(srcFile, dstFile, null);
    }

    public static boolean copy(File srcFile, File dstFile, Callback<File> callback) {
        if (isSymlink(srcFile)) return true;
        if (srcFile.isDirectory()) {
            if (!dstFile.exists() && !dstFile.mkdirs()) return false;
            if (callback != null) callback.call(dstFile);

            String[] filenames = srcFile.list();
            if (filenames != null) {
                for (String filename : filenames) {
                    if (!copy(new File(srcFile, filename), new File(dstFile, filename), callback)) {
                        return false;
                    }
                }
            }
        }
        else {
            File parent = dstFile.getParentFile();
            if (!srcFile.exists() || (parent != null && !parent.exists() && !parent.mkdirs())) return false;

            if (dstFile.exists() && !dstFile.isDirectory()) dstFile.delete();
            // transferTo may move fewer bytes than asked (on Android at most ~2 GB per call), so
            // loop until the whole file is copied; a single call silently truncated large files.
            try (FileChannel inChannel = new FileInputStream(srcFile).getChannel();
                 FileChannel outChannel = new FileOutputStream(dstFile).getChannel()) {
                long size = inChannel.size();
                long position = 0;
                while (position < size) {
                    long moved = inChannel.transferTo(position, size - position, outChannel);
                    if (moved <= 0) break;
                    position += moved;
                }
                if (position < size) return false;
            }
            catch (IOException e) {
                return false;
            }
            if (callback != null) callback.call(dstFile);
            return dstFile.exists();
        }
        return true;
    }

    public static void copy(Context context, String assetFile, File dstFile) {
        if (isDirectory(context, assetFile)) {
            if (!dstFile.isDirectory()) dstFile.mkdirs();
            try {
                String[] filenames = context.getAssets().list(assetFile);
                for (String filename : filenames) {
                    String relativePath = StringUtils.addEndSlash(assetFile)+filename;
                    if (isDirectory(context, relativePath)) {
                        copy(context, relativePath, new File(dstFile, filename));
                    }
                    else copy(context, relativePath, dstFile);
                }
            }
            catch (IOException e) {
                Log.e("FileUtils", "Failed to copy directory: " + e);
            }
        }
        else {
            if (dstFile.isDirectory()) dstFile = new File(dstFile, FileUtils.getName(assetFile));
            File parent = dstFile.getParentFile();
            if (!parent.isDirectory()) parent.mkdirs();
            if (dstFile.exists()) dstFile.delete();
            try (InputStream inStream = context.getAssets().open(assetFile);
                 BufferedOutputStream outStream = new BufferedOutputStream(new FileOutputStream(dstFile), StreamUtils.BUFFER_SIZE)) {
                StreamUtils.copy(inStream, outStream);
            }
            catch (IOException e) {
                Log.e("FileUtils", "Failed to copy file: " + e);
            }
        }
    }

    /**
     * Reads and returns the first line of {@code file} as UTF-8 text, or {@code null} if the file
     * is empty or cannot be read. The caller is responsible for any trimming or blank checks.
     * @param file The file to read.
     * @return The first line, or {@code null} if the file is empty or unreadable.
     */
    public static String readFirstLine(File file) {
        if (file == null) return null;
        try (FileInputStream fis = new FileInputStream(file)) {
            return new BufferedReader(new InputStreamReader(fis, StandardCharsets.UTF_8)).readLine();
        }
        catch (IOException e) {
            e.printStackTrace();
            return null;
        }
    }

    public static ArrayList<String> readLines(File file) {
        ArrayList<String> lines = new ArrayList<>();
        try (FileInputStream fis = new FileInputStream(file)) {
            BufferedReader reader = new BufferedReader(new InputStreamReader(fis));
            String line;
            while ((line = reader.readLine()) != null) lines.add(line);
        }
        catch (IOException e) {
            e.printStackTrace();
        }
        return lines;
    }

    public static String getName(String path) {
        if (path == null) return "";
        path = StringUtils.removeEndSlash(path);
        int index = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        return path.substring(index + 1);
    }

    public static String getBasename(String path) {
        return getName(path).replaceFirst("\\.[^\\.]+$", "");
    }

    public static String getDirname(String path) {
        if (path == null) return "";
        path = StringUtils.removeEndSlash(path);
        int index = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        return path.substring(0, index);
    }

    public static void chmod(File file, int mode) {
        // Called for every extracted file: no per-call logging (two log lines per file slowed installs).
        try {
            Os.chmod(file.getAbsolutePath(), mode);
        }
        catch (ErrnoException e) {
            Log.e("FileUtils", "Failed to chmod " + file.getAbsolutePath() + ": " + e);
        }
    }

    public static File createTempFile(File parent, String prefix) {
        File tempFile = null;
        boolean exists = true;
        while (exists) {
            tempFile = new File(parent, prefix+"-"+ UUID.randomUUID().toString().replace("-", "")+".tmp");
            exists = tempFile.exists();
        }
        return tempFile;
    }

    public static String getFilePathFromUri(Uri uri) {
        String path = null;
        if (uri.getAuthority().equals("com.android.externalstorage.documents")) {
            String[] parts = uri.getLastPathSegment().split(":");
            if (parts[0].equalsIgnoreCase("primary")) path = Environment.getExternalStorageDirectory() + "/" + parts[1];
        }
        return path;
    }

    public static boolean contentEquals(File origin, File target) {
        if (origin.length() != target.length()) return false;

        try (InputStream inStream1 = new BufferedInputStream(new FileInputStream(origin), 65536);
             InputStream inStream2 = new BufferedInputStream(new FileInputStream(target), 65536)) {
            byte[] buf1 = new byte[65536];
            byte[] buf2 = new byte[65536];
            while (true) {
                int n1 = readFully(inStream1, buf1);
                int n2 = readFully(inStream2, buf2);
                if (n1 != n2) return false;
                if (n1 <= 0) return true;
                for (int i = 0; i < n1; i++) if (buf1[i] != buf2[i]) return false;
            }
        }
        catch (IOException e) {
            return false;
        }
    }

    private static int readFully(InputStream in, byte[] buf) throws IOException {
        int total = 0;
        while (total < buf.length) {
            int n = in.read(buf, total, buf.length - total);
            if (n < 0) break;
            total += n;
        }
        return total;
    }

    public static void getSizeAsync(File file, Callback<Long> callback) {
        Executors.newSingleThreadExecutor().execute(() -> getSize(file, callback));
    }

    private static void getSize(File file, Callback<Long> callback) {
        if (file == null) return;
        if (file.isFile()) {
            callback.call(file.length());
            return;
        }

        Stack<File> stack = new Stack<>();
        stack.push(file);

        while (!stack.isEmpty()) {
            File current = stack.pop();
            File[] files = current.listFiles();
            if (files == null) continue;
            for (File f : files) {
                if (f.isDirectory()) {
                    stack.push(f);
                }
                else {
                    long length = f.length();
                    if (length > 0) callback.call(length);
                }
            }
        }
    }

    public static long getSize(AssetManager assetManager, String assetFile) {
        try (InputStream inStream = assetManager.open(assetFile)) {
            return inStream.available();
        }
        catch (IOException e) {
            return 0;
        }
    }

    public static long getSize(File file) {
        if (file == null || !file.exists()) return 0;
        if (file.isFile()) return file.length();     // fast path

        // directory walk (re-uses your callback helper)
        final long[] total = {0};
        getSize(file, size -> total[0] += size);
        return total[0];
    }

    public static long getInternalStorageSize() {
        File dataDir = Environment.getDataDirectory();
        StatFs stat = new StatFs(dataDir.getPath());
        long blockSize = stat.getBlockSizeLong();
        long totalBlocks = stat.getBlockCountLong();
        return totalBlocks * blockSize;
    }

    public static boolean isDirectory(Context context, String assetFile) {
        try {
            String[] files = context.getAssets().list(assetFile);
            return files != null && files.length > 0;
        }
        catch (IOException e) {
            return false;
        }
    }

    public static String toRelativePath(String basePath, String fullPath) {
        return StringUtils.removeEndSlash((fullPath.startsWith("/") ? "/" : "")+(new File(basePath).toURI().relativize(new File(fullPath).toURI()).getPath()));
    }

    public static int readInt(String path) {
        int result = 0;
        try {
            try (RandomAccessFile reader = new RandomAccessFile(path, "r")) {
                String line = reader.readLine();
                result = !line.isEmpty() ? Integer.parseInt(line) : 0;
            }
        }
        catch (Exception e) {
            Log.e("FileUtils", "Failed to read int: " + e);
        }
        return result;
    }

    public static String readSymlink(File file) {
        try {
            return Files.readSymbolicLink(file.toPath()).toString();
        }
        catch (IOException e) {
            return "";
        }
    }

    public static boolean extractZipFromAssets(Context context, String assetName, File destinationDir) {
        try (InputStream inputStream = context.getAssets().open(assetName);
             ZipInputStream zis = new ZipInputStream(new java.io.BufferedInputStream(inputStream, StreamUtils.BUFFER_SIZE))) {
            ZipEntry entry = zis.getNextEntry();
            while (entry != null) {
                File outFile = new File(destinationDir, entry.getName());
                if (entry.isDirectory()) {
                    if (!outFile.isDirectory()) outFile.mkdirs();
                } else {
                    File parent = outFile.getParentFile();
                    if (parent != null && !parent.isDirectory()) parent.mkdirs();
                    if (outFile.exists()) outFile.delete();
                    try (FileOutputStream fos = new FileOutputStream(outFile)) {
                        byte[] buffer = new byte[StreamUtils.BUFFER_SIZE];
                        int len;
                        while ((len = zis.read(buffer)) != -1) {
                            fos.write(buffer, 0, len);
                        }
                    }
                    chmod(outFile, 0771);
                }
                zis.closeEntry();
                entry = zis.getNextEntry();
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public static boolean extractZipFromFile(java.io.File zipFile, File destinationDir) {
        try (java.io.FileInputStream fis = new java.io.FileInputStream(zipFile);
             ZipInputStream zis = new ZipInputStream(new java.io.BufferedInputStream(fis, StreamUtils.BUFFER_SIZE))) {
            ZipEntry entry = zis.getNextEntry();
            while (entry != null) {
                File outFile = new File(destinationDir, entry.getName());
                if (entry.isDirectory()) {
                    if (!outFile.isDirectory()) outFile.mkdirs();
                } else {
                    File parent = outFile.getParentFile();
                    if (parent != null && !parent.isDirectory()) parent.mkdirs();
                    if (outFile.exists()) outFile.delete();
                    try (FileOutputStream fos = new FileOutputStream(outFile)) {
                        byte[] buffer = new byte[StreamUtils.BUFFER_SIZE];
                        int len;
                        while ((len = zis.read(buffer)) != -1) {
                            fos.write(buffer, 0, len);
                        }
                    }
                    chmod(outFile, 0771);
                }
                zis.closeEntry();
                entry = zis.getNextEntry();
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public static String readZipManifestNameFromAssets(Context context, String assetName) {
        try (InputStream inputStream = context.getAssets().open(assetName);
             ZipInputStream zis = new ZipInputStream(new java.io.BufferedInputStream(inputStream, StreamUtils.BUFFER_SIZE))) {
            ZipEntry entry = zis.getNextEntry();
            while (entry != null) {
                if (!entry.isDirectory() && entry.getName().endsWith(".json")) {
                    byte[] bytes = StreamUtils.copyToByteArray(zis);
                    try {
                        org.json.JSONObject json = new org.json.JSONObject(new String(bytes));
                        String name = json.optString("name", json.optString("libraryName", "")).trim();
                        if (!name.isEmpty()) {
                            return name;
                        }
                    } catch (org.json.JSONException ignored) {
                    }
                }
                zis.closeEntry();
                entry = zis.getNextEntry();
            }
        } catch (IOException ignored) {
        }
        return null;
    }

    public static String readZipManifestNameFromFile(java.io.File file) {
        try (java.io.FileInputStream fis = new java.io.FileInputStream(file);
             ZipInputStream zis = new ZipInputStream(new java.io.BufferedInputStream(fis, StreamUtils.BUFFER_SIZE))) {
            ZipEntry entry = zis.getNextEntry();
            while (entry != null) {
                if (!entry.isDirectory() && entry.getName().endsWith(".json")) {
                    byte[] bytes = StreamUtils.copyToByteArray(zis);
                    try {
                        org.json.JSONObject json = new org.json.JSONObject(new String(bytes));
                        String name = json.optString("name", json.optString("libraryName", "")).trim();
                        if (!name.isEmpty()) {
                            return name;
                        }
                    } catch (org.json.JSONException ignored) {
                    }
                }
                zis.closeEntry();
                entry = zis.getNextEntry();
            }
        } catch (IOException ignored) {
        }
        return null;
    }

    public static boolean writeToBinaryFile(String filename, int position, int data) {
        try (RandomAccessFile file = new RandomAccessFile(filename, "rw")) {
            file.seek(position);
            file.write(data);
            return true;
        } catch (IOException e) {
            Log.e("FileUtils", "Failed to write data " + data + " at " + position + " to " + filename);
            return false;
        }
    }
}
