package com.vulkanmotion.config;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

@Environment(EnvType.CLIENT)
public class ModConfig {
    public static final Logger LOGGER = LoggerFactory.getLogger("VulkanMotion");

    private static final Path CONFIG_PATH = FabricLoader.getInstance().getConfigDir().resolve("vulkanmotion.properties");

    public boolean enabled = true;
    public int blurStrength = 50;
    public int blurDirections = 16;
    public float motionThreshold = 0.02f;
    public boolean resetOnUI = true;
    public boolean resetOnTeleport = true;
    public float velocityScale = 0.015f;
    public int sampleCount = 6;
    public float shakeSensitivity = 1.0f;
    public boolean enableFailSafe = true;
    public int maxHistoryFrames = 2;

    private static final ModConfig INSTANCE = new ModConfig();
    public static ModConfig get() { return INSTANCE; }

    public void load() {
        Properties props = new Properties();
        if (Files.exists(CONFIG_PATH)) {
            try (InputStream in = Files.newInputStream(CONFIG_PATH)) {
                props.load(in);
            } catch (IOException e) {
                LOGGER.error("Failed to load config", e);
            }
        }
        enabled = Boolean.parseBoolean(props.getProperty("enabled", "true"));
        blurStrength = parseIntSafe(props.getProperty("blurStrength"), 50, 0, 100);
        blurDirections = parseIntSafe(props.getProperty("blurDirections"), 16, 8, 16);
        motionThreshold = parseFloatSafe(props.getProperty("motionThreshold"), 0.02f, 0.01f, 0.1f);
        resetOnUI = Boolean.parseBoolean(props.getProperty("resetOnUI", "true"));
        resetOnTeleport = Boolean.parseBoolean(props.getProperty("resetOnTeleport", "true"));
        velocityScale = parseFloatSafe(props.getProperty("velocityScale"), 0.015f, 0.005f, 0.05f);
        sampleCount = parseIntSafe(props.getProperty("sampleCount"), 6, 2, 8);
        shakeSensitivity = parseFloatSafe(props.getProperty("shakeSensitivity"), 1.0f, 0.0f, 3.0f);
        enableFailSafe = Boolean.parseBoolean(props.getProperty("enableFailSafe", "true"));
        maxHistoryFrames = parseIntSafe(props.getProperty("maxHistoryFrames"), 2, 1, 3);
        LOGGER.info("Config loaded: enabled={}, blurStrength={}, threshold={}", enabled, blurStrength, motionThreshold);
    }

    public void save() {
        Properties props = new Properties();
        props.setProperty("enabled", String.valueOf(enabled));
        props.setProperty("blurStrength", String.valueOf(blurStrength));
        props.setProperty("blurDirections", String.valueOf(blurDirections));
        props.setProperty("motionThreshold", String.valueOf(motionThreshold));
        props.setProperty("resetOnUI", String.valueOf(resetOnUI));
        props.setProperty("resetOnTeleport", String.valueOf(resetOnTeleport));
        props.setProperty("velocityScale", String.valueOf(velocityScale));
        props.setProperty("sampleCount", String.valueOf(sampleCount));
        props.setProperty("shakeSensitivity", String.valueOf(shakeSensitivity));
        props.setProperty("enableFailSafe", String.valueOf(enableFailSafe));
        props.setProperty("maxHistoryFrames", String.valueOf(maxHistoryFrames));
        try (OutputStream out = Files.newOutputStream(CONFIG_PATH)) {
            props.store(out, "Vulkan Motion Configuration");
            LOGGER.info("Config saved");
        } catch (IOException e) {
            LOGGER.error("Failed to save config", e);
        }
    }

    public float getBlurFactor() { return blurStrength / 100.0f; }
    public boolean shouldResetOnTeleport() { return resetOnTeleport; }
    public boolean shouldResetOnUI() { return resetOnUI; }

    private int parseIntSafe(String val, int def, int min, int max) {
        try { return Math.max(min, Math.min(max, Integer.parseInt(val))); } catch (Exception e) { return def; }
    }
    private float parseFloatSafe(String val, float def, float min, float max) {
        try { return Math.max(min, Math.min(max, Float.parseFloat(val))); } catch (Exception e) { return def; }
    }
}