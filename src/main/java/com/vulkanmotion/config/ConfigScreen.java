package com.vulkanmotion.config;

import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

@Environment(EnvType.CLIENT)
public class ConfigScreen {

    public static Screen create(Screen parent) {
        ModConfig config = ModConfig.get();

        ConfigBuilder builder = ConfigBuilder.create()
            .setParentScreen(parent)
            .setTitle(Component.literal("Vulkan Motion"))
            .setSavingRunnable(config::save);

        ConfigEntryBuilder eb = builder.entryBuilder();

        ConfigCategory general = builder.getOrCreateCategory(Component.literal("Motion Blur"));
        general.addEntry(eb.startBooleanToggle(Component.literal("Enabled"), config.enabled)
            .setDefaultValue(true).setSaveConsumer(v -> config.enabled = v).build());
        general.addEntry(eb.startIntSlider(Component.literal("Blur Strength"), config.blurStrength, 0, 100)
            .setDefaultValue(50).setSaveConsumer(v -> config.blurStrength = v).build());
        general.addEntry(eb.startIntSlider(Component.literal("Blur Directions"), config.blurDirections, 8, 16)
            .setDefaultValue(16).setSaveConsumer(v -> config.blurDirections = v).build());
        general.addEntry(eb.startFloatField(Component.literal("Motion Threshold"), config.motionThreshold)
            .setDefaultValue(0.02f).setMin(0.01f).setMax(0.1f).setSaveConsumer(v -> config.motionThreshold = v).build());

        ConfigCategory advanced = builder.getOrCreateCategory(Component.literal("Advanced"));
        advanced.addEntry(eb.startFloatField(Component.literal("Velocity Scale"), config.velocityScale)
            .setDefaultValue(0.015f).setMin(0.005f).setMax(0.05f).setSaveConsumer(v -> config.velocityScale = v).build());
        advanced.addEntry(eb.startIntSlider(Component.literal("Sample Count"), config.sampleCount, 2, 8)
            .setDefaultValue(6).setSaveConsumer(v -> config.sampleCount = v).build());
        advanced.addEntry(eb.startFloatField(Component.literal("Shake Sensitivity"), config.shakeSensitivity)
            .setDefaultValue(1.0f).setMin(0.0f).setMax(3.0f).setSaveConsumer(v -> config.shakeSensitivity = v).build());
        advanced.addEntry(eb.startIntSlider(Component.literal("History Frames"), config.maxHistoryFrames, 1, 3)
            .setDefaultValue(2).setSaveConsumer(v -> config.maxHistoryFrames = v).build());
        advanced.addEntry(eb.startBooleanToggle(Component.literal("Enable Fail-Safe"), config.enableFailSafe)
            .setDefaultValue(true).setSaveConsumer(v -> config.enableFailSafe = v).build());

        ConfigCategory triggers = builder.getOrCreateCategory(Component.literal("Triggers"));
        triggers.addEntry(eb.startBooleanToggle(Component.literal("Reset on UI"), config.resetOnUI)
            .setDefaultValue(true).setSaveConsumer(v -> config.resetOnUI = v).build());
        triggers.addEntry(eb.startBooleanToggle(Component.literal("Reset on Teleport"), config.resetOnTeleport)
            .setDefaultValue(true).setSaveConsumer(v -> config.resetOnTeleport = v).build());

        return builder.build();
    }
}