package dev.sprintbridge.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.MouseButtonInfo;

/**
 * Cross-platform MC 26.3 (SDL3 Desktop + Android ZalithLauncher / PojavLauncher) right-click pulse
 * preserving Speed-Telly's exact 12ms press/release window and KeyMapping click semantics.
 */
final class UseClick {
    private static int downButton = -1;
    private static InputConstants.Key downKey = null;
    private static long releaseAt;
    private static String blocker;

    static String lastBlocker() {
        return blocker;
    }

    private static boolean blocked(String reason) {
        blocker = reason;
        return false;
    }

    private UseClick() {}

    static boolean press(Minecraft client) {
        release(client);
        KeyMapping use = client.options.keyUse;
        if (client.gui.screen() != null || client.gui.overlay() != null || !client.isWindowActive()) {
            return blocked("Game window could not accept input");
        }
        if (use.isUnbound()) {
            return blocked("Use Item/Place Block is unbound");
        }
        if (downKey != null || use.isDown()) {
            return blocked("Use Item/Place Block was already held");
        }

        InputConstants.Key key = InputConstants.getKey(use.saveString());
        if (key.getType() != InputConstants.Type.MOUSE) {
            KeyMapping.click(key);
            return true;
        }

        int button = key.getValue();
        downButton = button;
        downKey = key;
        releaseAt = System.nanoTime() + 12_000_000L;
        sendMouse(client, key, button, true);
        return true;
    }

    static void update(Minecraft client) {
        if (downKey != null && (System.nanoTime() >= releaseAt || !client.isWindowActive() || client.gui.screen() != null)) {
            release(client);
        }
    }

    static void release(Minecraft client) {
        if (downKey == null) return;
        InputConstants.Key key = downKey;
        int button = downButton;
        downKey = null;
        downButton = -1;
        sendMouse(client, key, button, false);
    }

    private static void sendMouse(Minecraft client, InputConstants.Key key, int button, boolean press) {
        long handle = client.getWindow().handle();
        if (handle != 0L) {
            client.mouseHandler.onButton(handle, new MouseButtonInfo(button, 0), press ? 1 : 0);
        } else {
            if (press) {
                KeyMapping.click(key);
            }
            KeyMapping.set(key, press);
        }
    }
}
