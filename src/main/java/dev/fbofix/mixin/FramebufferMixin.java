package dev.fbofix.mixin;

import com.mojang.blaze3d.platform.GlStateManager;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hypothesis: on GLES/ANGLE-backed GL, glClear(GL_DEPTH_BUFFER_BIT) on non-default
 * framebuffers can leave stale depth, so mod render-to-texture passes (camera
 * previews/captures) fail the depth test and come out black or glitchy.
 * Re-clear depth on custom framebuffers through glClearBufferfv (GLES 3.0 core),
 * which takes a different driver path than glClear.
 */
@Mixin(Framebuffer.class)
public abstract class FramebufferMixin {
    @Shadow public boolean useDepthAttachment;

    @Shadow public abstract void beginWrite(boolean setViewport);

    @Shadow public abstract void endWrite();

    @Inject(method = "clear", at = @At("TAIL"), require = 0)
    private void fbofix$reclearDepth(boolean getError, CallbackInfo ci) {
        if (!this.useDepthAttachment) {
            return;
        }
        if ((Object) this == MinecraftClient.getInstance().getFramebuffer()) {
            return;
        }
        this.beginWrite(false);
        GlStateManager._depthMask(true);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            GL30.glClearBufferfv(GL30.GL_DEPTH, 0, stack.floats(1.0f));
        }
        this.endWrite();
    }
}
