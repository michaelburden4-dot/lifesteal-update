package com.lifesteal;

import com.lifesteal.net.ChapterActionC2S;
import com.lifesteal.net.OpenMenuS2C;
import com.lifesteal.net.SkillActionC2S;
import com.lifesteal.net.SkillStateS2C;
import com.lifesteal.net.TeamActionC2S;
import com.lifesteal.net.TalkActionC2S;
import com.lifesteal.net.TalkStateS2C;
import com.lifesteal.net.TeamStateS2C;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Server side of Lifesteal Story Mode: menu opening and team add/remove. */
public final class TeamManager {
    /** The menu pops up automatically in a world with this name. */
    public static final String STORY_WORLD_NAME = "Lifesteal";

    private TeamManager() {}

    public static void register() {
        PayloadTypeRegistry.playS2C().register(OpenMenuS2C.ID, OpenMenuS2C.CODEC);
        PayloadTypeRegistry.playS2C().register(TeamStateS2C.ID, TeamStateS2C.CODEC);
        PayloadTypeRegistry.playS2C().register(SkillStateS2C.ID, SkillStateS2C.CODEC);
        PayloadTypeRegistry.playC2S().register(TeamActionC2S.ID, TeamActionC2S.CODEC);
        PayloadTypeRegistry.playC2S().register(SkillActionC2S.ID, SkillActionC2S.CODEC);
        PayloadTypeRegistry.playC2S().register(ChapterActionC2S.ID, ChapterActionC2S.CODEC);
        PayloadTypeRegistry.playS2C().register(TalkStateS2C.ID, TalkStateS2C.CODEC);
        PayloadTypeRegistry.playC2S().register(TalkActionC2S.ID, TalkActionC2S.CODEC);

        ServerPlayNetworking.registerGlobalReceiver(TeamActionC2S.ID, (payload, context) ->
                handleAction(context.player(), payload));

        ServerPlayNetworking.registerGlobalReceiver(SkillActionC2S.ID, (payload, context) ->
                handleSkill(context.player(), payload));

        ServerPlayNetworking.registerGlobalReceiver(ChapterActionC2S.ID, (payload, context) -> {
            ServerPlayerEntity p = context.player();
            if (payload.start()) ChapterManager.start(HeartManager.server(p), p, payload.chapter());
            else ChapterManager.stop(HeartManager.server(p), p);
        });

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            if (isStoryWorld(server) && !BotManager.isBot(handler.getPlayer())) openMenu(handler.getPlayer());
        });
    }

    public static boolean isStoryWorld(MinecraftServer server) {
        return STORY_WORLD_NAME.equalsIgnoreCase(server.getSaveProperties().getLevelName());
    }

    public static void openMenu(ServerPlayerEntity player) {
        sendState(player);
        sendSkills(player);
        ServerPlayNetworking.send(player, new OpenMenuS2C());
    }

    public static void sendState(ServerPlayerEntity player) {
        LifestealState state = LifestealState.get(HeartManager.server(player));
        List<String> team = state.teams.getOrDefault(player.getUuid(), List.of());
        ServerPlayNetworking.send(player, new TeamStateS2C(new ArrayList<>(team)));
    }

    public static void sendSkills(ServerPlayerEntity player) {
        LifestealState state = LifestealState.get(HeartManager.server(player));
        Map<String, Integer> levels = new LinkedHashMap<>();
        for (String n : TeamRoster.NAMES) levels.put(n, state.skillOf(n));
        ServerPlayNetworking.send(player, new SkillStateS2C(levels));
    }

    private static void handleSkill(ServerPlayerEntity player, SkillActionC2S action) {
        String name = TeamRoster.canonical(action.name());
        if (name != null) {
            LifestealState state = LifestealState.get(HeartManager.server(player));
            int delta = Math.max(-9, Math.min(9, action.delta()));
            state.setSkill(name, state.skillOf(name) + delta);
        }
        sendSkills(player); // always reply so the client UI stays in sync
    }

    private static void handleAction(ServerPlayerEntity player, TeamActionC2S action) {
        String name = TeamRoster.canonical(action.name());
        LifestealState state = LifestealState.get(HeartManager.server(player));
        List<String> team = state.teams.computeIfAbsent(player.getUuid(), id -> new ArrayList<>());

        if (name != null && !name.equalsIgnoreCase(player.getGameProfile().name())) {
            if (action.add()) {
                if (team.size() >= TeamRoster.MAX_TEAMMATES) {
                    player.sendMessage(Text.literal("Your team is full (max " + TeamRoster.MAX_TEAMMATES + ").")
                            .formatted(Formatting.RED), true);
                } else if (team.stream().noneMatch(name::equalsIgnoreCase)) {
                    team.add(name);
                    state.markDirty();
                }
            } else if (team.removeIf(name::equalsIgnoreCase)) {
                state.markDirty();
            }
        }
        sendState(player); // always reply so the client UI stays in sync
    }
}
