package com.lifesteal;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;

/**
 * Every Minecraft call whose name has changed between recent versions goes through here, so if a mapping
 * differs on your exact 1.21.11 build there is only this one file to fix.
 */
final class Compat {
    private Compat() {}

    static ServerWorld world(ServerPlayerEntity player) {
        // 1.21.9+ (Yarn): Entity#getWorld became getEntityWorld, and ServerPlayerEntity#getServerWorld went away.
        return (ServerWorld) player.getEntityWorld();
    }

    /** Position of any entity (built from getX/Y/Z, which never changed name). */
    static net.minecraft.util.math.Vec3d pos(net.minecraft.entity.Entity e) {
        return new net.minecraft.util.math.Vec3d(e.getX(), e.getY(), e.getZ());
    }

    /**
     * Run a command as the server, silently. CommandManager#executeWithPrefix was removed/renamed in 1.21.11, so this goes
     * straight to the Brigadier dispatcher, which has not changed.
     */
    static void runCommand(MinecraftServer server, String command) {
        String c = command.startsWith("/") ? command.substring(1) : command;
        try {
            server.getCommandManager().getDispatcher().execute(c, server.getCommandSource().withSilent());
        } catch (Exception e) {
            // a command that does not parse / fails (e.g. a bot that just left): ignore, like executeWithPrefix did
        }
    }
}
