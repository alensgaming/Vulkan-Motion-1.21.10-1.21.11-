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

import java.util.Arrays;

@Environment(EnvType.CLIENT)
public class MotionBlurPipeline {
    private static final Logger LOGGER = LoggerFactory.getLogger("VulkanMotion.MotionBlurPipeline");

    private static final Identifier MOTION_BLUR_SHADER = Identifier.parse("vulkanmotion:motion_blur");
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

    private static final float TELEPORT_THRESHOLD = 10.0f;
    private static final float MIN_VELOCITY_THRESHOLD = 0.01f;
    private static final float MAX_VELOCITY_CLAMP = 0.5f;
    private static final float CAMERA_SHAKE_SENSITIVITY = 2.5f;
    private static final float MAX_EXPECTED_MOTION = 1.0f;
    private static final float MOTION_CURVE_POWER = 0.6f;
    private static final float MIN_BLUR_FLOOR = 0.02f;

    private final Minecraft client;
    private PostChain cachedPostChain = null;
    private Identifier cachedEffectId = null;

    private final VelocityFrame[] historyBuffer;
    private int historyIndex = 0;
    private int historyCount = 0;

    private boolean enabled = false;
    private float smoothedIntensity = 0.0f;

    private float currentVelocityX = 0.0f;
    private float currentVelocityY = 0.0f;
    private float smoothedVelocityX = 0.0f;
    private float smoothedVelocityY = 0.0f;
    private float cameraShakeIntensity = 0.0f;
    private float smoothedShake = 0.0f;

    private float prevYaw, prevPitch;
    private float prevPlayerX, prevPlayerY, prevPlayerZ;
    private boolean hasPreviousState = false;

    private Level lastDimension = null;
    private float avgFrameTime = 16.67f;
    private int unstableFrameCount = 0;
    private boolean failSafeTriggered = false;

    public MotionBlurPipeline() {
        this.client = Minecraft.getInstance();
        int maxHistory = Math.min(3, ModConfig.get().maxHistoryFrames);
        this.historyBuffer = new VelocityFrame[maxHistory];
        for (int i = 0; i < maxHistory; i++) {
            historyBuffer[i] = new VelocityFrame();
        }
    }

    public void onWorldRender() {
        ModConfig config = ModConfig.get();
        if (!config.enabled) {
            disabled = true;
            smoothedIntensity = 0.0f;
            return;
        }

        trackFrameTime();

        if (checkFailSafe()) {
            failSafeTriggered = true;
            enabled = false;
            return;
        }

        if (checkResetConditions()) {
            resetHistory();
            return;
        }

        computeVelocity();
        computeCameraShake();
        updateHistoryBuffer();

        enabled = shouldApplyBlur();

        if (enabled) {
            float targetIntensity = computeBlurIntensity(config);
            float smoothing = 0.3f;
            smoothedIntensity += (targetIntensity - smoothedIntensity) * smoothing;
            smoothedIntensity = clamp(0.0f, 1.0f, smoothedIntensity);
        } else {
            smoothedIntensity = 0.0f;
        }

        failSafeTriggered = false;
    }

    private void trackFrameTime() {
        float currentFrameTime = 1000.0f / Math.max(1, client.getFps());
        float frameVariance = Math.abs(currentFrameTime - avgFrameTime);
        avgFrameTime = avgFrameTime * 0.9f + currentFrameTime * 0.1f;

        if (frameVariance > avgFrameTime * 2.0f) {
            resetHistory();
        }
    }

    private boolean checkFailSafe() {
        if (!ModConfig.get().enableFailSafe || !hasPreviousState) return false;

        float currentFrameTime = 1000.0f / Math.max(1, client.getFps());
        float frameVariance = Math.abs(currentFrameTime - avgFrameTime);

        if (frameVariance > avgFrameTime * 3.0f) {
            unstableFrameCount++;
            if (unstableFrameCount > 3) {
                LOGGER.warn("Frame time spike detected, disabling blur for stability");
                return true;
            }
        } else {
            unstableFrameCount = Math.max(0, unstableFrameCount - 1);
        }
        return false;
    }

    private boolean checkResetConditions() {
        ModConfig config = ModConfig.get();

        if (client.screen != null && config.shouldResetOnUI()) return true;

        if (client.player != null && config.shouldResetOnTeleport() && hasPreviousState) {
            float dx = (float)(client.player.getX() - prevPlayerX);
            float dy = (float)(client.player.getY() - prevPlayerY);
            float dz = (float)(client.player.getZ() - prevPlayerZ);
            float dist = dx * dx + dy * dy + dz * dz;
            if (dist > TELEPORT_THRESHOLD * TELEPORT_THRESHOLD) {
                return true;
            }
        }

        Level currentDimension = client.level;
        if (currentDimension != null && lastDimension != null && currentDimension != lastDimension) {
            return true;
        }
        lastDimension = currentDimension;

        return false;
    }

    private void computeVelocity() {
        if (client.player == null) {
            currentVelocityX = 0.0f;
            currentVelocityY = 0.0f;
            return;
        }

        float currentYaw = client.player.getYRot();
        float currentPitch = client.player.getXRot();
        float playerX = (float) client.player.getX();
        float playerY = (float) client.player.getY();
        float playerZ = (float) client.player.getZ();

        if (!hasPreviousState) {
            prevYaw = currentYaw;
            prevPitch = currentPitch;
            prevPlayerX = playerX;
            prevPlayerY = playerY;
            prevPlayerZ = playerZ;
            hasPreviousState = true;
            currentVelocityX = 0.0f;
            currentVelocityY = 0.0f;
            return;
        }

        float yawDelta = deltaAngle(prevYaw, currentYaw);
        float pitchDelta = deltaAngle(prevPitch, currentPitch);

        float moveX = playerX - prevPlayerX;
        float moveY = playerY - prevPlayerY;
        float moveZ = playerZ - prevPlayerZ;

        float yawRad = (float) Math.toRadians(currentYaw);
        float forwardMove = -moveX * (float) Math.sin(yawRad) - moveZ * (float) Math.cos(yawRad);
        float strafeMove = moveX * (float) Math.cos(yawRad) - moveZ * (float) Math.sin(yawRad);

        ModConfig config = ModConfig.get();
        float velocityX = (-yawDelta * 20.0f + strafeMove * 30.0f) * config.velocityScale;
        float velocityY = (pitchDelta - moveY * 20.0f) * config.velocityScale;

        currentVelocityX = clamp(-MAX_VELOCITY_CLAMP, MAX_VELOCITY_CLAMP, velocityX);
        currentVelocityY = clamp(-MAX_VELOCITY_CLAMP, MAX_VELOCITY_CLAMP, velocityY);

        float smoothFactor = 0.3f;
        smoothedVelocityX += (currentVelocityX - smoothedVelocityX) * smoothFactor;
        smoothedVelocityY += (currentVelocityY - smoothedVelocityY) * smoothFactor;

        prevYaw = currentYaw;
        prevPitch = currentPitch;
        prevPlayerX = playerX;
        prevPlayerY = playerY;
        prevPlayerZ = playerZ;
    }

    private void computeCameraShake() {
        if (client.player == null || client.level == null) {
            cameraShakeIntensity = 0.0f;
            return;
        }

        float dx = (float)(client.player.getX() - prevPlayerX);
        float dy = (float)(client.player.getY() - prevPlayerY);
        float dz = (float)(client.player.getZ() - prevPlayerZ);

        float translationMagnitude = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);

        float yawDelta = Math.abs(deltaAngle(prevYaw, client.player.getYRot()));
        float pitchDelta = Math.abs(deltaAngle(prevPitch, client.player.getXRot()));
        float rotationMagnitude = (yawDelta + pitchDelta) * 0.5f;

        ModConfig config = ModConfig.get();
        float instantShake = (translationMagnitude * 10.0f + rotationMagnitude) * CAMERA_SHAKE_SENSITIVITY * config.shakeSensitivity;

        smoothedShake += (instantShake - smoothedShake) * 0.2f;
        cameraShakeIntensity = clamp(0.0f, 1.0f, smoothedShake);
    }

    private void updateHistoryBuffer() {
        int maxHistory = historyBuffer.length;
        VelocityFrame current = historyBuffer[historyIndex];
        current.velocityX = smoothedVelocityX;
        current.velocityY = smoothedVelocityY;
        current.intensity = cameraShakeIntensity;
        current.timestamp = System.nanoTime();

        historyIndex = (historyIndex + 1) % maxHistory;
        historyCount = Math.min(historyCount + 1, maxHistory);
    }

    private boolean hasVelocity() {
        float velocityMagnitude = (float) Math.sqrt(smoothedVelocityX * smoothedVelocityX + smoothedVelocityY * smoothedVelocityY);
        return velocityMagnitude > MIN_VELOCITY_THRESHOLD;
    }

    private float computeBlurIntensity(ModConfig config) {
        float velocityMagnitude = (float) Math.sqrt(smoothedVelocityX * smoothedVelocityX + smoothedVelocityY * smoothedVelocityY);

        float motionNorm = clamp(0.0f, 1.0f, velocityMagnitude / MAX_EXPECTED_MOTION);
        float smoothMotion = (float) Math.pow(motionNorm, MOTION_CURVE_POWER);

        float baseIntensity = Math.max(MIN_BLUR_FLOOR, smoothMotion);

        boolean isSprinting = client.player != null && client.player.isSprinting();
        float sprintBoost = isSprinting ? 1.4f : 1.0f;

        float shakeBoost = 1.0f + (cameraShakeIntensity * config.shakeSensitivity);

        float finalIntensity = baseIntensity * config.getBlurFactor() * sprintBoost * shakeBoost;

        return clamp(0.0f, 1.0f, finalIntensity);
    }

    public boolean shouldApplyBlur() {
        return smoothedIntensity > MIN_VELOCITY_THRESHOLD;
    }

    public void applyBlur() {
        if (!shouldApplyBlur()) {
            return;
        }
        if (!RenderSystem.isOnRenderThread()) return;

        try {
            int directions = ModConfig.get().blurDirections;
            Identifier effectId = pickDirectionalEffect(smoothedVelocityX, smoothedVelocityY, directions);

            if (cachedEffectId == null || !cachedEffectId.equals(effectId)) {
                cachedPostChain = null;
            }

            if (cachedPostChain == null) {
                cachedPostChain = client.getShaderManager().getPostChain(effectId, LevelTargetBundle.MAIN_TARGETS);
                cachedEffectId = effectId;
            }

            if (cachedPostChain != null) {
                RenderTarget mainTarget = client.getMainRenderTarget();
                if (mainTarget != null) {
                    cachedPostChain.process(mainTarget, GraphicsResourceAllocator.UNPOOLED);
                }
            }
        } catch (Exception e) {
            LOGGER.error("Error applying blur", e);
            cachedPostChain = null;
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

    public void onResize() {
        cachedPostChain = null;
        cachedEffectId = null;
    }

    public void resetAccumulator() {
        resetHistory();
    }

    private void resetHistory() {
        for (VelocityFrame frame : historyBuffer) {
            frame.velocityX = 0;
            frame.velocityY = 0;
            frame.intensity = 0;
            frame.timestamp = 0;
        }
        historyIndex = 0;
        historyCount = 0;
        smoothedIntensity = 0.0f;
        hasPreviousState = false;
        smoothedVelocityX = 0.0f;
        smoothedVelocityY = 0.0f;
        cameraShakeIntensity = 0.0f;
        smoothedShake = 0.0f;
        cachedPostChain = null;
        cachedEffectId = null;
    }

    public void onWorldChange() {
        resetHistory();
        lastDimension = null;
    }

    public void onDisconnect() {
        resetHistory();
        enabled = false;
        lastDimension = null;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        if (!enabled) resetHistory();
    }

    public float getVelocityX() {
        return smoothedVelocityX;
    }

    public float getVelocityY() {
        return smoothedVelocityY;
    }

    public float getBlurIntensity() {
        return smoothedIntensity;
    }

    public boolean isFailSafeTriggered() {
        return failSafeTriggered;
    }

    public int getSampleCount() {
        ModConfig config = ModConfig.get();
        return Math.min(config.sampleCount, Math.max(2, (int) (smoothedIntensity * 6 + 2)));
    }

    private float deltaAngle(float previous, float current) {
        float delta = current - previous;
        while (delta > 180.0f) delta -= 360.0f;
        while (delta < -180.0f) delta += 360.0f;
        return delta;
    }

    private float clamp(float min, float max, float val) {
        return Math.max(min, Math.min(max, val));
    }

    private boolean disabled = false;

    public void setDisabled(boolean disabled) {
        this.disabled = disabled;
    }

    public boolean isDisabled() {
        return disabled;
    }

    private static class VelocityFrame {
        float velocityX = 0;
        float velocityY = 0;
        float intensity = 0;
        long timestamp = 0;
    }
}