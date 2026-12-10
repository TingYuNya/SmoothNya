package com.hzlock.coloros.core.recovery;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Crash-safe JSON snapshot store backed by atomic write-to-temp + fsync + atomic rename.
 *
 * Guarantees that a process kill, crash, or reboot during persistence leaves either the previous
 * valid snapshot file or the complete new file, never a half-written truncated JSON payload.
 */
public final class FileSnapshotStore implements SnapshotStore {
    public static final int SCHEMA_VERSION = 1;

    private final File targetFile;

    public FileSnapshotStore(File targetFile) {
        this.targetFile = Objects.requireNonNull(targetFile, "targetFile");
    }

    public File getTargetFile() {
        return targetFile;
    }

    @Override
    public synchronized List<SnapshotValue> loadAll() throws IOException {
        if (!targetFile.exists()) {
            return Collections.emptyList();
        }
        String raw = readUtf8(targetFile);
        if (raw.trim().isEmpty()) {
            return Collections.emptyList();
        }
        try {
            JSONObject root = new JSONObject(raw);
            JSONArray array = root.optJSONArray("snapshots");
            if (array == null) {
                return Collections.emptyList();
            }
            List<SnapshotValue> result = new ArrayList<>(array.length());
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.getJSONObject(i);
                result.add(SnapshotValue.fromJson(item));
            }
            return Collections.unmodifiableList(result);
        } catch (JSONException e) {
            throw new IOException("Corrupt snapshot store JSON in " + targetFile.getName() + ": " + e.getMessage(), e);
        }
    }

    @Override
    public synchronized void saveAll(Collection<SnapshotValue> snapshots) throws IOException {
        Objects.requireNonNull(snapshots, "snapshots");
        File parent = targetFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.exists()) {
            throw new IOException("Failed to create snapshot directory: " + parent.getAbsolutePath());
        }

        JSONObject root = new JSONObject();
        byte[] payload;
        try {
            root.put("schemaVersion", SCHEMA_VERSION);
            root.put("updatedAtMs", System.currentTimeMillis());
            JSONArray array = new JSONArray();
            for (SnapshotValue snapshot : snapshots) {
                if (snapshot != null) {
                    array.put(snapshot.toJson());
                }
            }
            root.put("snapshots", array);
            payload = root.toString(2).getBytes(StandardCharsets.UTF_8);
        } catch (JSONException e) {
            throw new IOException("Failed to serialize snapshots to JSON: " + e.getMessage(), e);
        }
        File tempFile = new File(
                parent != null ? parent : new File("."),
                targetFile.getName() + ".tmp." + UUID.randomUUID());

        boolean moved = false;
        try {
            try (FileOutputStream fos = new FileOutputStream(tempFile)) {
                fos.write(payload);
                fos.flush();
                try {
                    fos.getFD().sync();
                } catch (IOException ignored) {
                    // Best-effort fsync on filesystems that do not support sync
                }
            }
            moveAtomically(tempFile, targetFile);
            moved = true;
        } finally {
            if (!moved && tempFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tempFile.delete();
            }
        }
    }

    @Override
    public synchronized void clear() throws IOException {
        if (targetFile.exists() && !targetFile.delete()) {
            throw new IOException("Failed to delete snapshot file: " + targetFile.getAbsolutePath());
        }
    }

    private static void moveAtomically(File source, File destination) throws IOException {
        try {
            Files.move(
                    source.toPath(),
                    destination.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(
                    source.toPath(),
                    destination.toPath(),
                    StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String readUtf8(File file) throws IOException {
        try (FileInputStream fis = new FileInputStream(file);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int read;
            while ((read = fis.read(buffer)) != -1) {
                bos.write(buffer, 0, read);
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
