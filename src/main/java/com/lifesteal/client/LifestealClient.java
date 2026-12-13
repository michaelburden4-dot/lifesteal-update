package com.lifesteal.client;

import com.lifesteal.net.OpenMenuS2C;
import com.lifesteal.net.SkillStateS2C;
import com.lifesteal.net.TalkStateS2C;
import com.lifesteal.net.TeamStateS2C;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class LifestealClient implements ClientModInitializer {
    /** Teammates as last reported by the server. */
    public static volatile List<String> team = new ArrayList<>();
    /** Skill levels (1-10) as last reported by the server. */
    public static volatile Map<String, Integer> skills = new ConcurrentHashMap<>();
    private static boolean pendingOpen = false;

    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(TeamStateS2C.ID, (payload, context) -> {
            team = new ArrayList<>(payload.team());
            if (context.client().currentScreen instanceof JoinTeamScreen screen) screen.rebuild();
        });

        ClientPlayNetworking.registerGlobalReceiver(SkillStateS2C.ID, (payload, context) -> {
            skills = new ConcurrentHashMap<>(payload.levels());
            if (context.client().currentScreen instanceof SkillLevelScreen screen) screen.rebuild();
        });

        // Talking to a bot: open the talk screen, or refresh it with the bot's answer
        ClientPlayNetworking.registerGlobalReceiver(TalkStateS2C.ID, (payload, context) -> {
            if (context.client().currentScreen instanceof TalkScreen screen
                    && screen.botName().equalsIgnoreCase(payload.name())) {
                screen.update(payload);
            } else if (payload.open()) {
                context.client().setScreen(new TalkScreen(payload));
            }
        });

        // Don't open straight away: the "loading terrain" screen would replace us. Wait until no screen is up.
        ClientPlayNetworking.registerGlobalReceiver(OpenMenuS2C.ID, (payload, context) -> pendingOpen = true);

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (pendingOpen && client.player != null && client.currentScreen == null) {
                pendingOpen = false;
                client.setScreen(new StoryMenuScreen());
            }
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            pendingOpen = false;
            team = new ArrayList<>();
            skills = new ConcurrentHashMap<>();
        });
    }
}
