package com.vulkanmotion.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.blaze3d.systems.RenderSystem;
import com.vulkanmotion.config.ModConfig;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelTargetBundle;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Environment(EnvType.CLIENT)
public class MotionBlurPipeline {
    private static final Logger LOGGER = LoggerFactory.getLogger("VulkanMotion.MotionBlurPipeline");

    private static final double TELEPORT_THRESHOLD = 10.0;
    private static final int MAX_MENU_BLUR_RADIUS = 14;
    private static final float MIN_VELOCITY_FOR_BLUR = 0.15f;
    private static final float SUDDEN_MOTION_THRESHOLD = 0.8f;
    private static final int IDLE_FRAMES_TO_RESET = 3;

    private static final Identifier MOTION_BLUR_SHADER = Identifier.parse("vulkanmotion:motion_blur");

    private final FramebufferManager framebufferManager;
    private final Minecraft client;

    private static final Identifier[] DIRECTIONAL_EFFECTS_8 = new Identifier[] {
        Identifier.parse("vulkanmotion:motion_blur_e"),
        Identifier.parse("vulkanmotion:motion_blur_ne"),
        Identifier.parse("vulkanmotion:motion_blur_n"),
        Identifier.parse("vulkanmotion:motion_blur_nw"),
        Identifier.parse("vulkanmotion:motion_blur_w"),
        Identifier.parse("vulkanmotion:motion_blur_sw"),
        Identifier.parse("vulkanmotion:motion_blur_s"),
        Identifier.parse("vulkanmotion:motion_blur_se")
    };

    private static final Identifier[] DIRECTIONAL_EFFECTS_16 = new Identifier[] {
        Identifier.parse("vulkanmotion:motion_blur_e"),
        Identifier.parse("vulkanmotion:motion_blur_ene"),
        Identifier.parse("vulkanmotion:motion_blur_ne"),
        Identifier.parse("vulkanmotion:motion_blur_nne"),
        Identifier.parse("vulkanmotion:motion_blur_n"),
        Identifier.parse("vulkanmotion:motion_blur_nnw"),
        Identifier.parse("vulkanmotion:motion_blur_nw"),
        Identifier.parse("vulkanmotion:motion_blur_wnw"),
        Identifier.parse("vulkanmotion:motion_blur_w"),
        Identifier.parse("vulkanmotion:motion_blur_ssw"),
        Identifier.parse("vulkanmotion:motion_blur_sw"),
        Identifier.parse("vulkanmotion:motion_blur_ssw"),
        Identifier.parse("vulkanmotion:motion_blur_s"),
        Identifier.parse("vulkanmotion:motion_blur_sse"),
        Identifier.parse("vulkanmotion:motion_blur_se"),
        Identifier.parse("vulkanmotion:motion_blur_ese")
    };

    private boolean enabled = false;
    private float smoothedIntensity = 0.0f;
    private int appliedBlurRadius = 0;
    private int originalMenuBlur = -1;
    private boolean hasPositionSample = false;
    private boolean missingEffectWarningLogged = false;

    private float directionX = 0.0f;
    private float directionY = 0.0f;
    private float motionMagnitude = 0.0f;
    private float prevMotionMagnitude = 0.0f;
    private int idleFrameCounter = 0;

    private double lastCamX, lastCamY, lastCamZ;
    private float lastYaw, lastPitch;
    private Level lastDimension = null;
    private float lastFrameTime = 16.67f;
    private float avgFrameTime = 16.67f;

    public MotionBlurPipeline(FramebufferManager framebufferManager) {
        this.client = Minecraft.getInstance();
        this.framebufferManager = framebufferManager;
    }

    public void onWorldRender() {
        ModConfig config = ModConfig.get();
        if (!config.enabled) {
            disableAndRestore();
            return;
        }
        if (checkResetConditions()) {
            resetAccumulator();
            return;
        }

        trackFrameTime();
        
        if (checkSuddenMotion()) {
            resetAccumulator();
            return;
        }

        enabled = true;
        sampleMotionVector();

        float targetBlur = computeTargetIntensity(config);
        
        float motionDelta = Math.abs(motionMagnitude - prevMotionMagnitude);
        
        if (motionMagnitude < config.motionThreshold) {
            idleFrameCounter++;
            if (idleFrameCounter >= IDLE_FRAMES_TO_RESET) {
                smoothedIntensity = 0.0f;
            }
        } else {
            idleFrameCounter = 0;
            float smoothing = motionDelta > 0.3f ? 0.4f : 0.2f;
            smoothedIntensity += (targetBlur - smoothedIntensity) * smoothing;
        }
        
        smoothedIntensity = clamp01(smoothedIntensity);
        prevMotionMagnitude = motionMagnitude;
    }

    private void trackFrameTime() {
        float currentFrameTime = 1000.0f / Math.max(1, client.getFps());
        float frameVariance = Math.abs(currentFrameTime - avgFrameTime);
        
        if (frameVariance > avgFrameTime * 2.0f) {
            resetAccumulator();
        }
        
        avgFrameTime = avgFrameTime * 0.9f + currentFrameTime * 0.1f;
        lastFrameTime = currentFrameTime;
    }

    private boolean checkSuddenMotion() {
        float motionDelta = Math.abs(motionMagnitude - prevMotionMagnitude);
        return motionDelta > SUDDEN_MOTION_THRESHOLD;
    }

    private boolean checkResetConditions() {
        ModConfig config = ModConfig.get();
        
        if (client.screen != null && config.shouldResetOnUI()) return true;
        
        if (client.player != null && config.shouldResetOnTeleport()) {
            double dx = client.player.getX() - lastCamX;
            double dy = client.player.getY() - lastCamY;
            double dz = client.player.getZ() - lastCamZ;
            if ((dx * dx + dy * dy + dz * dz) > TELEPORT_THRESHOLD * TELEPORT_THRESHOLD) {
                return true;
            }
            lastCamX = client.player.getX();
            lastCamY = client.player.getY();
            lastCamZ = client.player.getZ();
        }
        
        Level currentDimension = client.level;
        if (currentDimension != null && lastDimension != null && currentDimension != lastDimension) {
            return true;
        }
        lastDimension = currentDimension;
        
        return false;
    }

    public boolean shouldApplyBlur() {
        ModConfig config = ModConfig.get();
        return enabled && motionMagnitude >= config.motionThreshold && smoothedIntensity > MIN_VELOCITY_FOR_BLUR;
    }

    public void applyBlur() {
        if (!shouldApplyBlur()) {
            restoreMenuBlurSetting();
            return;
        }
        if (!RenderSystem.isOnRenderThread()) return;

        try {
            if (motionMagnitude < ModConfig.get().motionThreshold) {
                restoreMenuBlurSetting();
                return;
            }

            int blurRadius = Math.round(smoothedIntensity * MAX_MENU_BLUR_RADIUS);
            blurRadius = Math.max(1, Math.min(MAX_MENU_BLUR_RADIUS, blurRadius));

            applyDirectionalBlur(blurRadius);
        } catch (Exception e) {
            LOGGER.error("Error applying blur", e);
            disableAndRestore();
        }
    }

    private void captureOriginalMenuBlurIfNeeded() {
        if (originalMenuBlur < 0 && client.options != null) {
            originalMenuBlur = client.options.getMenuBackgroundBlurriness();
        }
    }

    private void applyDirectionalBlur(int blurRadius) {
        if (!RenderSystem.isOnRenderThread()) return;
        
        if (blurRadius <= 0) {
            restoreMenuBlurSetting();
            return;
        }

        captureOriginalMenuBlurIfNeeded();
        
        if (appliedBlurRadius != blurRadius) {
            client.options.menuBackgroundBlurriness().set(blurRadius);
            appliedBlurRadius = blurRadius;
        }

        int directions = ModConfig.get().blurDirections;
        Identifier effectId = pickDirectionalEffect(directionX, directionY, directions);
        
        try {
            PostChain postChain = client.getShaderManager().getPostChain(effectId, LevelTargetBundle.MAIN_TARGETS);
            if (postChain != null) {
                RenderTarget mainTarget = client.getMainRenderTarget();
                if (mainTarget != null) {
                    postChain.process(mainTarget, GraphicsResourceAllocator.UNPOOLED);
                }
            }
        } catch (Exception e) {
            LOGGER.warn("Directional blur failed", e);
        }
    }

    private Identifier pickDirectionalEffect(float x, float y, int directions) {
        if (Math.abs(x) < 0.0001f && Math.abs(y) < 0.0001f) {
            return directions == 16 ? DIRECTIONAL_EFFECTS_16[0] : DIRECTIONAL_EFFECTS_8[0];
        }
        float angle = (float) Math.atan2(y, x);
        float segment = (float) Math.PI * 2.0f / directions;
        int index = Math.round(angle / segment);
        index = Math.floorMod(index, directions);
        return directions == 16 ? DIRECTIONAL_EFFECTS_16[index] : DIRECTIONAL_EFFECTS_8[index];
    }

    private void restoreMenuBlurSetting() {
        if (client.options == null) return;
        if (originalMenuBlur >= 0) {
            int current = client.options.getMenuBackgroundBlurriness();
            if (current != originalMenuBlur) {
                client.options.menuBackgroundBlurriness().set(originalMenuBlur);
            }
        }
        appliedBlurRadius = 0;
    }

    private float computeTargetIntensity(ModConfig config) {
        float base = config.getBlurFactor();
        float velocity = motionMagnitude;
        
        float quadraticCurve = velocity * velocity;
        float cinematicCurve = (float) Math.pow(quadraticCurve, 1.5);
        
        float velocityBoost = 1.0f + (velocity * 0.5f);
        
        return clamp01(base * cinematicCurve * velocityBoost);
    }

    private void sampleMotionVector() {
        if (client.player == null) {
            motionMagnitude = 0.0f;
            directionX = 0.0f;
            directionY = 0.0f;
            return;
        }

        double px = client.player.getX();
        double py = client.player.getY();
        double pz = client.player.getZ();
        float yaw = client.player.getYRot();
        float pitch = client.player.getXRot();

        if (!hasPositionSample) {
            hasPositionSample = true;
            lastCamX = px;
            lastCamY = py;
            lastCamZ = pz;
            lastYaw = yaw;
            lastPitch = pitch;
            motionMagnitude = 0.0f;
            directionX = 0.0f;
            directionY = 0.0f;
            return;
        }

        float dyaw = deltaAngle(lastYaw, yaw);
        float dpitch = deltaAngle(lastPitch, pitch);

        double dx = px - lastCamX;
        double dy = py - lastCamY;
        double dz = pz - lastCamZ;

        boolean isSprinting = client.player.isSprinting();
        float sprintBoost = isSprinting ? 1.4f : 1.0f;

        float screenX = -dyaw * 1.2f + (float)dx * 20.0f * sprintBoost;
        float screenY = dpitch * 1.0f - (float)dy * 15.0f;

        float magnitude = (float) Math.sqrt(screenX * screenX + screenY * screenY);
        float targetMagnitude = clamp01(magnitude / 25.0f);
        
        if (magnitude > 0.0001f) {
            directionX = screenX / magnitude;
            directionY = screenY / magnitude;
        }

        motionMagnitude = targetMagnitude;

        lastCamX = px;
        lastCamY = py;
        lastCamZ = pz;
        lastYaw = yaw;
        lastPitch = pitch;
    }

    private float deltaAngle(float previous, float current) {
        float delta = current - previous;
        while (delta > 180.0f) delta -= 360.0f;
        while (delta < -180.0f) delta += 360.0f;
        return delta;
    }

    private float clamp01(float value) {
        return Math.max(0.0f, Math.min(1.0f, value));
    }

    private void disableAndRestore() {
        enabled = false;
        smoothedIntensity = 0.0f;
        directionX = 0.0f;
        directionY = 0.0f;
        motionMagnitude = 0.0f;
        prevMotionMagnitude = 0.0f;
        idleFrameCounter = 0;
        restoreMenuBlurSetting();
    }

    public void onResize() {
    }

    public void resetAccumulator() {
        smoothedIntensity = 0.0f;
        appliedBlurRadius = 0;
        hasPositionSample = false;
        directionX = 0.0f;
        directionY = 0.0f;
        motionMagnitude = 0.0f;
        prevMotionMagnitude = 0.0f;
        idleFrameCounter = 0;
        if (client.player != null) {
            lastCamX = client.player.getX();
            lastCamY = client.player.getY();
            lastCamZ = client.player.getZ();
            lastYaw = client.player.getYRot();
            lastPitch = client.player.getXRot();
        }
        restoreMenuBlurSetting();
    }

    public void onWorldChange() {
        resetAccumulator();
        lastDimension = null;
    }

    public void onDisconnect() {
        resetAccumulator();
        enabled = false;
        lastDimension = null;
    }

    public boolean isEnabled() { return enabled; }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        if (!enabled) resetAccumulator();
    }
}