package com.lifesteal;

import com.mojang.authlib.GameProfile;
import net.minecraft.entity.attribute.EntityAttributeInstance;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.network.packet.s2c.play.PositionFlag;
import net.minecraft.server.BannedPlayerEntry;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerConfigEntry;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameMode;
import net.minecraft.world.Heightmap;

import java.util.Date;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** All the heart / elimination / revive rules live here. */
public final class HeartManager {
    private HeartManager() {}

    public static MinecraftServer server(ServerPlayerEntity player) {
        return Compat.world(player).getServer();
    }

    /** Push the stored heart count onto the player's max health. */
    public static void applyHearts(ServerPlayerEntity player) {
        LifestealState state = LifestealState.get(server(player));
        int hearts = Math.max(state.getHearts(player.getUuid()), 1); // keep >0 max health so spectators don't glitch
        EntityAttributeInstance attr = player.getAttributeInstance(EntityAttributes.MAX_HEALTH);
        if (attr != null) attr.setBaseValue(hearts * 2.0);
        if (player.getHealth() > player.getMaxHealth()) player.setHealth(player.getMaxHealth());
    }

    /**
     * Set a player's hearts (clamped to 0..maxHearts). Applies it immediately and eliminates at 0.
     * @return the new heart count
     */
    public static int setHearts(ServerPlayerEntity player, int target) {
        LifestealState state = LifestealState.get(server(player));
        int clamped = Math.max(0, Math.min(target, LifestealConfig.get().maxHearts));
        state.setHearts(player.getUuid(), clamped);
        applyHearts(player);
        if (clamped <= 0 && !state.eliminated.containsKey(player.getUuid())) {
            eliminate(player);
        }
        return clamped;
    }

    public static int getHearts(ServerPlayerEntity player) {
        return LifestealState.get(server(player)).getHearts(player.getUuid());
    }

    public static void eliminate(ServerPlayerEntity player) {
        MinecraftServer server = server(player);
        LifestealState state = LifestealState.get(server);
        String name = player.getGameProfile().name();
        state.eliminated.put(player.getUuid(), name);
        state.pendingRevive.remove(player.getUuid());
        state.markDirty();

        server.getPlayerManager().broadcast(
                Text.literal(name + " has run out of hearts and has been eliminated!").formatted(Formatting.DARK_RED), false);

        if (LifestealConfig.get().banOnElimination()) {
            server.getPlayerManager().getUserBanList().add(
                    new BannedPlayerEntry(player.getPlayerConfigEntry(), new Date(), "Lifesteal", null, "You ran out of hearts"));
            player.networkHandler.disconnect(Text.literal("You ran out of hearts! Ask a friend to revive you."));
        } else if (player.isAlive()) {
            player.changeGameMode(GameMode.SPECTATOR);
        }
        // If the player is still on the death screen, the respawn hook puts them in spectator.
    }

    /** Revive an eliminated player by (case-insensitive) name. @return false if nobody by that name is eliminated. */
    public static boolean revive(MinecraftServer server, String name) {
        LifestealState state = LifestealState.get(server);
        UUID found = null;
        String realName = null;
        for (Map.Entry<UUID, String> e : state.eliminated.entrySet()) {
            if (e.getValue().equalsIgnoreCase(name)) {
                found = e.getKey();
                realName = e.getValue();
                break;
            }
        }
        if (found == null) return false;

        state.eliminated.remove(found);
        state.setHearts(found, LifestealConfig.get().reviveHearts);

        if (LifestealConfig.get().banOnElimination()) {
            server.getPlayerManager().getUserBanList().remove(new PlayerConfigEntry(new GameProfile(found, realName)));
        }

        ServerPlayerEntity online = server.getPlayerManager().getPlayer(found);
        if (online != null) {
            online.changeGameMode(GameMode.SURVIVAL);
            sendToSpawn(online);
            applyHearts(online);
            online.setHealth(online.getMaxHealth());
            online.sendMessage(Text.literal("You have been revived!").formatted(Formatting.GREEN), false);
        } else {
            state.pendingRevive.add(found);
            state.markDirty();
        }

        server.getPlayerManager().broadcast(
                Text.literal(realName + " has been revived!").formatted(Formatting.GREEN), false);
        return true;
    }

    public static void sendToSpawn(ServerPlayerEntity player) {
        ServerWorld overworld = server(player).getOverworld();
        BlockPos spawn = overworld.getTopPosition(Heightmap.Type.MOTION_BLOCKING, overworld.getSpawnPoint().getPos());
        player.teleport(overworld, spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5,
                Set.<PositionFlag>of(), player.getYaw(), player.getPitch(), false);
    }
}
