package dev.sprintbridge.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import dev.sprintbridge.client.credits.CreditPixels;
import java.io.IOException;
import java.io.InputStream;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.util.HexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

final class CreditArtwork {
    private static final String CERTIFICATE = "521a87af6fab8e4671747789cdc7a1a377b71534092c50fe4d00231a148040b4";
    private static final Identifier IMAGE = Identifier.fromNamespaceAndPath("sprintbridge", "signed_credit_card");
    private static boolean loaded, verified;

    private static InputStream resource(String name) throws IOException {
        var stream = CreditArtwork.class.getResourceAsStream("/dev/sprintbridge/credits/" + name);
        if (stream == null) throw new IOException("Missing credit signature material");
        return stream;
    }

    private static boolean verify(byte[] pixels) throws IOException, GeneralSecurityException {
        try (var certificate = resource("release.cer"); var signature = resource("notice.sig")) {
            var signer = CertificateFactory.getInstance("X.509").generateCertificate(certificate);
            byte[] fingerprint = MessageDigest.getInstance("SHA-256").digest(signer.getEncoded());
            if (!MessageDigest.isEqual(fingerprint, HexFormat.of().parseHex(CERTIFICATE))) return false;
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(signer.getPublicKey());
            verifier.update(pixels);
            return verifier.verify(signature.readNBytes(4096));
        }
    }

    static boolean available() {
        if (loaded) return verified;
        loaded = true;
        try {
            byte[] pixels = CreditPixels.assemble();
            if (!verify(pixels)) return false;
            var image = new NativeImage(CreditPixels.WIDTH, CreditPixels.HEIGHT, false);
            for (int i = 0; i < pixels.length; i++) {
                int a = pixels[i] & 0xFF;
                image.setPixelABGR(i % CreditPixels.WIDTH, i / CreditPixels.WIDTH, (a << 24) | 0xFFFFFF);
            }
            var texture = new DynamicTexture(() -> "DanielAtias credits", image) {
                {
                    this.sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
                }
            };
            Minecraft.getInstance().getTextureManager().register(IMAGE, texture);
            verified = true;
        } catch (IOException | GeneralSecurityException | IllegalArgumentException | IndexOutOfBoundsException | java.nio.BufferUnderflowException | NoClassDefFoundError e) {
            com.mojang.logging.LogUtils.getLogger().warn("Could not verify the Speed Telly credits", e);
        }
        return verified;
    }

    static void drawHeading(GuiGraphicsExtractor ctx, int screenWidth, int y) {
        int width = CreditPixels.HEADING_WIDTH / 4;
        ctx.blit(RenderPipelines.GUI_TEXTURED, IMAGE, (screenWidth - width) / 2, y, 0.0f, 0.0f, width, CreditPixels.HEADING_HEIGHT / 4,
                CreditPixels.HEADING_WIDTH, CreditPixels.HEADING_HEIGHT, CreditPixels.WIDTH, CreditPixels.HEIGHT, 0xffffffff);
    }

    static void draw(GuiGraphicsExtractor ctx, int centerX, int y, int width, int sourceY, int sourceHeight) {
        int height = Math.max(1, Math.round(width * sourceHeight / (float) CreditPixels.WIDTH));
        ctx.blit(RenderPipelines.GUI_TEXTURED, IMAGE, centerX - width / 2, y, 0.0f, (float) sourceY, width, height,
                CreditPixels.WIDTH, sourceHeight, CreditPixels.WIDTH, CreditPixels.HEIGHT, 0xffffffff);
    }

    private CreditArtwork() {}
}
