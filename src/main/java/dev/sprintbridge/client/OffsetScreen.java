package dev.sprintbridge.client;

import com.mojang.blaze3d.platform.InputConstants;
import java.io.IOException;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

final class OffsetScreen extends Screen implements OffsetLayout.View {
    private final Screen parent;
    private final OffsetEditor editor = new OffsetEditor();
    private int x, y, w, step;

    OffsetScreen(Screen parent) {
        super(Component.literal("Offsets"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        w = Math.min(320, width - 18);
        step = Math.min(22, (height - 44) / 9);
        x = (width - w) / 2;
        y = (height - 9 * step) / 2;
        OffsetLayout.build(editor, this, w);
    }

    @Override
    public void button(int dx, int row, int span, String label, OffsetLayout.Action action) {
        addRenderableWidget(Button.builder(Component.literal(font.plainSubstrByWidth(label, span - 8)), b -> {
            try {
                action.run();
            } catch (IOException | SecurityException ex) {
                editor.status = "Error: " + ex.getMessage();
            }
            if (minecraft.gui.screen() == this) {
                rebuildWidgets();
            }
        }).bounds(x + dx, y + row * step, span, step - 2).build());
    }

    @Override
    public void slider(int row, OffsetEditor.Knob axis) {
        addRenderableWidget(new AbstractSliderButton(
                x, y + row * step, w, step - 2,
                Component.literal(axis.caption(axis.get())),
                (axis.get() - axis.min) / (double) (axis.max - axis.min)
        ) {
            @Override
            protected void updateMessage() {
                setMessage(Component.literal(axis.caption(axis.min + (int) Math.round((axis.max - axis.min) * value))));
            }

            @Override
            protected void applyValue() {
                axis.set(axis.min + (int) Math.round((axis.max - axis.min) * value));
            }

            @Override
            public boolean keyPressed(KeyEvent key) {
                int sc = key.key();
                if ((sc == InputConstants.KEY_PERIOD || sc == 99) && editor.decimalPoint(axis)) {
                    return true;
                }
                int digit = -1;
                if (sc == InputConstants.KEY_0 || sc == InputConstants.KEY_NUMPAD0) {
                    digit = 0;
                } else if (sc >= InputConstants.KEY_1 && sc <= InputConstants.KEY_9) {
                    digit = sc - InputConstants.KEY_1 + 1;
                } else if (sc >= InputConstants.KEY_NUMPAD1 && sc <= InputConstants.KEY_NUMPAD9) {
                    digit = sc - InputConstants.KEY_NUMPAD1 + 1;
                }
                if (digit >= 0) {
                    setValue((editor.typeDigit(axis, digit) - axis.min) / (double) (axis.max - axis.min));
                    return true;
                }
                if (key.isLeft() || key.isRight()) {
                    setValue((Math.clamp(axis.get() + (key.isRight() ? 1 : -1), axis.min, axis.max) - axis.min) / (double) (axis.max - axis.min));
                    return true;
                }
                return super.keyPressed(key);
            }
        });
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor ctx, int mx, int my, float dt) {
        ctx.fill(0, 0, width, height, 0x88000000);
        MenuArt.rounded(ctx, x - 5, y - 17, w + 10, step * 9 + 36, 5, 0xff17171a);
        String titleStr = editor.title();
        ctx.centeredText(font, font.plainSubstrByWidth(titleStr, w), width / 2, y - 13, 0xffffffff);
        ctx.centeredText(font, font.plainSubstrByWidth(editor.status, w), width / 2, y + 9 * step + 3, 0xffdddddd);
    }

    @Override
    public void close() {
        onClose();
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(parent);
    }
}
