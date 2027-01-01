package net.ccbluex.liquidbounce.features.module.modules.render.playermotion;

import net.minecraft.resources.Identifier;

import java.util.List;

/** One Lunar Client emote entry from the bundled PlayerMotion manifest. */
public final class EmoteDefinition {
    public final int id;
    public final String slug;
    public final String name;
    public final String displayName;
    public final String author;
    public final boolean looping;
    public final boolean stopOnMove;
    public final boolean renderCloak;
    public final int durationMs;
    public final int animationEndMs;
    public final String action;
    public final List<Prop> props;

    public EmoteDefinition(int id, String slug, String name, String displayName, String author,
                           boolean looping, boolean stopOnMove, boolean renderCloak,
                           int durationMs, int animationEndMs, String action, List<Prop> props) {
        this.id = id;
        this.slug = slug;
        this.name = name;
        this.displayName = displayName;
        this.author = author;
        this.looping = looping;
        this.stopOnMove = stopOnMove;
        this.renderCloak = renderCloak;
        this.durationMs = durationMs;
        this.animationEndMs = animationEndMs;
        this.action = action;
        this.props = props;
    }

    public int clipLengthMs() {
        return Math.max(50, animationEndMs);
    }

    public int playLengthMs() {
        return Math.max(durationMs, clipLengthMs());
    }

    public static final class Prop {
        public final String file;
        public final List<Mesh> meshes;

        public Prop(String file, List<Mesh> meshes) {
            this.file = file;
            this.meshes = meshes;
        }
    }

    public static final class Mesh {
        public final String name;
        public final Identifier texture;
        public final int showAt;

        public Mesh(String name, Identifier texture, int showAt) {
            this.name = name;
            this.texture = texture;
            this.showAt = showAt;
        }
    }
}
