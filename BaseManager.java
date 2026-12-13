package com.lifesteal;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.Locale;

/**
 * /base: the place where you stand becomes your team's base.
 *  - you (and your teammates, in Chapter 2) respawn here,
 *  - four armour stands with a full set of diamond armour and three villagers are set up next to it
 *    (every teammate that respawns at the base picks up a set from that stock, see Chapter2.giveKit),
 *  - in Chapter 2 your teammates now sometimes stay back at the base, and you have to call them to fights.
 *
 * Everything the base spawns is tagged "ls_base" so a second /base removes the old one.
 */
final class BaseManager {
    private BaseManager() {}

    private static final String ARMOR_EQUIPMENT =
            "equipment:{head:{id:\"minecraft:diamond_helmet\",count:1},chest:{id:\"minecraft:diamond_chestplate\",count:1},"
                    + "legs:{id:\"minecraft:diamond_leggings\",count:1},feet:{id:\"minecraft:diamond_boots\",count:1}}";
    private static final String[] JOBS = {"armorer", "weaponsmith", "cleric"};

    static void set(MinecraftServer server, ServerPlayerEntity player) {
        ServerWorld world = Compat.world(player);
        if (world != server.getOverworld()) {
            player.sendMessage(Text.literal("A base has to be in the Overworld.").formatted(Formatting.RED), false);
            return;
        }
        BlockPos p = player.getBlockPos();
        String me = player.getGameProfile().name();

        LifestealState state = LifestealState.get(server);
        state.bases.put(player.getUuid().toString(), p.getX() + "," + p.getY() + "," + p.getZ());
        state.markDirty();

        // respawn point for you
        BotManager.run(server, String.format(Locale.ROOT,
                "execute in minecraft:overworld run spawnpoint %s %d %d %d", me, p.getX(), p.getY(), p.getZ()));

        // clear the old base, then set up the new one
        BotManager.run(server, "execute in minecraft:overworld run kill @e[tag=ls_base]");
        for (int i = 0; i < 4; i++) {
            int x = p.getX() + 3;
            int z = p.getZ() - 3 + i * 2;
            BotManager.run(server, String.format(Locale.ROOT,
                    "execute in minecraft:overworld run summon minecraft:armor_stand %d.5 %d %d.5 "
                            + "{Tags:[\"ls_base\"],Rotation:[90.0f,0.0f],%s}",
                    x, groundOr(world, x, z, p.getY()), z, ARMOR_EQUIPMENT));
        }
        for (int i = 0; i < JOBS.length; i++) {
            int x = p.getX() - 3;
            int z = p.getZ() - 2 + i * 2;
            BotManager.run(server, String.format(Locale.ROOT,
                    "execute in minecraft:overworld run summon minecraft:villager %d.5 %d %d.5 "
                            + "{Tags:[\"ls_base\"],PersistenceRequired:1b,"
                            + "VillagerData:{type:\"minecraft:plains\",profession:\"minecraft:%s\",level:3}}",
                    x, groundOr(world, x, z, p.getY()), z, JOBS[i]));
        }

        ChapterManager.onBaseSet(server, player, new Vec3d(p.getX() + 0.5, p.getY(), p.getZ() + 0.5));

        player.sendMessage(Text.literal("Base set at " + p.getX() + ", " + p.getY() + ", " + p.getZ()
                        + ". You'll respawn here, and your team got 4 sets of diamond armour and 3 villagers.")
                .formatted(Formatting.GREEN), false);
        if (ChapterManager.current() != null && ChapterManager.current().c2 != null) {
            player.sendMessage(Text.literal("Teammates will sometimes stay back at the base. Crouch + right-click one, "
                    + "or use /base come, to call them to a fight.").formatted(Formatting.GRAY), false);
        }
    }

    /** y of the ground at (x,z), or fallback if it is water/unloaded. */
    private static int groundOr(ServerWorld world, int x, int z, int fallback) {
        int y = ChapterManager.groundY(world, x, z);
        return y == ChapterManager.INVALID ? fallback : y;
    }
}
