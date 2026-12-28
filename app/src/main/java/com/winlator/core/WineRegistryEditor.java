package com.winlator.core;

import android.util.Log;

import com.winlator.math.Mathf;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;

public class WineRegistryEditor implements Closeable {
    private final File file;
    private boolean modified = false;
    private boolean createKeyIfNotExist = true;
    private int lastParentKeyPosition = 0;
    private String lastParentKey = "";

    public static class Location {
        public final int end;
        public int mbCount;
        public final int offset;
        public final int start;
        private Object tag;

        public Location(int offset, int start, int end) {
            this.offset = offset;
            this.start = start;
            this.end = end;
        }

        public int length() {
            return this.end - this.start;
        }

        public String toString() {
            return this.offset + "," + this.start + "," + this.end;
        }

        public int[] toIntArray() {
            return new int[]{this.offset, this.start, this.end, this.mbCount};
        }

        public boolean equals(Object obj) {
            if (!(obj instanceof Location)) {
                return false;
            }
            Location other = (Location) obj;
            return this.offset == other.offset && this.start == other.start && this.end == other.end;
        }
    }

    public WineRegistryEditor(File file) {
        this.file = file;
    }

    // The hive's text, read once. Edits are applied to it in memory and written out once, in close():
    // each edit used to copy the whole multi-MB file through a temp file (and the hive was only replaced
    // at close() then too, so callers see the same thing). Offsets are char offsets, as with FileReader.
    private String content;

    private String content() throws IOException {
        if (content == null) {
            if (!file.isFile()) {
                // A missing hive starts empty and is created on close() if anything was set.
                content = "";
                return content;
            }
            StringBuilder sb = new StringBuilder((int)Math.min(Integer.MAX_VALUE, file.length()));
            try (FileReader reader = new FileReader(file)) {
                char[] buffer = new char[65536];
                int length;
                while ((length = reader.read(buffer)) != -1) sb.append(buffer, 0, length);
            }
            content = sb.toString();
        }
        return content;
    }

    /** Replaces [start, end) of the text with [insert] (offsets clamped to the text). */
    private void replaceRegion(String text, int start, int end, String insert) {
        int length = text.length();
        start = Math.max(0, Math.min(start, length));
        end = Math.max(start, Math.min(end, length));
        content = new StringBuilder(length - (end - start) + insert.length())
                .append(text, 0, start).append(insert).append(text, end, length).toString();
        modified = true;
    }

    private BufferedReader contentReader() throws IOException {
        return new BufferedReader(new java.io.StringReader(content()), StreamUtils.BUFFER_SIZE);
    }

    /** The text at [start, start+length) of the working copy, or null if it runs past the end. */
    private String contentRegion(int start, int length) throws IOException {
        String text = content();
        if (start < 0 || length < 0 || start + length > text.length()) return null;
        return text.substring(start, start + length);
    }

    private static String escape(String str) {
        return str.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String unescape(String str) {
        return str.replace("\\\"", "\"").replace("\\\\", "\\");
    }

    private static boolean lineHasName(String line) {
        int index;
        return (index = line.indexOf('"')) != -1 &&
                (index = line.indexOf('"', index)) != -1 &&
                (index = line.indexOf('=', index)) != -1;
    }

    @Override
    public void close() {
        if (!modified || content == null) return;
        modified = false;
        File tempFile = FileUtils.createTempFile(file.getParentFile(), FileUtils.getBasename(file.getPath()));
        boolean written = false;
        try (BufferedWriter writer = new BufferedWriter(new FileWriter(tempFile), StreamUtils.BUFFER_SIZE)) {
            writer.write(content);
            written = true;
        }
        catch (IOException e) {
            // close() also flushes, so a full disk is caught here too and the hive is left as it was.
            written = false;
            Log.e("WineRegistryEditor", "Failed to write " + file.getName() + ": " + e);
        }
        if (!written) {
            tempFile.delete();
            return;
        }
        if (tempFile.renameTo(file)) return;
        try {
            java.nio.file.Files.move(tempFile.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        catch (IOException | RuntimeException e) {
            Log.e("WineRegistryEditor", "Failed to replace " + file.getName() + "; it was left unchanged: " + e);
            tempFile.delete();
        }
    }

    private void resetLastParentKeyPositionIfNeed(String newKey) {
        int lastIndex = newKey.lastIndexOf("\\");
        if (lastIndex == -1) {
            lastParentKeyPosition = 0;
            lastParentKey = "";
            return;
        }

        String parentKey = newKey.substring(0, lastIndex);
        if (!parentKey.equals(lastParentKey)) lastParentKeyPosition = 0;
        lastParentKey = parentKey;
    }

    public void setCreateKeyIfNotExist(boolean createKeyIfNotExist) {
        this.createKeyIfNotExist = createKeyIfNotExist;
    }

    private Location createKey(String key) {
        lastParentKeyPosition = 0;
        Location location = getParentKeyLocation(key);
        String text;
        try {
            text = content();
        }
        catch (IOException e) {
            Log.e("WineRegistryEditor", "Failed to create key: " + e);
            return null;
        }

        int offset = Math.min(location != null ? location.end + 1 : text.length(), text.length());
        String header = keyHeader(key);
        replaceRegion(text, offset, offset, header);
        int totalLength = offset + header.length() - 1;
        return new Location(offset, totalLength, totalLength);
    }

    public String getStringValue(String key, String name) {
        return getStringValue(key, name, null);
    }

    public String getStringValue(String key, String name, String fallback) {
        String value = getRawValue(key, name);
        return value != null ? value.substring(1, value.length() - 1) : fallback;
    }

    public void setStringValue(String key, String name, String value) {
        String str;
        if (value != null) {
            str = "\"" + escape(value) + "\"";
        } else {
            str = "\"\"";
        }
        setRawValue(key, name, str);
    }

    public void setExpandStringValue(String key, String name, String value) {
        setRawValue(key, name, "str(2):\"" + escape(value != null ? value : "") + "\"");
    }

    public String getExpandStringValue(String key, String name) {
        String value = getRawValue(key, name);
        String prefix = "str(2):\"";
        if (value == null || !value.startsWith(prefix) || !value.endsWith("\"") || value.length() < prefix.length() + 1) return null;
        return value.substring(prefix.length(), value.length() - 1);
    }

    public void setStringValues(String key, String[]... items) {
        String[][] escapedItems = new String[items.length][];
        for (int i = 0; i < items.length; i++) {
            String[] strArr = new String[2];
            strArr[0] = items[i][0];
            strArr[1] = items[i][1] != null ? "\"" + escape(items[i][1]) + "\"" : "\"\"";
            escapedItems[i] = strArr;
        }
        setRawValues(key, escapedItems);
    }

    public Integer getDwordValue(String key, String name) {
        return getDwordValue(key, name, null);
    }

    public Integer getDwordValue(String key, String name, Integer fallback) {
        String value = getRawValue(key, name);
        return value != null ? Integer.valueOf((int)Long.parseLong(value.substring(6), 16)) : fallback;
    }

    public void setDwordValue(String key, String name, int value) {
        setRawValue(key, name, "dword:"+String.format("%08x", value));
    }

    public void setHexValue(String key, String name, String value) {
        int start = (int)Mathf.roundTo(name.length(), 2) + 7;
        StringBuilder lines = new StringBuilder();
        for (int i = 0, j = start; i < value.length(); i++) {
            if (i > 0 && (i % 2) == 0) lines.append(",");
            if (j++ > 56) {
                lines.append("\\\n  ");
                j = 8;
            }
            lines.append(value.charAt(i));
        }
        setRawValue(key, name, "hex:"+lines);
    }

    public void setHexValue(String key, String name, byte[] bytes) {
        StringBuilder data = new StringBuilder();
        for (byte b : bytes) data.append(String.format(Locale.ENGLISH, "%02x", Byte.toUnsignedInt(b)));
        setHexValue(key, name, data.toString());
    }

    private String getRawValue(String key, String name) {
        lastParentKeyPosition = 0;
        Location keyLocation = getKeyLocation(key);
        if (keyLocation == null) return null;

        Location valueLocation = getValueLocation(keyLocation, name);
        if (valueLocation == null) return null;
        try {
            String raw = contentRegion(valueLocation.start, valueLocation.length());
            return raw != null ? unescape(raw) : null;
        }
        catch (IOException e) {
            Log.e("WineRegistryEditor", "Failed to get raw value: " + e);
            return null;
        }
    }

    /** The raw (still escaped) text of [location] in the working copy, or null if it can't be read. */
    private String readRegion(Location location) {
        try {
            return contentRegion(location.start, location.length());
        }
        catch (IOException e) {
            return null;
        }
    }

    private void setRawValue(String key, String name, String value) {
        resetLastParentKeyPositionIfNeed(key);

        Location keyLocation = getKeyLocation(key);
        if (keyLocation == null) {
            if (createKeyIfNotExist) {
                keyLocation = createKey(key);
            }
            else return;
        }

        Location valueLocation = getValueLocation(keyLocation, name);
        // Launches set the same values every time; rewriting the hive for a value that is already there
        // dirties it for nothing.
        if (valueLocation != null && value.equals(readRegion(valueLocation))) return;
        try {
            String text = content();
            if (valueLocation == null) {
                replaceRegion(text, keyLocation.end, keyLocation.end, "\n"+(name != null ? "\""+escape(name)+"\"" : "@")+"="+value);
            }
            else replaceRegion(text, valueLocation.start, valueLocation.end, value);
        }
        catch (IOException e) {
            Log.e("WineRegistryEditor", "Failed to set raw value: " + e);
        }
    }

    private void setRawValues(String key, String[]... items) {
        int i;
        String str;
        Location keyLocation = getKeyLocation(key);
        if (keyLocation == null) {
            if (this.createKeyIfNotExist) {
                keyLocation = createKey(key);
            } else {
                return;
            }
        }
        ArrayList<Location> valueLocations = new ArrayList<>();
        int i2 = 0;
        while (true) {
            i = -1;
            if (i2 >= items.length) {
                break;
            }
            Location valueLocation = getValueLocation(keyLocation, items[i2][0]);
            if (valueLocation == null) {
                valueLocation = new Location(0, (Integer.MAX_VALUE - items.length) + i2, -1);
            }
            valueLocation.tag = items[i2];
            valueLocations.add(valueLocation);
            i2++;
        }
        valueLocations.sort(Comparator.comparingInt(location -> location.start));
        String text;
        try {
            text = content();
        }
        catch (IOException e) {
            Log.e("WineRegistryEditor", "Failed to set raw values: " + e);
            return;
        }
        int length = text.length();
        int keyEnd = Math.min(keyLocation.end, length);
        StringBuilder sb = new StringBuilder(length + 256);
        int position = 0;
        // Existing values are replaced in place (in file order), new ones are appended at the end of the key.
        for (Location valueLocation : valueLocations) {
            if (valueLocation.end == -1) continue;
            int start = Math.max(position, Math.min(valueLocation.start, length));
            sb.append(text, position, start);
            sb.append(((String[]) valueLocation.tag)[1]);
            position = Math.max(start, Math.min(valueLocation.end, length));
        }
        if (position < keyEnd) {
            sb.append(text, position, keyEnd);
            position = keyEnd;
        }
        for (Location valueLocation : valueLocations) {
            if (valueLocation.end != -1) continue;
            String[] item = (String[]) valueLocation.tag;
            sb.append('\n').append(item[0] != null ? "\"" + escape(item[0]) + "\"" : "@").append('=').append(item[1]);
        }
        sb.append(text, position, length);
        content = sb.toString();
        modified = true;
    }

    public boolean hasKey(String key) {
        lastParentKeyPosition = 0;
        return getKeyLocation(key) != null;
    }

    /** A string value for [addNewKeys]; [expand] for one with %variables%. */
    public static String[] stringItem(String name, String value, boolean expand) {
        return new String[]{name, (expand ? "str(2):\"" : "\"") + escape(value != null ? value : "") + "\""};
    }

    public static String[] dwordItem(String name, int value) {
        return new String[]{name, "dword:" + String.format("%08x", value)};
    }

    /** Adds keys that aren't in the hive yet ([hasKey]) with all their values, copying the hive only once. */
    public void addNewKeys(java.util.Map<String, java.util.List<String[]>> keys) {
        String text;
        try {
            text = content();
        }
        catch (IOException e) {
            Log.e("WineRegistryEditor", "Failed to add keys: " + e);
            return;
        }
        StringBuilder added = new StringBuilder();
        if (!text.isEmpty() && !text.endsWith("\n")) added.append('\n');
        for (java.util.Map.Entry<String, java.util.List<String[]>> key : keys.entrySet()) {
            added.append(keyHeader(key.getKey()));
            for (String[] item : key.getValue())
                added.append(item[0] != null ? "\"" + escape(item[0]) + "\"" : "@").append('=').append(item[1]).append('\n');
        }
        replaceRegion(text, text.length(), text.length(), added.toString());
    }

    private static String keyHeader(String key) {
        // Wine writes the modification time as seconds since 1970 and as a FILETIME (100 ns ticks since 1601).
        long ticks1601To1970 = 86400L * (369 * 365 + 89) * 10000000;
        long millis = System.currentTimeMillis();
        long fileTime = millis * 10_000L + ticks1601To1970;
        return "\n["+escape(key)+"] "+(millis / 1000) +
                String.format(Locale.ENGLISH, "\n#time=%x%08x", fileTime >>> 32, (int)fileTime)+"\n";
    }

    public void removeValue(String key, String name) {
        lastParentKeyPosition = 0;
        Location keyLocation = getKeyLocation(key);
        if (keyLocation == null) return;

        Location valueLocation = getValueLocation(keyLocation, name);
        if (valueLocation == null) return;
        removeRegion(valueLocation);
    }

    public boolean removeKey(String key) {
        return removeKey(key, false);
    }

    public boolean removeKey(String key, boolean removeTree) {
        lastParentKeyPosition = 0;
        boolean removed = false;
        if (removeTree) {
            Location location;
            while ((location = getKeyLocation(key, true)) != null) {
                if (removeRegion(location)) removed = true;
            }
        }
        else {
            Location location = getKeyLocation(key, false);
            if (location != null && removeRegion(location)) removed = true;
        }
        return removed;
    }

    private boolean removeRegion(Location location) {
        try {
            String text = content();
            int offset = Math.max(0, Math.min(location.offset, text.length()));
            // The newline that ends the line before the region goes with it.
            boolean skipLine = offset > 1 && text.charAt(offset - 1) == '\n';
            replaceRegion(text, offset, location.end + (skipLine ? 1 : 0), "");
            return true;
        }
        catch (IOException e) {
            Log.e("WineRegistryEditor", "Failed to remove region: " + e);
            return false;
        }
    }

    private Location getKeyLocation(String key) {
        return getKeyLocation(key, false);
    }

    private Location getKeyLocation(String key, boolean keyAsPrefix) {
        try {
            // A key whose header text appears nowhere can't match any line: skip the line scan.
            if (content().indexOf("["+escape(key)+(!keyAsPrefix ? "]" : "")) == -1) return null;
        }
        catch (IOException e) {
            return null;
        }
        try (BufferedReader reader = contentReader()) {
            int lastIndex = key.lastIndexOf("\\");
            String parentKey = lastParentKeyPosition == 0 && lastIndex != -1 ? "["+escape(key.substring(0, lastIndex)) : null;

            if (lastParentKeyPosition > 0) reader.skip(lastParentKeyPosition);
            key = "["+escape(key)+(!keyAsPrefix ? "]" : "");
            int totalLength = lastParentKeyPosition;
            int start = -1;
            int end = -1;
            int emptyLines = 0;
            int offset = 0;

            String line;
            while ((line = reader.readLine()) != null) {
                if (start == -1) {
                    if (parentKey != null && line.startsWith(parentKey)) {
                        lastParentKeyPosition = totalLength;
                        parentKey = null;
                    }

                    if (parentKey == null && line.startsWith(key)) {
                        offset = totalLength - 1;
                        start = totalLength + line.length() + 1;
                    }
                }
                else {
                    if (line.startsWith("[")) {
                        end = Math.max(-1, totalLength - emptyLines - 1);
                        break;
                    }
                    else emptyLines = line.isEmpty() ? emptyLines + 1 : 0;
                }
                totalLength += line.length() + 1;
            }

            if (end == -1) end = totalLength - 1;
            return start != -1 ? new Location(offset, start, end) : null;
        }
        catch (IOException e) {
            return null;
        }
    }

    private Location getParentKeyLocation(String key) {
        String[] parts = key.split("\\\\");
        ArrayList<String> stack = new ArrayList<>(Arrays.asList(parts).subList(0, parts.length - 1));

        while (!stack.isEmpty()) {
            String currentKey = String.join("\\", stack);
            Location location = getKeyLocation(currentKey, true);
            if (location != null) return location;
            stack.remove(stack.size()-1);
        }

        return null;
    }

    private Location getValueLocation(Location keyLocation, String name) {
        if (keyLocation.start == keyLocation.end) return null;
        try (BufferedReader reader = contentReader()) {
            reader.skip(keyLocation.start);
            name = name != null ? "\""+escape(name)+"\"=" : "@=";
            int totalLength = 0;
            int start = -1;
            int end = -1;
            int offset = 0;

            String line;
            while ((line = reader.readLine()) != null && totalLength < keyLocation.length()) {
                if (start == -1) {
                    if (line.startsWith(name)) {
                        offset = totalLength - 1;
                        start = totalLength + name.length();
                    }
                }
                else {
                    if (line.isEmpty() || lineHasName(line)) {
                        end = totalLength - 1;
                        break;
                    }
                }
                totalLength += line.length() + 1;
            }

            if (end == -1) end = totalLength - 1;
            return start != -1 ? new Location(keyLocation.start + offset, keyLocation.start + start, keyLocation.start + end) : null;
        }
        catch (IOException e) {
            return null;
        }
    }
}
