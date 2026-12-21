package dev.sprintbridge.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Names are data in one UTF-8 file, never filenames. Replace the file before publishing a change. */
final class PresetBook {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private final Path file;
    private Map<String, SprintBridge.Settings> entries = new LinkedHashMap<>();

    PresetBook(Path file) throws IOException {
        this.file = file;
        if (!Files.exists(file)) return;
        try {
            var type = new TypeToken<LinkedHashMap<String, SprintBridge.Settings>>() {}.getType();
            Map<String, SprintBridge.Settings> stored = GSON.fromJson(Files.readString(file), type);
            if (stored == null) throw new IOException("Empty preset file");
            for (var entry : stored.entrySet()) {
                var s = entry.getValue();
                if (!validName(entry.getKey()) || s == null) throw new IOException("Invalid preset");
            }
            entries = stored;
        } catch (JsonParseException e) {
            throw new IOException("Invalid preset file", e);
        }
    }

    static boolean validName(String name) {
        return name != null && !name.isBlank() && name.equals(name.strip()) && name.length() <= 40
                && name.chars().noneMatch(Character::isISOControl);
    }
    List<String> names() { return List.copyOf(entries.keySet()); }
    SprintBridge.Settings get(String name) { return entries.get(name); }

    void save(String name, SprintBridge.Settings settings) throws IOException {
        if (!validName(name)) throw new IllegalArgumentException("Enter a name first");
        var next = new LinkedHashMap<>(entries);
        next.put(name, settings);
        commit(next);
    }

    void rename(String from, String to) throws IOException {
        if (!entries.containsKey(from) || !validName(to) || entries.containsKey(to))
            throw new IllegalArgumentException("Choose an unused name");
        var next = new LinkedHashMap<String, SprintBridge.Settings>();
        entries.forEach((name, value) -> next.put(name.equals(from) ? to : name, value));
        commit(next);
    }

    private void commit(Map<String, SprintBridge.Settings> next) throws IOException {
        Path temp = Files.createTempFile(file.getParent(), "speed-telly-presets-", ".tmp");
        try {
            Files.writeString(temp, GSON.toJson(next), StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            entries = next;
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
