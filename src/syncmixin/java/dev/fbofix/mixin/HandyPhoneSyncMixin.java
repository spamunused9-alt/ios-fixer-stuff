package dev.fbofix.mixin;

import org.lwjgl.opengl.GL11;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * HandyPhone's clip / video-call capture guards its pixel-buffer reads with GL fences. On the
 * GLES-backed renderer the fence calls fail (a WAIT_FAILED result silently drops every frame,
 * which ends as "Couldn't record the clip"). The readback is already synchronous (see
 * PboReadbackMixin), so make the fences trivially signaled. No-op if HandyPhone is absent.
 */
@Mixin(targets = {
        "dev.migzu.handyphone.client.clip.ClipCapture",
        "dev.migzu.handyphone.client.clip.VideoCallCapture"
})
public abstract class HandyPhoneSyncMixin {
    private static final int GL_ALREADY_SIGNALED = 0x911A;

    @Redirect(method = {"capture", "beginFrame", "onWorldRendered"},
            at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL32;glFenceSync(II)J", remap = false),
            remap = false, require = 0)
    private long fbofix$fence(int condition, int flags) {
        GL11.glFlush();
        return 1L;
    }

    @Redirect(method = {"collect", "collectDoll"},
            at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL32;glClientWaitSync(JIJ)I", remap = false),
            remap = false, require = 0)
    private int fbofix$wait(long sync, int flags, long timeout) {
        return GL_ALREADY_SIGNALED;
    }

    @Redirect(method = {"collect", "collectDoll", "release", "closeDoll", "close"},
            at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL32;glDeleteSync(J)V", remap = false),
            remap = false, require = 0)
    private void fbofix$deleteSync(long sync) {
    }
}
