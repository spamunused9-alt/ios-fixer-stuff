package dev.fbofix.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.texture.NativeImage;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Vanilla reads a texture back with glGetTexImage, which GLES does not have and which
 * the translation layer has to emulate. It works for the main framebuffer texture (F2)
 * but mods read other textures (e.g. a downscaled camera framebuffer). For any texture
 * other than the main framebuffer's, read it through a temporary FBO + glReadPixels,
 * which is plain GLES 3.0.
 */
@Mixin(NativeImage.class)
public abstract class NativeImageMixin {
    @Unique private static final Logger FBOFIX_LOG = LoggerFactory.getLogger("fbo-fix");
    @Unique private static int fbofix$logs;

    @Shadow private long pointer;

    @Shadow public abstract int getWidth();

    @Shadow public abstract int getHeight();

    @Shadow public abstract NativeImage.Format getFormat();

    @Inject(method = "loadFromTextureImage", at = @At("HEAD"), cancellable = true, require = 0)
    private void fbofix$readViaFbo(int level, boolean removeAlpha, CallbackInfo ci) {
        if (level != 0 || this.pointer == 0L || this.getFormat() != NativeImage.Format.RGBA) return;
        int tex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        Framebuffer main = MinecraftClient.getInstance().getFramebuffer();
        if (tex == 0 || (main != null && tex == main.getColorAttachment())) return;

        int w = this.getWidth();
        int h = this.getHeight();
        int prevRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int prevPackBuf = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        int prevAlign = GL11.glGetInteger(GL11.GL_PACK_ALIGNMENT);
        int fbo = GL30.glGenFramebuffers();
        boolean ok = false;
        try {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, fbo);
            GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                    GL11.GL_TEXTURE_2D, tex, 0);
            if (GL30.glCheckFramebufferStatus(GL30.GL_READ_FRAMEBUFFER) == GL30.GL_FRAMEBUFFER_COMPLETE) {
                GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
                GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
                GL11.nglReadPixels(0, 0, w, h, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, this.pointer);
                ok = true;
            }
        } finally {
            GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, prevAlign);
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, prevPackBuf);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevRead);
            GL30.glDeleteFramebuffers(fbo);
        }
        if (!ok) return;

        if (removeAlpha) {
            long end = this.pointer + (long) w * h * 4L;
            for (long p = this.pointer + 3L; p < end; p += 4L) {
                MemoryUtil.memPutByte(p, (byte) -1);
            }
        }
        if (fbofix$logs < 3) {
            fbofix$logs++;
            int c = MemoryUtil.memGetInt(this.pointer + ((long) (h / 2) * w + w / 2) * 4L);
            FBOFIX_LOG.info("Read texture {} ({}x{}) via FBO; center pixel (ABGR int) = 0x{}",
                    tex, w, h, Integer.toHexString(c));
        }
        ci.cancel();
    }
}
