package dev.fbofix.mixin;

import com.mojang.blaze3d.platform.GlStateManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;

/**
 * Async PBO readback (glReadPixels into GL_PIXEL_PACK_BUFFER, later glMapBuffer) fails on the
 * GLES-backed renderer, so mods such as HandyPhone get no video frames. Plain glReadPixels
 * into client memory works (it is what photos use). Emulate the PBO: read synchronously into
 * client memory when a pack buffer is bound, and hand that memory out when the buffer is mapped.
 * Only RGBA/UNSIGNED_BYTE reads at offset 0 are emulated; everything else is untouched.
 */
@Mixin(GlStateManager.class)
public abstract class PboReadbackMixin {
    @Unique private static final Logger FBOFIX_PBO_LOG = LoggerFactory.getLogger("fbo-fix");
    @Unique private static final Map<Integer, ByteBuffer> FBOFIX_PBO = new HashMap<>();
    @Unique private static boolean fbofix$logged;

    @Inject(method = "_readPixels(IIIIIIJ)V", at = @At("HEAD"), cancellable = true, require = 0)
    private static void fbofix$readIntoClientMemory(int x, int y, int w, int h, int format, int type,
                                                    long offset, CallbackInfo ci) {
        if (offset != 0L || format != GL11.GL_RGBA || type != GL11.GL_UNSIGNED_BYTE) return;
        if (w <= 0 || h <= 0) return;
        int pbo = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        if (pbo == 0) return;

        int bytes = w * h * 4;
        ByteBuffer buf = FBOFIX_PBO.get(pbo);
        if (buf == null || buf.capacity() < bytes) {
            if (buf != null) MemoryUtil.memFree(buf);
            buf = MemoryUtil.memAlloc(bytes);
            FBOFIX_PBO.put(pbo, buf);
        }
        buf.clear();
        buf.limit(bytes);

        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
        try {
            GL11.glReadPixels(x, y, w, h, format, type, buf);
        } finally {
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, pbo);
        }
        if (!fbofix$logged) {
            fbofix$logged = true;
            FBOFIX_PBO_LOG.info("Emulating pixel-pack-buffer readback in client memory ({}x{})", w, h);
        }
        ci.cancel();
    }

    @Inject(method = "_glMapBuffer(II)Ljava/nio/ByteBuffer;", at = @At("HEAD"), cancellable = true, require = 0)
    private static void fbofix$mapClientMemory(int target, int access, CallbackInfoReturnable<ByteBuffer> cir) {
        if (target != GL21.GL_PIXEL_PACK_BUFFER) return;
        ByteBuffer buf = FBOFIX_PBO.get(GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING));
        if (buf != null) cir.setReturnValue(buf);
    }

    @Inject(method = "_glUnmapBuffer", at = @At("HEAD"), cancellable = true, require = 0)
    private static void fbofix$unmapClientMemory(int target, CallbackInfo ci) {
        if (target == GL21.GL_PIXEL_PACK_BUFFER
                && FBOFIX_PBO.containsKey(GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING))) {
            ci.cancel();
        }
    }

    @Inject(method = "_glDeleteBuffers", at = @At("HEAD"), require = 0)
    private static void fbofix$forget(int buffer, CallbackInfo ci) {
        ByteBuffer buf = FBOFIX_PBO.remove(buffer);
        if (buf != null) MemoryUtil.memFree(buf);
    }
}
