package dev.sprintbridge.client;

import dev.sprintbridge.client.credits.CreditPixels;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class ContributorScreen extends Screen {
    private final Screen parent;

    ContributorScreen(Screen parent) {
        super(Component.literal("Credits"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        addRenderableWidget(Button.builder(Component.translatable("gui.back"), button -> onClose())
                .bounds(width / 2 - 65, height - 30, 130, 20).build());
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(parent);
    }

    @Override
    public Component getNarrationMessage() {
        return Component.literal("Credits. Developer: DanielAtias. Playtester: GriGlow. Security Guardian: aliaggah.");
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor ctx, int mx, int my, float delta) {
        ctx.fill(0, 0, width, height, 0xff101318);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor ctx, int mx, int my, float delta) {
        super.extractRenderState(ctx, mx, my, delta);
        int card = Math.max(1, Math.min(350, Math.min(width - 16, (height - 65) * CreditPixels.WIDTH / CreditPixels.ROLE_HEIGHT)));
        int cardHeight = Math.round(card * CreditPixels.ROLE_HEIGHT / (float) CreditPixels.WIDTH);
        int y = (height - 20 - cardHeight) / 2;
        ctx.centeredText(font, getTitle(), width / 2, y - 17, 0xffb5c4cd);
        if (CreditArtwork.available()) {
            CreditArtwork.draw(ctx, width / 2, y, card, CreditPixels.ROLE_Y, CreditPixels.ROLE_HEIGHT);
        } else {
            int row = 0;
            for (String line : new String[]{"Developer: DanielAtias", "Playtester: GriGlow", "Security Guardian: aliaggah", "Credits unverified"}) {
                ctx.centeredText(font, line, width / 2, y + row++ * 13, 0xffffffff);
            }
        }
    }
}
