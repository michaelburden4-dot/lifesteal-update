package com.lifesteal;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * Chapter 1: bots sometimes say goodbye and leave the game, then join back a while later. A bot that leaves keeps
 * its brain (furnace, enchants, ...) and its inventory (Carpet saves the player data), and comes back next to its
 * teammates if any of them are around, otherwise where it left.
 */
final class BotChurn {
    private BotChurn() {}

    private static final Random RNG = new Random();

    /** A bot that is out of the game for now. */
    static final class Away {
        final String name;
        final ChapterBotBrain brain;
        final double x, y, z;
        final float yaw;
        final long returnAt;
        boolean spawned; // the rejoin was requested

        Away(String name, ChapterBotBrain brain, double x, double y, double z, float yaw, long returnAt) {
            this.name = name;
            this.brain = brain;
            this.x = x;
            this.y = y;
            this.z = z;
            this.yaw = yaw;
            this.returnAt = returnAt;
        }
    }

    static void tick(MinecraftServer server, ChapterManager.Run r, long now) {
        if (r.chapter != 1) return;
        LifestealConfig cfg = LifestealConfig.get();

        // 1. bots that said goodbye a moment ago actually leave now
        for (Iterator<Map.Entry<String, Long>> it = r.leaving.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            if (now < e.getValue()) continue;
            it.remove();
            leave(server, r, e.getKey(), now);
        }

        // 2. bots whose time is up join back
        for (Map.Entry<String, Away> e : new ArrayList<>(r.away.entrySet())) {
            Away a = e.getValue();
            if (!a.spawned && now >= a.returnAt) rejoin(server, r, e.getKey(), a);
        }

        // 3. now and then somebody decides to leave
        boolean playing = r.phase == ChapterManager.Phase.CHEERING && r.speakAt.isEmpty() && r.startAt.isEmpty();
        if (!cfg.chapterBotChurn || !playing || r.brains.size() < 4) return;
        if (r.nextChurn == 0) r.nextChurn = now + cfg.chapterChurnMinTicks + RNG.nextInt(Math.max(1, cfg.chapterChurnMinTicks));
        if (now < r.nextChurn) return;
        r.nextChurn = now + cfg.chapterChurnMinTicks / 2 + RNG.nextInt(Math.max(1, cfg.chapterChurnMinTicks));

        int maxAway = Math.max(1, r.brains.size() / 8);
        if (r.away.size() + r.leaving.size() >= maxAway) return;
        List<String> keys = new ArrayList<>(r.brains.keySet());
        String key = keys.get(RNG.nextInt(keys.size()));
        ServerPlayerEntity bot = server.getPlayerManager().getPlayer(key);
        if (bot == null || !bot.isAlive() || bot.getHealth() < 14 || r.leaving.containsKey(key)) return;
        BotChat.goodbye(server, r, bot.getGameProfile().name(), now);
        r.leaving.put(key, now + 40 + RNG.nextInt(60));
    }

    private static void leave(MinecraftServer server, ChapterManager.Run r, String key, long now) {
        ServerPlayerEntity bot = server.getPlayerManager().getPlayer(key);
        ChapterBotBrain brain = r.brains.get(key);
        if (bot == null || !bot.isAlive() || brain == null) return;
        LifestealConfig cfg = LifestealConfig.get();
        long away = cfg.chapterChurnAwayMinTicks
                + RNG.nextInt(Math.max(1, cfg.chapterChurnAwayMaxTicks - cfg.chapterChurnAwayMinTicks));
        String real = bot.getGameProfile().name();
        r.away.put(key, new Away(real, brain, bot.getX(), bot.getY(), bot.getZ(), bot.getYaw(), now + away));
        BotManager.run(server, "player " + real + " kill"); // Carpet: this disconnects the fake player (and saves its data)
    }

    private static void rejoin(MinecraftServer server, ChapterManager.Run r, String key, Away a) {
        double x = a.x, y = a.y, z = a.z;
        Vec3d anchor = ChapterManager.teamAnchor(server, r, a.name);
        if (anchor != null) { // come back next to the team
            for (int tries = 0; tries < 6; tries++) {
                double ang = RNG.nextDouble() * Math.PI * 2;
                double d = 3 + RNG.nextDouble() * 4;
                double nx = anchor.x + Math.cos(ang) * d;
                double nz = anchor.z + Math.sin(ang) * d;
                int gy = ChapterManager.groundY(r.world, (int) Math.floor(nx), (int) Math.floor(nz));
                if (gy == ChapterManager.INVALID) continue;
                x = nx;
                y = gy;
                z = nz;
                break;
            }
        }
        a.spawned = true;
        r.rejoining.add(key);
        ChapterManager.spawnSlot(server, r, new ChapterManager.Slot(a.name, x, y, z, a.yaw));
    }

    /** From ChapterManager.onBotJoined. @return true if this was a returning bot (its inventory must be kept). */
    static boolean onJoined(ChapterManager.Run r, String name, long now) {
        String key = name.toLowerCase(Locale.ROOT);
        Away a = r.away.remove(key);
        if (a == null || !r.rejoining.remove(key)) return false;
        a.brain.resetAfterRejoin();
        r.brains.put(key, a.brain);
        BotChat.welcomeBack(name, now);
        return true;
    }

    /** From ChapterManager.onBotGone: a rejoin that never worked out is forgotten. */
    static void onGone(ChapterManager.Run r, String key) {
        Away a = r.away.get(key);
        if (a != null && a.spawned) {
            r.away.remove(key);
            r.rejoining.remove(key);
        }
    }
}
