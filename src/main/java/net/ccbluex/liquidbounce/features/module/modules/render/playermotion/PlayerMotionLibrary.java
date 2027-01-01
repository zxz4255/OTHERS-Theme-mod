package net.ccbluex.liquidbounce.features.module.modules.render.playermotion;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.resources.Identifier;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Loads the bundled PlayerMotion manifest (169 Lunar Client emotes) and caches
 * parsed BOBJ models/actions/props from `/assets/sigma/playermotion_bundle.zip`.
 */
public final class PlayerMotionLibrary {
    public static final PlayerMotionLibrary INSTANCE = new PlayerMotionLibrary();
    private static final Logger LOGGER = LogManager.getLogger("PlayerMotionLibrary");
    private static final String BUNDLE_PATH = "/assets/sigma/playermotion_bundle.zip";

    private boolean loaded;
    private final List<EmoteDefinition> emotes = new ArrayList<>();
    private final Map<Integer, EmoteDefinition> byId = new LinkedHashMap<>();
    private final Map<String, EmoteDefinition> bySlug = new HashMap<>();

    private BobjModel wideModel;
    private BobjModel slimModel;
    private final Map<String, BobjAction> actionCache = new HashMap<>();
    private final Map<String, BobjModel> propCache = new HashMap<>();

    private PlayerMotionLibrary() {
    }

    private static byte[] readBundleEntry(String entryPath) {
        try (InputStream raw = PlayerMotionLibrary.class.getResourceAsStream(BUNDLE_PATH)) {
            if (raw == null) {
                LOGGER.error("Missing PlayerMotion bundle at {}", BUNDLE_PATH);
                return null;
            }
            try (ZipInputStream zis = new ZipInputStream(raw)) {
                ZipEntry entry;
                byte[] buf = new byte[8192];
                while ((entry = zis.getNextEntry()) != null) {
                    if (entryPath.equals(entry.getName())) {
                        ByteArrayOutputStream out = new ByteArrayOutputStream();
                        int n;
                        while ((n = zis.read(buf)) > 0) {
                            out.write(buf, 0, n);
                        }
                        return out.toByteArray();
                    }
                }
            }
        } catch (Exception e) {
            LOGGER.error("Failed reading {} from PlayerMotion bundle", entryPath, e);
        }
        return null;
    }

    public synchronized void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        byte[] manifestBytes = readBundleEntry("manifest.json");
        if (manifestBytes == null) return;

        try (InputStreamReader reader = new InputStreamReader(new ByteArrayInputStream(manifestBytes), StandardCharsets.UTF_8)) {
            JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
            JsonArray arr = root.getAsJsonArray("emotes");
            for (JsonElement element : arr) {
                try {
                    EmoteDefinition emote = readEmote(element.getAsJsonObject());
                    emotes.add(emote);
                    byId.put(emote.id, emote);
                    bySlug.put(emote.slug, emote);
                } catch (Exception e) {
                    LOGGER.warn("Skipping malformed PlayerMotion emote entry", e);
                }
            }
            emotes.sort((a, b) -> a.displayName.compareToIgnoreCase(b.displayName));
        } catch (Exception e) {
            LOGGER.error("Failed to parse PlayerMotion manifest", e);
        }
    }

    private EmoteDefinition readEmote(JsonObject o) {
        int id = o.get("id").getAsInt();
        String slug = o.get("slug").getAsString();
        String name = o.get("name").getAsString();
        String displayName = o.has("displayName") ? o.get("displayName").getAsString() : name;
        String author = o.has("author") ? o.get("author").getAsString() : "";
        boolean looping = o.has("looping") && o.get("looping").getAsBoolean();
        boolean stopOnMove = o.has("stopOnMove") && o.get("stopOnMove").getAsBoolean();
        boolean renderCloak = o.has("renderCloak") && o.get("renderCloak").getAsBoolean();
        int durationMs = o.has("durationMs") ? o.get("durationMs").getAsInt() : 1000;
        int animationEndMs = o.has("animationEndMs") ? o.get("animationEndMs").getAsInt() : durationMs;
        String action = o.get("action").getAsString();

        List<EmoteDefinition.Prop> props = new ArrayList<>();
        if (o.has("props")) {
            for (JsonElement pe : o.getAsJsonArray("props")) {
                JsonObject po = pe.getAsJsonObject();
                String file = po.get("file").getAsString();
                List<EmoteDefinition.Mesh> meshes = new ArrayList<>();
                if (po.has("meshes")) {
                    for (Map.Entry<String, JsonElement> entry : po.getAsJsonObject("meshes").entrySet()) {
                        JsonObject mo = entry.getValue().getAsJsonObject();
                        Identifier texture = null;
                        if (mo.has("texture") && !mo.get("texture").isJsonNull()) {
                            texture = Identifier.tryParse(mo.get("texture").getAsString());
                        }
                        int showAt = mo.has("showAt") ? mo.get("showAt").getAsInt() : 0;
                        meshes.add(new EmoteDefinition.Mesh(entry.getKey(), texture, showAt));
                    }
                }
                props.add(new EmoteDefinition.Prop(file, meshes));
            }
        }

        return new EmoteDefinition(id, slug, name, displayName, author, looping, stopOnMove, renderCloak,
                durationMs, animationEndMs, action, props);
    }

    public List<EmoteDefinition> emotes() {
        ensureLoaded();
        return Collections.unmodifiableList(emotes);
    }

    public EmoteDefinition byId(int id) {
        ensureLoaded();
        return byId.get(id);
    }

    public EmoteDefinition bySlug(String slug) {
        ensureLoaded();
        return bySlug.get(slug);
    }

    public synchronized BobjModel model(boolean slim) {
        ensureLoaded();
        if (slim) {
            if (slimModel == null) slimModel = loadModel("models/slim.obj");
            return slimModel;
        }
        if (wideModel == null) wideModel = loadModel("models/wide.obj");
        return wideModel;
    }

    private BobjModel loadModel(String entryPath) {
        byte[] data = readBundleEntry(entryPath);
        if (data == null) return null;
        try {
            return BobjModel.parse(new ByteArrayInputStream(data));
        } catch (Exception e) {
            LOGGER.error("Failed to parse PlayerMotion model {}", entryPath, e);
            return null;
        }
    }

    public synchronized BobjAction action(EmoteDefinition emote) {
        ensureLoaded();
        if (emote == null) return null;
        BobjAction cached = actionCache.get(emote.slug);
        if (cached != null) return cached;
        byte[] data = readBundleEntry(emote.action);
        if (data == null) return null;
        try {
            BobjAction parsed = BobjAction.parse(new ByteArrayInputStream(data));
            actionCache.put(emote.slug, parsed);
            return parsed;
        } catch (Exception e) {
            LOGGER.error("Failed to parse PlayerMotion action {}", emote.action, e);
            return null;
        }
    }

    public synchronized BobjModel prop(EmoteDefinition.Prop prop) {
        ensureLoaded();
        BobjModel cached = propCache.get(prop.file);
        if (cached != null) return cached;
        byte[] data = readBundleEntry(prop.file);
        if (data == null) return null;
        try {
            BobjModel parsed = BobjModel.parse(new ByteArrayInputStream(data));
            propCache.put(prop.file, parsed);
            return parsed;
        } catch (Exception e) {
            LOGGER.error("Failed to parse PlayerMotion prop {}", prop.file, e);
            return null;
        }
    }
}
