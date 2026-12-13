package com.lifesteal;

import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class Lifesteal implements ModInitializer {
    public static final String MOD_ID = "lifesteal";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        LifestealConfig.load();
        ModItems.register();
        LifestealEvents.register();
        LifestealCommands.register();
        TeamManager.register();
        Dialogue.register(); // after TeamManager: it registers the talk packets
        BotManager.register();
        ChapterManager.register();
        LOGGER.info("Lifesteal Story Mode loaded.");
    }
}
