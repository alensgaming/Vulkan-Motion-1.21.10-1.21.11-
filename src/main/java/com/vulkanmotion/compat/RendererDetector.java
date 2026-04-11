package com.vulkanmotion.compat;

import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class RendererDetector {
    private static final Logger LOGGER = LoggerFactory.getLogger("VulkanMotion.RendererDetector");

    public enum RendererType {
        VANILLA,
        SODIUM,
        VULKANMOD,
        IRIS,
        UNKNOWN
    }

    private static RendererType cachedType = null;

    public static RendererType detect() {
        if (cachedType != null) return cachedType;

        if (FabricLoader.getInstance().isModLoaded("vulkanmod")) {
            cachedType = RendererType.VULKANMOD;
        } else if (FabricLoader.getInstance().isModLoaded("sodium")) {
            cachedType = RendererType.SODIUM;
        } else if (FabricLoader.getInstance().isModLoaded("iris")) {
            cachedType = RendererType.IRIS;
        } else {
            cachedType = RendererType.VANILLA;
        }

        LOGGER.info("Detected renderer: {}", cachedType);
        return cachedType;
    }

    public static boolean isVulkanRenderer() {
        return detect() == RendererType.VULKANMOD;
    }

    public static boolean isSodiumPresent() {
        return FabricLoader.getInstance().isModLoaded("sodium");
    }

    // Never permanently caches false — re-evaluates on each call until successful
    public static boolean checkSafeToRender() {
        try {
            RendererType type = detect();
            return type == RendererType.VULKANMOD
                || type == RendererType.SODIUM
                || type == RendererType.IRIS
                || type == RendererType.VANILLA;
        } catch (Exception e) {
            LOGGER.error("Error checking renderer safety", e);
            return false;
        }
    }

    public static void invalidateCache() {
        cachedType = null;
    }
}
