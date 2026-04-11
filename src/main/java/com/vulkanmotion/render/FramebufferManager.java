package com.vulkanmotion.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.pipeline.MainTarget;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Environment(EnvType.CLIENT)
public class FramebufferManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("VulkanMotion.FramebufferManager");

    private final Minecraft client;
    private RenderTarget previousFramebuffer;
    private int lastWidth = -1;
    private int lastHeight = -1;
    private boolean initialized = false;
    private boolean copyErrorLogged = false;

    public FramebufferManager() {
        this.client = Minecraft.getInstance();
    }

    public void initialize(int width, int height) {
        if (initialized && lastWidth == width && lastHeight == height) return;
        destroy();

        if (!RenderSystem.isOnRenderThread()) {
            LOGGER.warn("initialize() called off render thread, skipping");
            return;
        }

        try {
            previousFramebuffer = new MainTarget(width, height);
            lastWidth = width;
            lastHeight = height;
            initialized = true;
            LOGGER.info("FramebufferManager initialized: {}x{}", width, height);
        } catch (Exception e) {
            LOGGER.error("Failed to initialize framebuffers", e);
            initialized = false;
        }
    }

    private void ensureSize(int width, int height) {
        if (!initialized || lastWidth != width || lastHeight != height) {
            initialize(width, height);
        }
    }

    public void storePreviousFrame() {
    }

    public RenderTarget getPreviousFramebuffer() {
        return previousFramebuffer;
    }

    public boolean isInitialized() {
        return initialized;
    }

    public void resize(int width, int height) {
        if (initialized && lastWidth == width && lastHeight == height) return;
        initialize(width, height);
    }

    public void reset() {
        if (!RenderSystem.isOnRenderThread()) return;
        resetInternal();
    }

    private void resetInternal() {
        if (previousFramebuffer == null && !initialized && lastWidth == -1 && lastHeight == -1) {
            return;
        }
        if (previousFramebuffer != null) {
            previousFramebuffer.destroyBuffers();
            previousFramebuffer = null;
        }
        initialized = false;
        copyErrorLogged = false;
        lastWidth = -1;
        lastHeight = -1;
        LOGGER.info("FramebufferManager reset");
    }

    public void destroy() {
        reset();
    }
}
