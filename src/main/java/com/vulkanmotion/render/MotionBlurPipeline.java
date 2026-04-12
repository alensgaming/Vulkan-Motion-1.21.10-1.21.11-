package com.vulkanmotion.render;

import com.vulkanmotion.config.ModConfig;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.LevelTargetBundle;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL13.*;
import static org.lwjgl.opengl.GL20.*;

@Environment(EnvType.CLIENT)
public class MotionBlurPipeline {
    private static final Logger LOGGER = LoggerFactory.getLogger("VulkanMotion.MotionBlurPipeline");

    private static final float TELEPORT_THRESHOLD = 10.0f;
    private static final float MIN_VELOCITY_THRESHOLD = 0.01f;
    private static final float MAX_VELOCITY_CLAMP = 0.5f;
    private static final float CAMERA_SHAKE_SENSITIVITY = 2.5f;
    private static final float MAX_EXPECTED_MOTION = 1.0f;
    private static final float MOTION_CURVE_POWER = 0.6f;
    private static final float MIN_BLUR_FLOOR = 0.02f;

    private static final String VERTEX_SHADER = 
        "#version 150\n" +
        "in vec2 Position;\n" +
        "in vec2 texCoord;\n" +
        "out vec2 vTexCoord;\n" +
        "void main() {\n" +
        "    vTexCoord = texCoord;\n" +
        "    gl_Position = vec4(Position, 0.0, 1.0);\n" +
        "}\n";

    private static final String FRAGMENT_SHADER = 
        "#version 150\n" +
        "uniform sampler2D DiffuseSampler;\n" +
        "uniform vec2 Velocity;\n" +
        "uniform float BlurStrength;\n" +
        "in vec2 vTexCoord;\n" +
        "out vec4 fragColor;\n" +
        "void main() {\n" +
        "    vec2 vel = Velocity * BlurStrength;\n" +
        "    if (length(vel) < 0.0001) {\n" +
        "        fragColor = texture(DiffuseSampler, vTexCoord);\n" +
        "        return;\n" +
        "    }\n" +
        "    vec4 color = vec4(0.0);\n" +
        "    float total = 0.0;\n" +
        "    for (int i = -4; i <= 4; i++) {\n" +
        "        float t = float(i) / 4.0;\n" +
        "        float weight = 1.0 - abs(t);\n" +
        "        color += texture(DiffuseSampler, vTexCoord + vel * t) * weight;\n" +
        "        total += weight;\n" +
        "    }\n" +
        "    fragColor = color / total;\n" +
        "}\n";

    private final Minecraft client;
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

    private int shaderProgram = 0;
    private int vaoId = 0;
    private boolean glInitialized = false;

    public MotionBlurPipeline() {
        this.client = Minecraft.getInstance();
    }

    public void onWorldRender() {
        ModConfig config = ModConfig.get();
        if (!config.enabled) {
            enabled = false;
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
            resetAccumulator();
            return;
        }

        computeVelocity();
        computeCameraShake();

        enabled = hasVelocity();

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
            resetAccumulator();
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

    private static final Identifier[] DIRECTIONAL_EFFECTS = new Identifier[] {
        Identifier.parse("vulkanmotion:motion_blur_e"),
        Identifier.parse("vulkanmotion:motion_blur_ne"),
        Identifier.parse("vulkanmotion:motion_blur_n"),
        Identifier.parse("vulkanmotion:motion_blur_nw"),
        Identifier.parse("vulkanmotion:motion_blur_w"),
        Identifier.parse("vulkanmotion:motion_blur_sw"),
        Identifier.parse("vulkanmotion:motion_blur_s"),
        Identifier.parse("vulkanmotion:motion_blur_se"),
        Identifier.parse("vulkanmotion:motion_blur_ene"),
        Identifier.parse("vulkanmotion:motion_blur_nne"),
        Identifier.parse("vulkanmotion:motion_blur_nnw"),
        Identifier.parse("vulkanmotion:motion_blur_wnw"),
        Identifier.parse("vulkanmotion:motion_blur_ssw"),
        Identifier.parse("vulkanmotion:motion_blur_sse"),
        Identifier.parse("vulkanmotion:motion_blur_ese")
    };

    private net.minecraft.client.renderer.PostChain cachedPostChain = null;
    private int lastRadius = -1;

    public void applyBlur() {
        if (!shouldApplyBlur()) return;
        
        try {
            float velX = smoothedVelocityX;
            float velY = smoothedVelocityY;
            
            float angle = 0;
            if (Math.abs(velX) > 0.0001f || Math.abs(velY) > 0.0001f) {
                angle = (float) Math.toDegrees(Math.atan2(velY, velX));
            }
            
            int dirIndex = Math.round(angle / 22.5f);
            dirIndex = ((dirIndex % 16) + 16) % 16;
            
            float radiusFloat = smoothedIntensity * 10.0f;
            int radius = (int) radiusFloat;
            if (radius < 1) radius = 1;
            if (radius > 10) radius = 10;
            
            Identifier effectId = Identifier.parse("vulkanmotion:motion_blur_" + getDirectionName(dirIndex) + "_" + radius);
            
            if (cachedPostChain == null || lastRadius != radius) {
                cachedPostChain = client.getShaderManager().getPostChain(effectId, LevelTargetBundle.MAIN_TARGETS);
                lastRadius = radius;
                LOGGER.debug("Loaded blur shader: {} radius={}", effectId, radius);
            }
            
            if (cachedPostChain == null) {
                return;
            }
            
            RenderTarget target = client.getMainRenderTarget();
            if (target != null) {
                cachedPostChain.process(target, GraphicsResourceAllocator.UNPOOLED);
            }
        } catch (Exception e) {
            LOGGER.error("Error applying blur", e);
            cachedPostChain = null;
            lastRadius = -1;
        }
    }
    
    private String getDirectionName(int index) {
        String[] dirs = {"e","ne","n","nw","w","sw","s","se","ene","nne","nnw","wnw","ssw","sse","ese","e"};
        return dirs[Math.abs(index) % dirs.length];
    }

    public void onResize() {
    }

    public void resetAccumulator() {
        hasPreviousState = false;
        smoothedIntensity = 0.0f;
        smoothedVelocityX = 0.0f;
        smoothedVelocityY = 0.0f;
        cameraShakeIntensity = 0.0f;
        smoothedShake = 0.0f;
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

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        if (!enabled) resetAccumulator();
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

    private float deltaAngle(float previous, float current) {
        float delta = current - previous;
        while (delta > 180.0f) delta -= 360.0f;
        while (delta < -180.0f) delta += 360.0f;
        return delta;
    }

    private float clamp(float min, float max, float val) {
        return Math.max(min, Math.min(max, val));
    }
}