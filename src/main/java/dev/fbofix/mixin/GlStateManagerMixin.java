package dev.fbofix.mixin;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.VertexSorter;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mods such as HandyPhone downscale the main framebuffer into a small one with
 * glBlitFramebuffer(COLOR, LINEAR) and then read that back. Vanilla F2 never does a
 * scaled blit. On the GLES-backed renderer the scaled blit leaves the target
 * unwritten (static / black). Do the same copy as a normal textured draw instead.
 * Only the main-framebuffer -> other-framebuffer scaled color blit is replaced.
 */
@Mixin(GlStateManager.class)
public abstract class GlStateManagerMixin {
    @Unique private static final Logger FBOFIX_LOG = LoggerFactory.getLogger("fbo-fix");
    @Unique private static boolean fbofix$logged;

    @Inject(method = "_glBlitFrameBuffer", at = @At("HEAD"), cancellable = true, require = 0)
    private static void fbofix$scaledBlit(int sx0, int sy0, int sx1, int sy1,
                                          int dx0, int dy0, int dx1, int dy1,
                                          int mask, int filter, CallbackInfo ci) {
        if (mask != GL11.GL_COLOR_BUFFER_BIT) return;
        if (sx0 != 0 || sy0 != 0 || dx0 != 0 || dy0 != 0) return;
        if (sx1 <= 0 || sy1 <= 0 || dx1 <= 0 || dy1 <= 0) return;
        if (sx1 == dx1 && sy1 == dy1) return;

        Framebuffer main = MinecraftClient.getInstance().getFramebuffer();
        if (main == null || sx1 != main.viewportWidth || sy1 != main.viewportHeight) return;
        if (GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING) != main.fbo) return;
        int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        if (draw == 0 || draw == main.fbo) return;

        boolean depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean blend = GL11.glIsEnabled(GL11.GL_BLEND);
        Matrix4f proj = new Matrix4f(RenderSystem.getProjectionMatrix());
        VertexSorter sorter = RenderSystem.getVertexSorting();
        try {
            // Framebuffer.draw masks alpha off; write alpha = 1 first so readbacks stay opaque.
            GlStateManager._colorMask(false, false, false, true);
            GlStateManager._clearColor(0.0f, 0.0f, 0.0f, 1.0f);
            GlStateManager._clear(GL11.GL_COLOR_BUFFER_BIT, false);
            GlStateManager._colorMask(true, true, true, true);

            main.setTexFilter(filter == GL11.GL_LINEAR ? GL11.GL_LINEAR : GL11.GL_NEAREST);
            main.draw(dx1, dy1);
            main.setTexFilter(GL11.GL_NEAREST);
        } finally {
            RenderSystem.setProjectionMatrix(proj, sorter);
            if (depth) GlStateManager._enableDepthTest();
            if (blend) GlStateManager._enableBlend();
        }
        if (!fbofix$logged) {
            fbofix$logged = true;
            FBOFIX_LOG.info("Replaced scaled glBlitFramebuffer ({}x{} -> {}x{}) with shader blit", sx1, sy1, dx1, dy1);
        }
        ci.cancel();
    }
}
