package dev.sprintbridge.client;

import java.io.IOException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class PresetScreen extends Screen {
    private final Screen parent;
    private PresetBook book;
    private String selection, status = "";
    private EditBox name;
    private Button selected, save, load, rename;
    private int mid, top;

    PresetScreen(Screen parent) {
        super(Component.literal("Speed Telly presets"));
        this.parent = parent;
        try {
            book = new PresetBook(Minecraft.getInstance().gameDirectory.toPath().resolve("config").resolve("speed-telly-presets.json"));
            if (!book.names().isEmpty()) selection = book.names().getFirst();
        } catch (IOException e) {
            status = "Could not read the preset file";
            com.mojang.logging.LogUtils.getLogger().warn(status, e);
        }
    }

    @Override
    protected void init() {
        mid = width / 2;
        top = height / 2 - 91;
        int left = mid - 117;
        selected = button(left, 28, 234, "", () -> {
            var names = book.names();
            selection = names.get((names.indexOf(selection) + 1) % names.size());
            name.setValue(selection);
            status = "";
            refresh();
        });
        name = addRenderableWidget(new EditBox(font, left, top + 70, 234, 20, Component.literal("Preset name")));
        name.setMaxLength(40);
        name.setValue(selection == null ? "" : selection);
        save = button(left, 97, 76, "Save new", () -> edit(false));
        rename = button(left + 79, 97, 76, "Rename", () -> edit(true));
        load = button(left + 158, 97, 76, "Load", () -> {
            SprintBridge.applyPreset(book.get(selection));
            onClose();
        });
        button(left, 145, 234, "Done", this::onClose);
        name.setResponder(s -> refresh());
        refresh();
    }

    private Button button(int x, int y, int w, String text, Runnable action) {
        return addRenderableWidget(Button.builder(Component.literal(text), b -> action.run()).bounds(x, top + y, w, 20).build());
    }

    private void refresh() {
        selected.active = book != null && !book.names().isEmpty();
        selected.setMessage(Component.literal(selection == null ? "No saved presets" : "Selected: " + selection));
        String input = name.getValue().strip();
        boolean valid = book != null && PresetBook.validName(input);
        boolean same = input.equals(selection);
        save.setMessage(Component.literal(same ? "Update" : "Save new"));
        save.active = valid && (same || book.get(input) == null);
        rename.active = valid && selection != null && book.get(input) == null;
        load.active = selection != null;
    }

    private void edit(boolean changeName) {
        String input = name.getValue().strip();
        try {
            if (changeName) book.rename(selection, input);
            else book.save(input, SprintBridge.presetSnapshot());
            selection = input;
            status = changeName ? "Renamed" : "Saved";
        } catch (IOException e) {
            status = "Could not save presets";
            com.mojang.logging.LogUtils.getLogger().warn(status, e);
        }
        refresh();
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(parent);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor ctx, int mx, int my, float delta) {
        ctx.fill(0, 0, width, height, 0x88000000);
        MenuArt.rounded(ctx, mid - 128, top, 256, 177, 8, 0xffeeeeee);
        MenuArt.rounded(ctx, mid - 127, top + 1, 254, 175, 7, 0xff111214);
        ctx.centeredText(font, title, mid, top + 10, 0xffffffff);
        ctx.text(font, "Preset name", mid - 117, top + 56, 0xffeeeeee, false);
        ctx.centeredText(font, status, mid, top + 127, 0xffdddddd);
    }
}
