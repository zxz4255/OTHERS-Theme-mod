package net.ccbluex.liquidbounce.features.module.modules.render.playermotion;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.ccbluex.liquidbounce.config.ConfigSystem;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

/**
 * Persists the 8-slot Lunar PlayerMotion radial wheel (`playermotion.json`)
 * and pre-populates 8 iconic emotes on first launch so the wheel is immediately usable.
 */
public final class PlayerMotionStorage {
    public static final PlayerMotionStorage INSTANCE = new PlayerMotionStorage();
    public static final int MAX_SLOTS = 8;

    private static final Logger LOGGER = LogManager.getLogger("PlayerMotionStorage");
    private static final String[] DEFAULT_SLUGS = {
            "floss", "dab", "default_dance", "orange_justice",
            "twerk", "wave", "backflip", "clap"
    };

    private final int[] slots = new int[MAX_SLOTS];
    private boolean initialized;

    private PlayerMotionStorage() {
    }

    private File file() {
        return new File(ConfigSystem.INSTANCE.getRootFolder(), "playermotion.json");
    }

    public synchronized void ensureLoaded() {
        if (initialized) return;
        initialized = true;
        load();
    }

    public int[] getSlots() {
        ensureLoaded();
        return Arrays.copyOf(slots, slots.length);
    }

    public int getSlot(int index) {
        ensureLoaded();
        if (index < 0 || index >= slots.length) return 0;
        return slots[index];
    }

    public void setSlot(int index, int emoteId) {
        ensureLoaded();
        if (index < 0 || index >= slots.length) return;
        slots[index] = Math.max(0, emoteId);
        save();
    }

    public void clearSlot(int index) {
        setSlot(index, 0);
    }

    private void populateDefaults() {
        List<EmoteDefinition> all = PlayerMotionLibrary.INSTANCE.emotes();
        int filled = 0;
        for (String slug : DEFAULT_SLUGS) {
            if (filled >= MAX_SLOTS) break;
            EmoteDefinition e = PlayerMotionLibrary.INSTANCE.bySlug(slug);
            if (e != null) {
                slots[filled++] = e.id;
            }
        }
        for (EmoteDefinition e : all) {
            if (filled >= MAX_SLOTS) break;
            boolean exists = false;
            for (int i = 0; i < filled; i++) {
                if (slots[i] == e.id) {
                    exists = true;
                    break;
                }
            }
            if (!exists) {
                slots[filled++] = e.id;
            }
        }
    }

    public synchronized void load() {
        Arrays.fill(slots, 0);
        try {
            File f = file();
            if (!f.exists()) {
                populateDefaults();
                save();
                return;
            }
            String content = Files.readString(f.toPath(), StandardCharsets.UTF_8);
            if (content.isBlank()) {
                populateDefaults();
                return;
            }
            JsonElement parsed = JsonParser.parseString(content);
            if (!parsed.isJsonObject()) return;
            JsonObject obj = parsed.getAsJsonObject();
            if (obj.has("slots") && obj.get("slots").isJsonArray()) {
                JsonArray arr = obj.getAsJsonArray("slots");
                for (int i = 0; i < Math.min(arr.size(), slots.length); i++) {
                    try {
                        slots[i] = Math.max(0, arr.get(i).getAsInt());
                    } catch (Exception ignored) {
                        slots[i] = 0;
                    }
                }
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to load playermotion.json", e);
            populateDefaults();
        }
    }

    public synchronized void save() {
        try {
            File f = file();
            File parent = f.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            JsonObject obj = new JsonObject();
            JsonArray arr = new JsonArray();
            for (int slot : slots) arr.add(slot);
            obj.add("slots", arr);
            String json = new GsonBuilder().setPrettyPrinting().create().toJson(obj);
            Files.writeString(f.toPath(), json, StandardCharsets.UTF_8);
        } catch (Exception e) {
            LOGGER.warn("Failed to save playermotion.json", e);
        }
    }
}
