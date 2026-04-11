package com.vulkanmotion;

import com.vulkanmotion.compat.RendererDetector;
import com.vulkanmotion.config.ConfigScreen;
import com.vulkanmotion.config.ModConfig;
import com.vulkanmotion.render.FramebufferManager;
import com.vulkanmotion.render.MotionBlurPipeline;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.lwjgl.glfw.GLFW;

@Environment(EnvType.CLIENT)
public class VulkanMotion implements ClientModInitializer {

    public static final Logger LOGGER = LoggerFactory.getLogger("VulkanMotion");
    private static VulkanMotion INSTANCE;
    private static final KeyMapping.Category KEY_CATEGORY =
        KeyMapping.Category.register(Identifier.parse("vulkanmotion:keybinds"));

    private FramebufferManager framebufferManager;
    private MotionBlurPipeline motionBlurPipeline;
    private boolean initialized = false;
    private KeyMapping openConfigKey;

    @Override
    public void onInitializeClient() {
        INSTANCE = this;
        LOGGER.info("Vulkan Motion initializing...");
        try {
            ModConfig.get().load();
            RendererDetector.detect();
            LOGGER.info("Renderer: {}", RendererDetector.detect());
            LOGGER.info("Vulkan-safe: {}", RendererDetector.checkSafeToRender());
            framebufferManager = new FramebufferManager();
            motionBlurPipeline = new MotionBlurPipeline(framebufferManager);
            registerKeybinds();
            initialized = true;
            LOGGER.info("Vulkan Motion initialized successfully");
        } catch (Exception e) {
            LOGGER.error("Failed to initialize Vulkan Motion", e);
        }
    }

    public static VulkanMotion getInstance() { return INSTANCE; }
    public FramebufferManager getFramebufferManager() { return framebufferManager; }
    public MotionBlurPipeline getMotionBlurPipeline() { return motionBlurPipeline; }
    public boolean isInitialized() { return initialized; }

    public void shutdown() {
        try {
            if (motionBlurPipeline != null) motionBlurPipeline.onDisconnect();
            if (framebufferManager != null) framebufferManager.destroy();
            initialized = false;
            LOGGER.info("Vulkan Motion shutdown complete");
        } catch (Exception e) {
            LOGGER.error("Error during shutdown", e);
        }
    }

    private void registerKeybinds() {
        openConfigKey = KeyBindingHelper.registerKeyBinding(
            new KeyMapping(
                "key.vulkanmotion.open_config",
                InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_V,
                KEY_CATEGORY
            )
        );

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (openConfigKey.consumeClick()) {
                if (client == null) return;
                Minecraft mc = Minecraft.getInstance();
                mc.setScreen(ConfigScreen.create(mc.screen));
            }
        });
    }
}
