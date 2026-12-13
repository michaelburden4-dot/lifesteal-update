package com.lifesteal;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.block.BlockState;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Story Mode chapters.
 *
 * Chapter 1 ("We Are Lifesteal"): the whole roster loads in naked in a circle on the nearest landmass with one player
 * in the middle. ~20s later the middle player says "We are lifesteal", everybody else answers with their own
 * spelling, turns around and runs off to start a Minecraft world (wood, stone, iron, diamonds) in teams of up to 4.
 * The bots are Fabric Carpet fake players; their behaviour is in ChapterBotBrain.
 */
public final class ChapterManager {
    private ChapterManager() {}

    enum Phase { SPAWNING, WAITING, CHEERING, WAR }

    record Slot(String name, double x, double y, double z, float yaw) {}

    /** One running chapter. */
    static final class Run {
        final UUID owner;
        final ServerWorld world;
        /** 1 = We Are Lifesteal, 2 = The First Wars, 3 = The Bounty Hunters. */
        final int chapter;
        /** Chapter 2 only (null in the other chapters). */
        Chapter2 c2;
        /** Chapter 3 only (null in the other chapters). */
        Chapter3 c3;
        /** Which group the human belongs to (0 unless they joined another team in chapter 2). */
        int humanGroup = 0;
        final Random rnd = new Random();
        Phase phase = Phase.SPAWNING;
        Vec3d center;
        String leader;
        long leaderSpeakAt;

        final ArrayDeque<Slot> queue = new ArrayDeque<>();
        /** lower-case names of every bot in this chapter */
        final Set<String> all = new HashSet<>();
        final Set<String> pendingJoin = new LinkedHashSet<>();
        final Set<String> present = new LinkedHashSet<>();

        /** lower-case name -> group id (0 = the player's own team) */
        final Map<String, Integer> groupOf = new HashMap<>();
        final Map<Integer, List<String>> groups = new HashMap<>();
        final Map<Integer, Double> groupHeading = new HashMap<>();
        /** Chapter 1: how far (blocks) each team runs from the spawn circle before it starts playing. */
        final Map<Integer, Double> groupRunDist = new HashMap<>();

        final Map<String, Long> speakAt = new LinkedHashMap<>();
        final Map<String, Long> startAt = new LinkedHashMap<>();
        final Map<String, ChapterBotBrain> brains = new LinkedHashMap<>();
        /** Chapter 1: bots that left the game on purpose (lower-case name -> state), bots about to leave, bots rejoining. */
        final Map<String, BotChurn.Away> away = new HashMap<>();
        final Map<String, Long> leaving = new HashMap<>();
        final Set<String> rejoining = new HashSet<>();
        long nextChurn = 0;
        /** How many world scans the bots may still do this tick (keeps 60+ bots from lagging the server). */
        int scanBudget = 2;
        /** Chapter 1: how many cave searches the bots may do this tick (each one flood-fills a few thousand blocks). */
        int caveBudget = 1;

        Run(UUID owner, ServerWorld world) {
            this(owner, world, 1);
        }

        Run(UUID owner, ServerWorld world, int chapter) {
            this.owner = owner;
            this.world = world;
            this.chapter = chapter;
        }
    }

    private static Run run;
    private static MinecraftServer srv;
    private static long tick = 0;

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(ChapterManager::tick);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> run = null);
        Chapter3.register();
        BotChat.register();
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            if (run != null && handler.getPlayer().getUuid().equals(run.owner)) stop(server, null);
        });
    }

    public static boolean isRunning() {
        return run != null;
    }

    // ------------------------------------------------------------------ start / stop

    public static void start(MinecraftServer server, ServerPlayerEntity player, int chapter) {
        if (chapter < 1 || chapter > 3) {
            tell(player, "That chapter doesn't exist yet.", Formatting.RED);
            return;
        }
        if (!BotManager.carpetLoaded()) {
            tell(player, "Chapters need Fabric Carpet installed (it creates the fake players).", Formatting.RED);
            return;
        }
        if (run != null) {
            tell(player, "A chapter is already running. Use Stop Chapter first.", Formatting.RED);
            return;
        }
        ServerWorld world = Compat.world(player);
        if (world != server.getOverworld()) {
            tell(player, "Chapters have to start in the Overworld.", Formatting.RED);
            return;
        }
        if (chapter == 2) {
            Chapter2.start(server, player);
            return;
        }
        if (chapter == 3) {
            Chapter3.start(server, player);
            return;
        }

        LifestealConfig cfg = LifestealConfig.get();
        LifestealState state = LifestealState.get(server);
        String me = player.getGameProfile().name();
        Random rnd = new Random();

        // The player's chosen teammates (they play too, they just stay with you).
        List<String> team = new ArrayList<>();
        for (String n : state.teams.getOrDefault(player.getUuid(), List.of())) {
            String c = TeamRoster.canonical(n);
            if (c != null && !c.equalsIgnoreCase(me) && !team.contains(c) && !isOnline(server, c)) team.add(c);
        }
        if (team.size() > TeamRoster.MAX_TEAMMATES) team = new ArrayList<>(team.subList(0, TeamRoster.MAX_TEAMMATES));

        // Everyone else on the roster who isn't already online.
        List<String> pool = new ArrayList<>();
        for (String n : TeamRoster.NAMES) {
            if (n.equalsIgnoreCase(me) || team.contains(n) || isOnline(server, n)) continue;
            pool.add(n);
        }
        Collections.shuffle(pool, rnd);
        int room = cfg.chapterMaxBots - team.size();
        while (pool.size() > Math.max(1, room)) pool.remove(pool.size() - 1);
        if (pool.isEmpty()) {
            tell(player, "Nobody left on the roster to spawn.", Formatting.RED);
            return;
        }

        // The player in the middle: configured name if available, otherwise the best-skilled bot.
        String leader = null;
        String wanted = TeamRoster.canonical(cfg.chapterLeader);
        if (wanted != null && pool.contains(wanted)) leader = wanted;
        if (leader == null) {
            leader = pool.get(0);
            for (String n : pool) if (state.skillOf(n) > state.skillOf(leader)) leader = n;
        }
        pool.remove(leader);

        Run r = new Run(player.getUuid(), world);
        r.leader = leader;

        // ---- teams: yours = group 0, everybody else grouped by skill (similar skill together, with some randomness)
        List<String> others = new ArrayList<>(pool);
        others.add(leader);
        final Map<String, Double> sortKey = new HashMap<>();
        for (String n : others) sortKey.put(n, state.skillOf(n) + (rnd.nextDouble() - 0.5) * 2.5);
        others.sort(Comparator.comparingDouble((String n) -> sortKey.get(n)).reversed());
        r.groups.put(0, new ArrayList<>(team));
        for (String n : team) r.groupOf.put(n.toLowerCase(Locale.ROOT), 0);
        for (int i = 0; i < others.size(); i++) {
            int g = 1 + i / 4;
            r.groups.computeIfAbsent(g, k -> new ArrayList<>()).add(others.get(i));
            r.groupOf.put(others.get(i).toLowerCase(Locale.ROOT), g);
        }
        for (Integer g : r.groups.keySet()) r.groupHeading.put(g, rnd.nextDouble() * Math.PI * 2);

        // ---- the circle
        List<String> ring = new ArrayList<>(team);
        ring.addAll(pool);
        int n = ring.size() + 1; // +1 = the player
        double radius = Math.max(4.0, n * 1.5 / (2 * Math.PI));
        player.sendMessage(Text.literal("Looking for the nearest landmass...").formatted(Formatting.GRAY), false);
        Vec3d center = findLandmass(world, player.getBlockPos(), radius);
        r.center = center;

        // slot order around the circle: player, then teammates beside them, then everyone else shuffled
        int[] teamIdx = {1, n - 1, 2, n - 2};
        String[] byIndex = new String[n];
        for (int i = 0; i < team.size() && i < teamIdx.length; i++) byIndex[teamIdx[i]] = team.get(i);
        List<String> rest = new ArrayList<>(pool);
        Collections.shuffle(rest, rnd);
        int ri = 0;
        for (int i = 1; i < n; i++) if (byIndex[i] == null && ri < rest.size()) byIndex[i] = rest.get(ri++);
        double phase0 = rnd.nextDouble() * Math.PI * 2;
        Slot humanSlot = null;
        for (int i = 0; i < n; i++) {
            double a = phase0 + (Math.PI * 2 * i) / n;
            double x = center.x + Math.cos(a) * radius;
            double z = center.z + Math.sin(a) * radius;
            double y = surfaceY(world, x, z, center, radius);
            float yaw = yawTo(x, z, center.x, center.z);
            if (i == 0) humanSlot = new Slot(me, x, y, z, yaw);
            else if (byIndex[i] != null) r.queue.add(new Slot(byIndex[i], x, y, z, yaw));
        }
        // the one in the middle
        r.queue.addFirst(new Slot(leader, center.x, center.y, center.z, 0f));

        for (Slot s : r.queue) {
            r.all.add(s.name().toLowerCase(Locale.ROOT));
            r.pendingJoin.add(s.name());
        }

        run = r;
        srv = server;
        r.phase = Phase.SPAWNING;

        // put the human in the circle too
        if (humanSlot != null) {
            BotManager.run(server, String.format(Locale.ROOT,
                    "execute in minecraft:overworld run tp %s %.2f %.2f %.2f %.1f 0",
                    me, humanSlot.x(), humanSlot.y(), humanSlot.z(), humanSlot.yaw()));
        }
        player.sendMessage(Text.literal("Chapter 1: " + r.all.size() + " players are loading in...")
                .formatted(Formatting.GOLD), false);
    }

    public static void stop(MinecraftServer server, ServerPlayerEntity feedbackTo) {
        Run r = run;
        if (r == null) {
            if (feedbackTo != null) tell(feedbackTo, "No chapter is running.", Formatting.RED);
            return;
        }
        run = null; // late joiners get killed in onBotJoined
        int n = 0;
        for (String name : r.all) {
            ServerPlayerEntity bot = server.getPlayerManager().getPlayer(name);
            if (bot == null) continue;
            String real = bot.getGameProfile().name();
            BotManager.run(server, "clear " + real);
            BotManager.run(server, "player " + real + " kill");
            n++;
        }
        if (feedbackTo != null) tell(feedbackTo, "Chapter stopped (" + n + " bots removed).", Formatting.YELLOW);
    }

    // ------------------------------------------------------------------ callbacks from BotManager

    static void onBotJoined(MinecraftServer server, String name) {
        Run r = run;
        String key = name.toLowerCase(Locale.ROOT);
        if (r == null || !r.all.contains(key)) {
            BotManager.run(server, "player " + name + " kill"); // chapter was stopped while it was spawning
            return;
        }
        r.pendingJoin.remove(name);
        r.present.add(name);
        boolean back = r.chapter == 1 && BotChurn.onJoined(r, name, tick); // a returning bot keeps its inventory
        BotManager.run(server, "gamemode survival " + name); // Carpet bots inherit the spawner's mode
        if (!back) BotManager.run(server, "clear " + name);   // naked, nothing in the inventory
        if (r.chapter == 2) r.c2.onBotJoined(server, name);
        if (r.chapter == 3) r.c3.onBotJoined(server, name);
    }

    static void onBotGone(String name) {
        Run r = run;
        if (r == null) return;
        r.pendingJoin.remove(name);
        r.present.remove(name);
        String key = name.toLowerCase(Locale.ROOT);
        if (r.chapter == 1) BotChurn.onGone(r, key);
        r.speakAt.remove(name);
        r.startAt.remove(name);
        r.brains.remove(key);
        if (r.chapter == 2) {
            if (srv != null) r.c2.onBotGone(srv, name);
            if (r.phase == Phase.WAR && r.present.isEmpty() && r.pendingJoin.isEmpty() && r.c2.respawns.isEmpty()
                    && srv != null) {
                ServerPlayerEntity owner = srv.getPlayerManager().getPlayer(r.owner);
                if (owner != null) tell(owner, "Chapter 2 is over: everybody is gone.", Formatting.YELLOW);
                run = null;
            }
            return;
        }
        if (r.chapter == 3) {
            if (srv != null) r.c3.onBotGone(srv, name);
            if (r.phase == Phase.WAR && r.present.isEmpty() && r.pendingJoin.isEmpty() && r.c3.respawns.isEmpty()
                    && r.c3.toPlace.isEmpty() && srv != null) {
                ServerPlayerEntity owner = srv.getPlayerManager().getPlayer(r.owner);
                if (owner != null) tell(owner, "Chapter 3 is over: you are the last one standing.", Formatting.GOLD);
                run = null;
            }
            return;
        }
        if (r.phase != Phase.SPAWNING && r.present.isEmpty() && r.away.isEmpty() && srv != null) {
            ServerPlayerEntity owner = srv.getPlayerManager().getPlayer(r.owner);
            if (owner != null) tell(owner, "Chapter 1 is over: everybody is gone.", Formatting.YELLOW);
            run = null;
        }
    }

    // ------------------------------------------------------------------ tick

    private static void tick(MinecraftServer server) {
        tick++;
        Run r = run;
        if (r == null) return;
        ServerPlayerEntity owner = server.getPlayerManager().getPlayer(r.owner);
        if (owner == null) {
            stop(server, null);
            return;
        }
        LifestealConfig cfg = LifestealConfig.get();

        switch (r.phase) {
            case SPAWNING -> {
                if (r.chapter == 2) r.c2.tickPlacing(server, tick);
                for (int i = 0; i < cfg.chapterSpawnPerTick && !r.queue.isEmpty(); i++) spawnNext(server, r);
                if (r.chapter == 2) {
                    if (r.queue.isEmpty() && r.pendingJoin.isEmpty() && r.c2.toPlace.isEmpty()) {
                        r.phase = Phase.WAR;
                        r.c2.onAllArrived(server, owner, tick);
                    }
                } else if (r.chapter == 3) {
                    if (r.queue.isEmpty() && r.pendingJoin.isEmpty() && r.c3.toPlace.isEmpty()) {
                        r.phase = Phase.WAR; // chapter 3 reuses the "everything is running" phase
                        r.c3.onAllArrived(server, owner, tick);
                    }
                } else if (r.queue.isEmpty() && r.pendingJoin.isEmpty()) {
                    r.phase = Phase.WAITING;
                    r.leaderSpeakAt = tick + cfg.chapterSpeechDelayTicks + r.rnd.nextInt(41) - 20;
                    tell(owner, "Everyone has arrived. Wait for it...", Formatting.GOLD);
                }
            }
            case WAITING -> {
                if (tick >= r.leaderSpeakAt) beginCheering(server, r);
            }
            case WAR -> { } // Chapter2.tick below
            case CHEERING -> {
                // speeches
                for (var it = r.speakAt.entrySet().iterator(); it.hasNext(); ) {
                    var e = it.next();
                    if (tick >= e.getValue()) {
                        say(server, e.getKey(), e.getKey().equalsIgnoreCase(r.leader) ? "We are lifesteal" : cheer(r.rnd));
                        it.remove();
                    }
                }
                // then they turn around and run off
                for (var it = r.startAt.entrySet().iterator(); it.hasNext(); ) {
                    var e = it.next();
                    if (tick >= e.getValue() && !r.speakAt.containsKey(e.getKey())) {
                        startBrain(server, r, e.getKey());
                        it.remove();
                    }
                }
            }
        }

        if (r.chapter == 2) r.c2.tick(server, owner, tick);
        if (r.chapter == 3) r.c3.tick(server, owner, tick);

        if (r.chapter == 1) {
            BotChurn.tick(server, r, tick);
            BotChat.tick(server, r, tick);
        }

        // the bots' own thinking
        r.scanBudget = 2;
        r.caveBudget = 1;
        for (ChapterBotBrain brain : new ArrayList<>(r.brains.values())) {
            if ((tick + brain.offset) % ChapterBotBrain.THINK == 0) brain.think(server, r, tick);
        }
    }

    private static void spawnNext(MinecraftServer server, Run r) {
        Slot s = r.queue.poll();
        if (s == null) return;
        spawnSlot(server, r, s);
    }

    /** Spawn (or respawn) one chapter bot at a slot. */
    static void spawnSlot(MinecraftServer server, Run r, Slot s) {
        r.all.add(s.name().toLowerCase(Locale.ROOT));
        r.pendingJoin.add(s.name());
        BotManager.registerChapterBot(s.name(), r.owner);
        BotManager.run(server, String.format(Locale.ROOT,
                "execute in minecraft:overworld run player %s spawn at %.2f %.2f %.2f facing %.1f 0",
                s.name(), s.x(), s.y(), s.z(), s.yaw()));
    }

    private static void beginCheering(MinecraftServer server, Run r) {
        r.phase = Phase.CHEERING;
        String leader = r.leader;
        if (!r.present.contains(leader)) {
            // the middle player never made it: promote whoever is here
            leader = r.present.isEmpty() ? null : r.present.iterator().next();
            r.leader = leader;
        }
        if (leader == null) return;
        r.speakAt.put(leader, tick);
        r.startAt.put(leader, tick + 80);
        for (String name : r.present) {
            if (name.equalsIgnoreCase(leader)) continue;
            long speak = tick + 10 + r.rnd.nextInt(90);          // ~0.5 - 5 s after the leader
            r.speakAt.put(name, speak);
            r.startAt.put(name, speak + 10 + r.rnd.nextInt(30));  // then turn around and go
        }
    }

    static void startBrain(MinecraftServer server, Run r, String name) {
        LifestealState state = LifestealState.get(server);
        int g = r.groupOf.getOrDefault(name.toLowerCase(Locale.ROOT), 1);
        double heading = r.groupHeading.getOrDefault(g, 0.0) + (r.rnd.nextDouble() - 0.5) * 0.9;
        ChapterBotBrain brain = new ChapterBotBrain(name, state.skillOf(name), r.rnd.nextInt(ChapterBotBrain.THINK), heading);
        r.brains.put(name.toLowerCase(Locale.ROOT), brain);
    }

    // ------------------------------------------------------------------ helpers used by the brains

    /** Centre of the other living members of this bot's team (the human player counts for group 0). null if alone. */
    static Vec3d teamAnchor(MinecraftServer server, Run r, String name) {
        int g = r.groupOf.getOrDefault(name.toLowerCase(Locale.ROOT), -1);
        double sx = 0, sy = 0, sz = 0;
        int count = 0;
        List<String> mates = r.groups.getOrDefault(g, List.of());
        for (String m : mates) {
            if (m.equalsIgnoreCase(name)) continue;
            ServerPlayerEntity p = server.getPlayerManager().getPlayer(m);
            if (p == null || !p.isAlive() || Compat.world(p) != r.world) continue;
            sx += p.getX(); sy += p.getY(); sz += p.getZ();
            count++;
        }
        // In chapter 1 the bots run off on their own; they only gather around you again if chapterTeamFollowsYou is on.
        if (g == r.humanGroup && (r.chapter != 1 || LifestealConfig.get().chapterTeamFollowsYou)) {
            ServerPlayerEntity human = server.getPlayerManager().getPlayer(r.owner);
            if (human != null && human.isAlive() && Compat.world(human) == r.world) {
                sx += human.getX(); sy += human.getY(); sz += human.getZ();
                count++;
            }
        }
        return count == 0 ? null : new Vec3d(sx / count, sy / count, sz / count);
    }

    // ------------------------------------------------------------------ chapter 2 plumbing

    /** Used by Chapter2.start once the Run is fully built. */
    static void begin(MinecraftServer server, Run r) {
        run = r;
        srv = server;
        r.phase = Phase.SPAWNING;
    }

    /** Queue a bot to spawn (chapter 2 adds its slots lazily while it finds places for the bases). */
    static void enqueue(Run r, Slot s) {
        r.queue.add(s);
        r.all.add(s.name().toLowerCase(Locale.ROOT));
        r.pendingJoin.add(s.name());
    }

    static Run current() {
        return run;
    }

    static long now() {
        return tick;
    }

    /** True if this player is one of the running chapter's bots. */
    static boolean isChapterBot(ServerPlayerEntity p) {
        Run r = run;
        return r != null && r.all.contains(p.getGameProfile().name().toLowerCase(Locale.ROOT));
    }

    /** From LifestealEvents: a player (or bot) died. Chapters 2 and 3 move hearts around and queue respawns. */
    static void onDeath(MinecraftServer server, ServerPlayerEntity victim, ServerPlayerEntity killer) {
        Run r = run;
        if (r == null) return;
        if (r.c2 != null) r.c2.onDeath(server, victim, killer);
        else if (r.c3 != null) r.c3.onDeath(server, victim, killer);
    }

    /** From /base. */
    static void onBaseSet(MinecraftServer server, ServerPlayerEntity player, Vec3d pos) {
        Run r = run;
        if (r == null || r.c2 == null || !r.owner.equals(player.getUuid())) return;
        r.c2.setHumanBase(server, player, pos);
    }

    /** From /base come | stay. */
    static void callTeam(ServerPlayerEntity player, boolean come) {
        Run r = run;
        if (r == null || r.c2 == null || !r.owner.equals(player.getUuid())) {
            tell(player, "Chapter 2 isn't running.", Formatting.RED);
            return;
        }
        int n = r.c2.callTeam(HeartManager.server(player), come);
        if (n == 0) tell(player, "You have no teammates to call.", Formatting.YELLOW);
        else tell(player, come ? "Your teammates are coming to fight with you." : "Your teammates are heading back to base.",
                Formatting.GREEN);
    }

    // ------------------------------------------------------------------ chat

    static void say(MinecraftServer server, String name, String message) {
        ServerPlayerEntity bot = server.getPlayerManager().getPlayer(name);
        if (bot == null) return;
        server.getPlayerManager().broadcast(
                Text.translatable("chat.type.text", bot.getDisplayName(), Text.literal(message)), false);
    }

    private static final String[] CORES = {
            "We Are Lifesteal", "we are lifesteal", "WE ARE LIFESTEAL", "We are Lifesteal", "We Are LifeSteal",
            "we r lifesteal", "we are lifestael", "we are lifsteal", "WE ARE LIFE STEAL", "we are lifesteall",
            "wE aRe LiFeStEaL", "We Are Lifesteal", "we are lifesteal", "WE ARE LIFESTEAL", "we are lifeste4l",
            "We Are Lifestealll"
    };

    /** "We Are Lifesteal!!!" with a random spelling, case and number of exclamation marks. */
    static String cheer(Random rnd) {
        String core = CORES[rnd.nextInt(CORES.length)];
        int roll = rnd.nextInt(100);
        String tail;
        if (roll < 6) tail = "";
        else if (roll < 14) tail = "!";
        else if (roll < 24) tail = "!!";
        else if (roll < 50) tail = "!!!";
        else if (roll < 62) tail = "!!!!";
        else if (roll < 78) tail = "!!!!!";
        else if (roll < 86) tail = "!!!!!!!";
        else if (roll < 91) tail = "!1!1!";
        else if (roll < 96) tail = "!!!?!";
        else tail = "!!!!!!!!!!";
        return core + tail;
    }

    // ------------------------------------------------------------------ finding land

    static final int INVALID = Integer.MIN_VALUE;

    /** y to stand on at (x,z), or INVALID if it is water / lava / ice / a tree / something nasty. */
    static int groundY(ServerWorld world, int x, int z) {
        BlockPos top = world.getTopPosition(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, new BlockPos(x, 0, z));
        BlockPos below = top.down();
        BlockState st = world.getBlockState(below);
        if (!st.getFluidState().isEmpty()) return INVALID;
        if (st.getCollisionShape(world, below).isEmpty()) return INVALID;
        if (st.isIn(BlockTags.LOGS) || st.isIn(BlockTags.LEAVES) || st.isIn(BlockTags.ICE)) return INVALID;
        if (ChapterBotBrain.hazard(st)) return INVALID;
        return top.getY();
    }

    /**
     * Nearest spot where a whole circle of the given radius fits on dry land. Searches outwards from the player in
     * rings; falls back to the player's own position if the player is stuck in the middle of an ocean.
     */
    private static Vec3d findLandmass(ServerWorld world, BlockPos origin, double radius) {
        int step = Math.max(8, (int) radius);
        for (int pass = 0; pass < 2; pass++) {
            int needValid = pass == 0 ? 9 : 7;
            for (int d = 0; d <= 160; d += step) {
                List<int[]> candidates = new ArrayList<>();
                for (int dx = -d; dx <= d; dx += step) {
                    for (int dz = -d; dz <= d; dz += step) {
                        if (Math.max(Math.abs(dx), Math.abs(dz)) != d) continue;
                        candidates.add(new int[]{dx, dz});
                    }
                }
                candidates.sort(Comparator.comparingInt(c -> c[0] * c[0] + c[1] * c[1]));
                for (int[] c : candidates) {
                    int cx = origin.getX() + c[0];
                    int cz = origin.getZ() + c[1];
                    int cy = groundY(world, cx, cz);
                    if (cy == INVALID) continue;
                    int valid = 1, minY = cy, maxY = cy;
                    for (int k = 0; k < 8; k++) {
                        double a = Math.PI * 2 * k / 8;
                        int y = groundY(world, (int) Math.round(cx + Math.cos(a) * radius),
                                (int) Math.round(cz + Math.sin(a) * radius));
                        if (y == INVALID) continue;
                        valid++;
                        minY = Math.min(minY, y);
                        maxY = Math.max(maxY, y);
                    }
                    if (valid >= needValid && maxY - minY <= 8) return new Vec3d(cx + 0.5, cy, cz + 0.5);
                }
            }
        }
        int y = groundY(world, origin.getX(), origin.getZ());
        return new Vec3d(origin.getX() + 0.5, y == INVALID ? origin.getY() : y, origin.getZ() + 0.5);
    }

    /** Surface height for a ring slot; if that spot is water, slide it towards the middle until it is dry. */
    private static double surfaceY(ServerWorld world, double x, double z, Vec3d center, double radius) {
        for (double f = 1.0; f > 0.1; f -= 0.2) {
            double px = center.x + (x - center.x) * f;
            double pz = center.z + (z - center.z) * f;
            int y = groundY(world, (int) Math.floor(px), (int) Math.floor(pz));
            if (y != INVALID) return y;
        }
        return center.y;
    }

    private static float yawTo(double fromX, double fromZ, double toX, double toZ) {
        return (float) Math.toDegrees(Math.atan2(-(toX - fromX), toZ - fromZ));
    }

    // ------------------------------------------------------------------ small utilities

    static boolean isOnline(MinecraftServer server, String name) {
        return server.getPlayerManager().getPlayer(name) != null;
    }

    static void tell(ServerPlayerEntity p, String msg, Formatting color) {
        p.sendMessage(Text.literal(msg).formatted(color), false);
    }
}
