package com.vulkanmotion.mixin;

import com.vulkanmotion.VulkanMotion;
import com.vulkanmotion.compat.RendererDetector;
import com.vulkanmotion.config.ModConfig;
import com.vulkanmotion.render.MotionBlurPipeline;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {

    @Shadow private Minecraft minecraft;

    @Inject(
        method = "render",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GameRenderer;renderLevel(Lnet/minecraft/client/DeltaTracker;)V",
            shift = At.Shift.AFTER
        )
    )
    private void onAfterWorldRender(DeltaTracker tickCounter, boolean renderLevel, CallbackInfo ci) {
        if (minecraft.level == null || minecraft.player == null) return;
        if (!RendererDetector.checkSafeToRender()) return;
        if (!ModConfig.get().enabled) return;
        VulkanMotion instance = VulkanMotion.getInstance();
        if (instance == null || !instance.isInitialized()) return;
        try {
            instance.getMotionBlurPipeline().onWorldRender();
        } catch (Exception e) {
            VulkanMotion.LOGGER.error("Error in motion blur render", e);
        }
    }

    @Inject(
        method = "render",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/Gui;render(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/client/DeltaTracker;)V",
            shift = At.Shift.BEFORE
        )
    )
    private void onBeforeHudRender(DeltaTracker tickCounter, boolean renderLevel, CallbackInfo ci) {
        if (minecraft.level == null || minecraft.player == null) return;
        if (!RendererDetector.checkSafeToRender()) return;
        if (!ModConfig.get().enabled) return;
        VulkanMotion instance = VulkanMotion.getInstance();
        if (instance == null || !instance.isInitialized()) return;
        try {
            MotionBlurPipeline pipeline = instance.getMotionBlurPipeline();
            if (pipeline.shouldApplyBlur()) pipeline.applyBlur();
        } catch (Exception e) {
            VulkanMotion.LOGGER.error("Error applying motion blur", e);
        }
    }

    @Inject(method = "resize", at = @At("HEAD"))
    private void onResize(int width, int height, CallbackInfo ci) {
        VulkanMotion instance = VulkanMotion.getInstance();
        if (instance == null || !instance.isInitialized()) return;
        try {
            instance.getMotionBlurPipeline().onResize();
        } catch (Exception e) {
            VulkanMotion.LOGGER.error("Error on resize", e);
        }
    }
}
