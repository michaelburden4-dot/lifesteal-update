package com.lifesteal;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * PvP bots. The fake players themselves come from Fabric Carpet ("/player <name> spawn"); this class picks
 * which names may be spawned, gives them a kit, chooses targets (never the owner's team) and steers them
 * by issuing Carpet "/player" commands every tick.
 */
public final class BotManager {
    private BotManager() {}

    private static final class Bot {
        final String name;
        final UUID owner;
        final long createdTick;
        /** Chapter bots are driven by ChapterManager instead of the PvP AI below. */
        boolean chapter = false;
        boolean initialized = false; // Carpet has actually created the player and the kit was given
        boolean armed = false;       // currently chasing/attacking
        long lastJump = 0;
        long nextStrafe = 0;
        boolean strafeLeft = false;

        Bot(String name, UUID owner, long createdTick) {
            this.name = name;
            this.owner = owner;
            this.createdTick = createdTick;
        }
    }

    /** lower-case name -> bot. Only touched on the server thread. */
    private static final Map<String, Bot> BOTS = new LinkedHashMap<>();
    private static long tickCounter = 0;

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(BotManager::tick);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> BOTS.clear());
    }

    public static boolean carpetLoaded() {
        return FabricLoader.getInstance().isModLoaded("carpet");
    }

    public static boolean isBot(ServerPlayerEntity player) {
        return BOTS.containsKey(player.getGameProfile().name().toLowerCase(Locale.ROOT));
    }

    public static List<String> names() {
        List<String> out = new ArrayList<>();
        for (Bot b : BOTS.values()) out.add(b.name);
        return out;
    }

    /** @return an error message, or null if the bot is being spawned. */
    public static String spawn(MinecraftServer server, ServerPlayerEntity owner, String rawName) {
        if (!carpetLoaded()) {
            return "Bots need Fabric Carpet installed on the server/world (it creates the fake players).";
        }
        String name = TeamRoster.canonical(rawName);
        if (name == null) return rawName + " is not on the Lifesteal roster.";
        String key = name.toLowerCase(Locale.ROOT);
        if (BOTS.containsKey(key)) return name + " is already a bot.";
        if (server.getPlayerManager().getPlayer(name) != null) return name + " is already online.";
        if (BOTS.values().stream().filter(b -> !b.chapter).count() >= LifestealConfig.get().maxBots) {
            return "Bot limit reached (" + LifestealConfig.get().maxBots + ").";
        }

        BOTS.put(key, new Bot(name, owner.getUuid(), tickCounter));
        String me = owner.getGameProfile().name();
        // Spawn 3 blocks in front of the owner, in the owner's dimension.
        run(server, "execute as " + me + " at " + me + " positioned ^ ^ ^3 run player " + name + " spawn");
        return null;
    }

    /** Track a Carpet bot that ChapterManager is about to spawn (counts as a bot for hearts/menu, but no PvP AI). */
    public static void registerChapterBot(String name, UUID owner) {
        Bot b = new Bot(name, owner, tickCounter);
        b.chapter = true;
        BOTS.put(name.toLowerCase(Locale.ROOT), b);
    }

    public static boolean kill(MinecraftServer server, String rawName) {
        String name = TeamRoster.canonical(rawName);
        Bot bot = name == null ? null : BOTS.get(name.toLowerCase(Locale.ROOT));
        if (bot == null) return false;
        run(server, "player " + bot.name + " kill");
        return true;
    }

    public static int killAll(MinecraftServer server) {
        int n = 0;
        for (Bot b : new ArrayList<>(BOTS.values())) {
            run(server, "player " + b.name + " kill");
            n++;
        }
        return n;
    }

    // ---------------------------------------------------------------- AI

    private static void tick(MinecraftServer server) {
        tickCounter++;
        if (BOTS.isEmpty()) return;
        LifestealConfig cfg = LifestealConfig.get();
        LifestealState state = LifestealState.get(server);

        Iterator<Bot> it = BOTS.values().iterator();
        while (it.hasNext()) {
            Bot b = it.next();
            ServerPlayerEntity bot = server.getPlayerManager().getPlayer(b.name);

            if (b.chapter) {
                if (bot == null) {
                    // spawning can be slow (skin lookup), so give chapter bots 40s before giving up
                    if (b.initialized || tickCounter - b.createdTick > 40 * 20) {
                        it.remove();
                        ChapterManager.onBotGone(b.name);
                    }
                } else if (!b.initialized) {
                    b.initialized = true;
                    ChapterManager.onBotJoined(server, b.name);
                }
                continue;
            }

            if (bot == null) {
                if (b.initialized) {
                    it.remove(); // died / was killed / left
                } else if (tickCounter - b.createdTick > 20 * 20) {
                    ServerPlayerEntity owner = server.getPlayerManager().getPlayer(b.owner);
                    if (owner != null) {
                        owner.sendMessage(Text.literal("Bot " + b.name + " never appeared. Is Carpet's /player command enabled for ops?")
                                .formatted(Formatting.RED), false);
                    }
                    it.remove();
                }
                continue;
            }

            if (!b.initialized) {
                b.initialized = true;
                giveKit(server, b.name, cfg.botKit, cfg.botEnchanted);
                continue;
            }
            if (!bot.isAlive()) continue;

            ServerPlayerEntity target = findTarget(server, state, b, bot, cfg.botAggroRange);
            if (target == null) {
                if (b.armed) {
                    run(server, "player " + b.name + " stop");
                    b.armed = false;
                }
                continue;
            }

            if (!b.armed) {
                run(server, "player " + b.name + " attack continuous");
                run(server, "player " + b.name + " sprint");
                run(server, "player " + b.name + " move forward");
                b.armed = true;
            }

            Vec3d eye = target.getEyePos();
            run(server, String.format(Locale.ROOT, "player %s look at %.2f %.2f %.2f", b.name, eye.x, eye.y, eye.z));

            double dist = bot.distanceTo(target);

            // Strafe around the target in melee range, switching direction at random.
            if (dist < 5 && tickCounter >= b.nextStrafe) {
                if (Math.random() < 0.7) b.strafeLeft = !b.strafeLeft;
                run(server, "player " + b.name + " move " + (b.strafeLeft ? "left" : "right"));
                run(server, "player " + b.name + " move forward");
                b.nextStrafe = tickCounter + 10 + (long) (Math.random() * 20);
            }

            // Jump to clear 1-block steps, and jump-attack in melee for critical hits.
            boolean blocked = bot.horizontalCollision;
            boolean critHop = dist < 3.5 && tickCounter - b.lastJump > 12;
            if ((blocked || critHop) && bot.isOnGround() && tickCounter - b.lastJump > 8) {
                run(server, "player " + b.name + " jump");
                b.lastJump = tickCounter;
            }
        }
    }

    private static ServerPlayerEntity findTarget(MinecraftServer server, LifestealState state, Bot b,
                                                 ServerPlayerEntity bot, double range) {
        List<String> friends = state.teams.getOrDefault(b.owner, List.of());
        ServerPlayerEntity best = null;
        double bestDist = range * range;
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            if (p == bot || isBot(p)) continue;
            if (!p.isAlive() || p.isSpectator() || p.isCreative()) continue;
            if (Compat.world(p) != Compat.world(bot)) continue;
            String pName = p.getGameProfile().name();
            if (friends.stream().anyMatch(pName::equalsIgnoreCase)) continue; // owner's team is safe
            double d = bot.squaredDistanceTo(p);
            if (d < bestDist) {
                bestDist = d;
                best = p;
            }
        }
        return best;
    }

    private static void giveKit(MinecraftServer server, String name, String tier, boolean enchanted) {
        if (tier == null) return;
        String t = tier.toLowerCase(Locale.ROOT);
        if (!(t.equals("iron") || t.equals("diamond") || t.equals("netherite"))) return;
        String pre = "item replace entity " + name + " ";
        String sword = enchanted ? "[enchantments={\"minecraft:sharpness\":5,\"minecraft:unbreaking\":3}]" : "";
        String armor = enchanted ? "[enchantments={\"minecraft:protection\":4,\"minecraft:unbreaking\":3}]" : "";
        run(server, pre + "weapon.mainhand with minecraft:" + t + "_sword" + sword);
        run(server, pre + "armor.head with minecraft:" + t + "_helmet" + armor);
        run(server, pre + "armor.chest with minecraft:" + t + "_chestplate" + armor);
        run(server, pre + "armor.legs with minecraft:" + t + "_leggings" + armor);
        run(server, pre + "armor.feet with minecraft:" + t + "_boots" + armor);
        if (enchanted) run(server, pre + "weapon.offhand with minecraft:totem_of_undying");
    }

    /** Run a command as the server (silent). Used by ChapterManager to drive Carpet's /player. */
    public static void run(MinecraftServer server, String command) {
        String c = command.startsWith("/") ? command.substring(1) : command;
        try {
            server.getCommandManager().getDispatcher().execute(c, server.getCommandSource().withSilent());
        } catch (Exception ignored) {
            // a command that fails (bad syntax, bot gone) must never crash the server tick
        }
    }
}

