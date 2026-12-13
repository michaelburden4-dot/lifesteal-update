package com.lifesteal;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.Block;
import net.minecraft.block.CropBlock;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.passive.AnimalEntity;
import net.minecraft.entity.passive.ChickenEntity;
import net.minecraft.entity.passive.CowEntity;
import net.minecraft.entity.passive.PigEntity;
import net.minecraft.entity.passive.SheepEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The "player" inside one Chapter bot. A bot is a Carpet fake player, so it is a real ServerPlayerEntity; this class
 * decides what it does every few ticks and steers it with Carpet's /player commands (look, move, jump, hotbar,
 * attack) while doing the digging itself with the player's interaction manager.
 *
 * Progression: wood -> wooden tools -> stone -> stone tools + furnace -> iron (smelted) -> iron tools/armour ->
 * diamonds -> diamond tools/armour. Crafting and smelting are simulated in the inventory (no crafting table or
 * furnace blocks are placed). Bots stay within chapterTeamMinDist..chapterTeamMaxDist blocks of their team.
 * A bot's skill level makes it break blocks and smelt faster.
 *
 * Chapter 1 specifics:
 *  - Right after "We are lifesteal" every bot sprints away from the spawn circle (chapterRunDist blocks, along its
 *    team's heading) before it starts the survival routine.
 *  - Bots never dig downwards. Ores (coal, iron, lapis, redstone, gold, diamond, emerald) are only taken when they
 *    are exposed in a cave / ravine / hillside that the bot can walk to (see CaveFinder). To get underground a bot
 *    has to find a cave entrance and walk down it.
 */
final class ChapterBotBrain {
    static final int THINK = 3; // ticks between decisions

    private enum Task { WOOD, STONE, IRON, DIAMOND }

    private enum Mat { PLANK, COBBLE, INGOT, DIAMOND }

    private static final Item[] PICKS = {Items.WOODEN_PICKAXE, Items.STONE_PICKAXE, Items.IRON_PICKAXE, Items.DIAMOND_PICKAXE};
    private static final Item[] SWORDS = {Items.WOODEN_SWORD, Items.STONE_SWORD, Items.IRON_SWORD, Items.DIAMOND_SWORD};
    private static final Item[] AXES = {Items.WOODEN_AXE, Items.STONE_AXE};

    // hotbar layout: 0 pickaxe, 1 axe, 2 sword
    private static final int SLOT_PICK = 0, SLOT_AXE = 1, SLOT_SWORD = 2;

    final String name;
    final int skill;
    final int offset;
    private final Random rnd = new Random();

    private MinecraftServer server;
    private double heading;          // radians; (cos, sin) = (x, z) direction used for exploring

    private BlockPos target;
    private BlockPos mining;
    private int mineProgress, mineNeeded;
    private boolean moving;
    private boolean sprinting;
    /** Chapter 2: don't break blocks while walking (used near the base so bots don't dig up your builds). */
    private boolean noDig;
    private Vec3d wander;
    private long nextWander;
    private int curHotbar = -1;
    private long lastJump, lastAttack;

    private Vec3d lastPos;
    private long lastPosTick;
    private int stuck, strikes;
    private long detourUntil;
    private int detourDx, detourDz;

    private boolean regrouping;
    private Vec3d exploreGoal;
    private long exploreUntil;
    private long nextScan, nextCraft, nextJunk, nextFood, ignoreItemsUntil;
    private final Map<Long, Long> blacklist = new HashMap<>();
    private long now;

    private boolean hasFurnace;
    private int smeltCount;
    private long smeltDone;

    /** Chapter 1: never dig staircases / shafts downwards (set at the top of every Chapter 1 decision). */
    private boolean noDigDown;

    // --- Chapter 1: the run away from spawn
    private boolean runDone;
    private Vec3d runOrigin;
    private double runDist, runHeading;
    private long runStart, runCheckTick;
    private double runCheckDist;

    // --- Chapter 1: cave mining
    private static final int CAVE_RADIUS = 28, CAVE_NODES = 3000;
    private List<BlockPos> cavePath;
    private int caveIdx, caveLastIdx;
    private BlockPos caveOre, caveGoal;
    private long caveProgressTick;
    /** The area the bot can walk to has been searched completely and holds nothing new: tunnel sideways to get out. */
    private boolean caveEnclosed;
    private final Set<Long> visited = new HashSet<>();

    // food: hunting animals and harvesting crops (chapter 1)
    private AnimalEntity huntTarget;
    private long huntStart, noHuntUntil, nextEat, nextHarvest, nextSafetyFood, cropStart;
    private BlockPos cropTarget, replantPos;
    private Block replantBlock;
    /** chapter 1 bots speed up on their own over longer distances (chapters 2 and 3 set the sprint themselves). */
    private boolean autoSprint;
    // obstacle avoidance: what the last navigate() call was trying to do (so a detour can pick a free side)
    private ServerWorld lastWorld;
    private BlockPos lastFeet;
    private int lastDx, lastDz;
    // getting out of water and out of pits
    private boolean swimming;
    private long escapeUntil, progTick, lastNavTick;
    private double escapeHeading;
    private Vec3d progPos;
    private int progStuck;
    // chat
    private long nextChat;
    private String lastLine = "";

    ChapterBotBrain(String name, int skill, int offset, double heading) {
        this.name = name;
        this.skill = skill;
        this.offset = offset;
        this.heading = heading;
    }

    // ================================================================== main loop

    void think(MinecraftServer server, ChapterManager.Run run, long nowTick) {
        final long now = nowTick;
        this.server = server;
        this.now = nowTick;
        ServerPlayerEntity bot = server.getPlayerManager().getPlayer(name);
        if (bot == null || !bot.isAlive()) return;
        ServerWorld world = Compat.world(bot);
        if (world != run.world) return;
        LifestealConfig cfg = LifestealConfig.get();

        autoSprint = run.chapter != 2 && run.chapter != 3;
        if (swimOut(world, bot)) return; // in water: get to shore before anything else
        chatter(bot, run, now);
        if (!autoSprint && now >= nextFood) { // chapters 2 and 3 have no food logic: keep the bots fed
            bot.getHungerManager().setFoodLevel(20);
            nextFood = now + 200;
        }
        if (run.chapter == 2) { // Chapter 2 has its own behaviour: kits instead of crafting, wars instead of mining
            thinkWar(world, bot, run, now);
            return;
        }
        if (run.chapter == 3) { // Chapter 3: everybody hunts their bounty target
            thinkBounty(world, bot, run, now);
            return;
        }
        noDig = false;
        noDigDown = true; // chapter 1 bots never dig downwards
        if (now >= nextCraft) { progress(bot, now); nextCraft = now + 40; }
        if (now >= nextJunk) { cleanInventory(bot); nextJunk = now + 400; }
        if (bot.isTouchingWater()) cmd("jump"); // swim up

        // 1. fight anything hostile that is close
        HostileEntity foe = nearestHostile(world, bot, 5.0);
        if (foe != null) {
            fight(bot, foe, now);
            return;
        }

        // 1b. first thing after "We are lifesteal": run far away from the spawn circle
        if (!runDone) {
            runAway(world, bot, run, cfg, now);
            return;
        }

        // 2. stay with the team
        Vec3d anchor = ChapterManager.teamAnchor(server, run, name);
        double anchorDist = anchor == null ? 0 : dist(bot.getX(), bot.getZ(), anchor.x, anchor.z);
        if (anchor != null) {
            if (!regrouping && anchorDist > cfg.chapterTeamMaxDist - 8) regrouping = true;
            else if (regrouping && anchorDist < cfg.chapterTeamMinDist + 12) regrouping = false;
        } else {
            regrouping = false;
        }
        if (regrouping) {
            mining = null;
            navigate(world, bot, anchor, now);
            return;
        }

        // 3. keep digging what we started
        if (mining != null) {
            mineTick(world, bot);
            return;
        }

        // 3b. hungry? eat, hunt animals, harvest crops
        if (foodStep(world, bot, anchor, cfg, now)) return;

        // 4. pick up what we dropped
        if (now >= ignoreItemsUntil) {
            ItemEntity item = nearestItem(world, bot, anchor, cfg.chapterTeamMaxDist);
            if (item != null) {
                navigate(world, bot, new Vec3d(item.getX(), item.getY(), item.getZ()), now);
                return;
            }
        }

        // 5. work on the current goal
        Task task = currentTask(bot);
        if (task == Task.IRON || task == Task.DIAMOND) { // ores: only from caves, found on foot
            target = null;
            caveStep(world, bot, run, task, anchor, cfg, now);
            return;
        }
        cavePath = null;
        caveOre = null;
        if (target != null && (!matches(task, world.getBlockState(target)) || blacklisted(target, now))) target = null;
        if (target == null && now >= nextScan && run.scanBudget > 0) {
            run.scanBudget--;
            target = scan(world, bot, task, anchor, cfg.chapterTeamMaxDist, now);
            nextScan = now + (target == null ? 30 : 6);
            exploreGoal = target == null ? exploreGoal : null;
        }

        if (target != null) {
            Vec3d c = Vec3d.ofCenter(target);
            Vec3d eye = bot.getEyePos();
            if (eye.distanceTo(c) <= 3.8) {
                BlockPos blocker = firstBlocker(world, eye, c, target);
                BlockPos dig = blocker != null ? blocker : target;
                if (!canMine(world, bot, dig)) { blacklist(target, now); target = null; return; }
                beginMine(bot, dig);
            } else {
                navigate(world, bot, c, now);
            }
        } else {
            explore(world, bot, task, anchor, cfg, now);
        }
    }

    // ================================================================== task selection

    private Task currentTask(ServerPlayerEntity bot) {
        int pick = bestTier(bot, PICKS);
        if (pick == 0) return Task.WOOD;
        if (pick >= 2 && woodEquivalent(bot) < 2) return Task.WOOD; // fuel + sticks for later tools
        if (pick == 1) {
            boolean missingGear = bestTier(bot, SWORDS) == 0 || bestTier(bot, AXES) == 0;
            if (missingGear && woodEquivalent(bot) < 1) return Task.WOOD;
            return Task.STONE;
        }
        if (pick == 2) {
            if (!hasFurnace && count(bot, s -> s.isIn(ItemTags.STONE_CRAFTING_MATERIALS)) < 8) return Task.STONE;
            return Task.IRON;
        }
        return Task.DIAMOND;
    }

    private static boolean matches(Task task, BlockState s) {
        return switch (task) {
            case WOOD -> s.isIn(BlockTags.LOGS);
            case STONE -> s.isOf(Blocks.STONE) || s.isOf(Blocks.DEEPSLATE);
            case IRON -> s.isIn(BlockTags.IRON_ORES);
            case DIAMOND -> s.isIn(BlockTags.DIAMOND_ORES);
        };
    }

    private BlockPos scan(ServerWorld world, ServerPlayerEntity bot, Task task, Vec3d anchor, double maxDist, long now) {
        BlockPos c = bot.getBlockPos();
        int rh, up, down;
        switch (task) {
            case WOOD -> { rh = 22; up = 10; down = 6; }
            case STONE -> { rh = 14; up = 6; down = 0; } // never dig down for stone
            case IRON -> { rh = 12; up = 12; down = 12; }
            default -> { rh = 14; up = 14; down = 14; }
        }
        BlockPos.Mutable m = new BlockPos.Mutable();
        double best = Double.MAX_VALUE;
        BlockPos bestPos = null;
        for (int dx = -rh; dx <= rh; dx++) {
            for (int dz = -rh; dz <= rh; dz++) {
                int wx = c.getX() + dx, wz = c.getZ() + dz;
                if (!world.getChunkManager().isChunkLoaded(wx >> 4, wz >> 4)) continue;
                for (int dy = -down; dy <= up; dy++) {
                    int wy = c.getY() + dy;
                    if (wy < world.getBottomY() || wy > world.getBottomY() + world.getHeight() - 1) continue;
                    m.set(wx, wy, wz);
                    if (!matches(task, world.getBlockState(m))) continue;
                    double d = dx * dx + dz * dz + (dy > 0 ? dy * dy * 3.0 : dy * dy);
                    if (d >= best) continue;
                    if (anchor != null && dist(wx, wz, anchor.x, anchor.z) > maxDist - 4) continue;
                    if (blacklisted(m, now)) continue;
                    best = d;
                    bestPos = m.toImmutable();
                }
            }
        }
        return bestPos;
    }

    private void explore(ServerWorld world, ServerPlayerEntity bot, Task task, Vec3d anchor,
                         LifestealConfig cfg, long now) {
        if (exploreGoal == null || now > exploreUntil
                || dist(bot.getX(), bot.getZ(), exploreGoal.x, exploreGoal.z) < 3) {
            // spread out from the team a bit, but never wander off past the max distance
            if (anchor != null) {
                double away = Math.atan2(bot.getZ() - anchor.z, bot.getX() - anchor.x);
                double d = dist(bot.getX(), bot.getZ(), anchor.x, anchor.z);
                heading = d < cfg.chapterTeamMinDist ? away + (rnd.nextDouble() - 0.5) * 1.2
                        : d > cfg.chapterTeamMaxDist - 18 ? Math.atan2(anchor.z - bot.getZ(), anchor.x - bot.getX()) + (rnd.nextDouble() - 0.5) * 1.5
                        : heading + (rnd.nextDouble() - 0.5) * 1.4;
            } else {
                heading += (rnd.nextDouble() - 0.5) * 1.4;
            }
            double len = 16 + rnd.nextInt(10);
            double gy = bot.getY(); // stay level: going down is done by walking into caves, never by digging
            exploreGoal = new Vec3d(bot.getX() + Math.cos(heading) * len, gy, bot.getZ() + Math.sin(heading) * len);
            exploreUntil = now + 20 * 25;
        }
        navigate(world, bot, exploreGoal, now);
    }

    // ================================================================== chapter 1: running away from spawn

    /** Sprint away from the spawn circle along the team's heading until chapterRunDist blocks away (or timed out). */
    private void runAway(ServerWorld world, ServerPlayerEntity bot, ChapterManager.Run run, LifestealConfig cfg, long now) {
        if (cfg.chapterRunDist <= 0 || run.center == null) { runDone = true; return; }
        if (runOrigin == null) {
            runOrigin = run.center;
            int g = run.groupOf.getOrDefault(name.toLowerCase(Locale.ROOT), 1);
            // one distance per team so a team arrives together, a little different for every team
            runDist = run.groupRunDist.computeIfAbsent(g, k -> cfg.chapterRunDist * (0.8 + run.rnd.nextDouble() * 0.5));
            runHeading = run.groupHeading.getOrDefault(g, 0.0) + (rnd.nextDouble() - 0.5) * 0.16;
            runStart = now;
            runCheckTick = now;
            runCheckDist = 0;
        }
        double away = dist(bot.getX(), bot.getZ(), runOrigin.x, runOrigin.z);
        if (away >= runDist || now - runStart > cfg.chapterRunTimeoutTicks) {
            runDone = true;
            heading = runHeading; // keep exploring outwards afterwards
            exploreGoal = null;
            stopMoving();
            return;
        }
        // not getting anywhere (cliff, ocean, wall)? turn a bit and try again
        if (now - runCheckTick >= 80) {
            if (away - runCheckDist < 4) {
                runHeading += (rnd.nextBoolean() ? 1 : -1) * (0.5 + rnd.nextDouble() * 0.9);
                detourUntil = 0;
            }
            runCheckTick = now;
            runCheckDist = away;
        }
        mining = null;
        Vec3d goal = new Vec3d(bot.getX() + Math.cos(runHeading) * 30, bot.getY(), bot.getZ() + Math.sin(runHeading) * 30);
        navigate(world, bot, goal, now);
        setSprint(true);
    }

    // ================================================================== chapter 1: mining caves

    /**
     * Iron / diamond stage. Looks for ore that is exposed to open air and reachable on foot (caves, ravines, hillsides),
     * otherwise for a cave to walk deeper into; with neither it walks about on the surface looking for an entrance.
     * Nothing here digs down.
     */
    private void caveStep(ServerWorld world, ServerPlayerEntity bot, ChapterManager.Run run, Task task, Vec3d anchor,
                          LifestealConfig cfg, long now) {
        noDig = true; // we only walk (the one exception is below, when we are sealed in)
        BlockPos feet = bot.getBlockPos();
        markVisited(feet);

        // the ore we came for: gone (mined / blown up) or no longer wanted -> look again
        if (caveOre != null && (!wantedOre(world.getBlockState(caveOre), task, bestTier(bot, PICKS)) || blacklisted(caveOre, now))) {
            cavePath = null;
            caveOre = null;
            nextScan = Math.min(nextScan, now + 3);
        }

        // within arm's reach of it: dig it out right away
        if (caveOre != null) {
            if (inReach(world, bot, caveOre)) {
                BlockPos ore = caveOre;
                cavePath = null;
                caveOre = null;
                beginMine(bot, ore);
                return;
            }
        }

        if (cavePath == null && now >= nextScan && run.caveBudget > 0) {
            run.caveBudget--;
            int tier = bestTier(bot, PICKS);
            CaveFinder.Result res = CaveFinder.search(new CaveTerrain(world, task, tier, anchor, cfg.chapterTeamMaxDist - 4, now),
                    feet.getX(), feet.getY(), feet.getZ(), CAVE_RADIUS, CAVE_NODES, task == Task.DIAMOND ? -50 : 16);
            switch (res.kind()) {
                case ORE -> {
                    startPath(res.path(), now);
                    caveOre = new BlockPos(res.ore()[0], res.ore()[1], res.ore()[2]);
                    caveGoal = null;
                    caveEnclosed = false;
                    nextScan = now + 10;
                }
                case CAVE -> {
                    startPath(res.path(), now);
                    caveOre = null;
                    caveGoal = cavePath.isEmpty() ? null : cavePath.get(cavePath.size() - 1);
                    caveEnclosed = false;
                    nextScan = now + 10;
                }
                default -> {
                    cavePath = null;
                    caveOre = null;
                    caveEnclosed = res.closed();
                    nextScan = now + 60;
                }
            }
        }

        if (cavePath == null) {
            // no cave and no ore in sight: walk the surface looking for an entrance. Only if we are walled in (a sealed
            // pocket or an enclosed valley with nothing left to explore) do we tunnel sideways to get out.
            noDig = !caveEnclosed;
            explore(world, bot, task, anchor, cfg, now);
            return;
        }

        // ---- follow the path
        int size = cavePath.size();
        int look = Math.min(size - 1, caveIdx + 4); // skip ahead if we already passed some waypoints (e.g. fell down)
        for (int j = look; j >= caveIdx; j--) {
            BlockPos w = cavePath.get(j);
            if (dist(bot.getX(), bot.getZ(), w.getX() + 0.5, w.getZ() + 0.5) < 0.9 && Math.abs(bot.getY() - w.getY()) < 1.6) {
                caveIdx = j + 1;
                break;
            }
        }
        if (caveIdx >= size) { // arrived
            BlockPos ore = caveOre;
            cavePath = null;
            caveOre = null;
            nextScan = now;
            stopMoving();
            if (ore != null) {
                if (bot.getEyePos().distanceTo(Vec3d.ofCenter(ore)) <= 4.5 && canMine(world, bot, ore)) beginMine(bot, ore);
                else blacklist(ore, now);
            }
            return;
        }
        if (caveIdx != caveLastIdx) { caveLastIdx = caveIdx; caveProgressTick = now; }
        BlockPos wp = cavePath.get(caveIdx);
        boolean offPath = dist(bot.getX(), bot.getZ(), wp.getX() + 0.5, wp.getZ() + 0.5) > 5 || Math.abs(bot.getY() - wp.getY()) > 4;
        if (offPath || now - caveProgressTick > 200) { // pushed off the path, or stuck: forget it and look again
            if (!offPath) {
                if (caveOre != null) blacklist(caveOre, now);
                if (caveGoal != null) visited.add(coarse(caveGoal.getX(), caveGoal.getY(), caveGoal.getZ()));
            }
            cavePath = null;
            caveOre = null;
            stopMoving();
            nextScan = now + 5;
            return;
        }
        setSprint(false);
        navigate(world, bot, new Vec3d(wp.getX() + 0.5, wp.getY(), wp.getZ() + 0.5), now);
    }

    private void startPath(List<int[]> cells, long now) {
        List<BlockPos> list = new ArrayList<>(cells.size());
        for (int[] c : cells) list.add(new BlockPos(c[0], c[1], c[2]));
        cavePath = list;
        caveIdx = 0;
        caveLastIdx = -1;
        caveProgressTick = now;
    }

    /** Ore (or anything in the way) close enough to mine from here, with nothing solid in between. */
    private boolean inReach(ServerWorld world, ServerPlayerEntity bot, BlockPos ore) {
        Vec3d c = Vec3d.ofCenter(ore);
        Vec3d eye = bot.getEyePos();
        if (eye.distanceTo(c) > 3.4) return false;
        if (firstBlocker(world, eye, c, ore) != null) return false;
        return canMine(world, bot, ore);
    }

    private static long coarse(int x, int y, int z) {
        return BlockPos.asLong(x >> 2, y >> 2, z >> 2);
    }

    private void markVisited(BlockPos p) {
        if (visited.size() > 5000) visited.clear();
        visited.add(coarse(p.getX(), p.getY(), p.getZ()));
    }

    /** How much a bot wants this block while cave mining: 0 = leave it, otherwise a cost multiplier (1 = the goal). */
    private static double oreWeight(BlockState s, Task task, int tier) {
        if (s.isAir()) return 0;
        if (s.isIn(BlockTags.DIAMOND_ORES)) return tier >= 3 ? 1.0 : 0;                    // iron pickaxe
        if (s.isIn(BlockTags.IRON_ORES)) return tier >= 2 ? (task == Task.IRON ? 1.0 : 1.6) : 0; // stone pickaxe
        if (s.isIn(BlockTags.COAL_ORES)) return tier >= 1 ? 2.0 : 0;                      // fuel
        if (s.isIn(BlockTags.LAPIS_ORES)) return tier >= 2 ? 2.5 : 0;                     // stone pickaxe
        if (s.isIn(BlockTags.REDSTONE_ORES) || s.isIn(BlockTags.GOLD_ORES) || s.isIn(BlockTags.EMERALD_ORES)) {
            return tier >= 3 ? 2.5 : 0;                                                   // iron pickaxe
        }
        return 0;
    }

    private static boolean wantedOre(BlockState s, Task task, int tier) {
        return oreWeight(s, task, tier) > 0;
    }

    private static boolean rock(BlockState s) {
        return s.isOf(Blocks.STONE) || s.isOf(Blocks.DEEPSLATE) || s.isOf(Blocks.ANDESITE) || s.isOf(Blocks.DIORITE)
                || s.isOf(Blocks.GRANITE) || s.isOf(Blocks.TUFF);
    }

    /** The world as CaveFinder sees it. Never touches an unloaded chunk (that would force it to load). */
    private final class CaveTerrain implements CaveFinder.Terrain {
        private final ServerWorld world;
        private final Task task;
        private final int tier;
        private final Vec3d anchor;
        private final double maxDist;
        private final long now;
        private final BlockPos.Mutable m = new BlockPos.Mutable();
        private final int minY, maxY;

        CaveTerrain(ServerWorld world, Task task, int tier, Vec3d anchor, double maxDist, long now) {
            this.world = world;
            this.task = task;
            this.tier = tier;
            this.anchor = anchor;
            this.maxDist = maxDist;
            this.now = now;
            this.minY = world.getBottomY();
            this.maxY = world.getBottomY() + world.getHeight() - 1;
        }

        private boolean loaded(int x, int z) {
            return world.getChunkManager().isChunkLoaded(x >> 4, z >> 4);
        }

        @Override public boolean passable(int x, int y, int z) {
            if (y < minY || y > maxY || !loaded(x, z)) return false;
            return ChapterBotBrain.passable(world, m.set(x, y, z));
        }

        @Override public boolean floor(int x, int y, int z) {
            if (y < minY || y > maxY || !loaded(x, z)) return false;
            return ChapterBotBrain.solidFloor(world, m.set(x, y, z));
        }

        @Override public boolean allowed(int x, int z) {
            if (!loaded(x, z)) return false;
            return anchor == null || dist(x, z, anchor.x, anchor.z) <= maxDist;
        }

        @Override public double ore(int x, int y, int z) {
            if (y < minY || y > maxY || !loaded(x, z)) return 0;
            m.set(x, y, z);
            double w = oreWeight(world.getBlockState(m), task, tier);
            if (w <= 0 || blacklisted(m, now)) return 0;
            return w;
        }

        @Override public boolean roofed(int x, int y, int z) {
            if (!loaded(x, z)) return false;
            for (int yy = y + 2; yy <= y + 14 && yy <= maxY; yy++) {
                if (rock(world.getBlockState(m.set(x, yy, z)))) return true;
            }
            return false;
        }

        @Override public boolean visited(int x, int y, int z) {
            return ChapterBotBrain.this.visited.contains(coarse(x, y, z));
        }
    }

    // ================================================================== movement

    private void navigate(ServerWorld world, ServerPlayerEntity bot, Vec3d goal, long now) {
        // Not getting anywhere for ~10 s (stuck in a pit, behind a wall, wedged in a tree...)? Break out: pick a random
        // heading and climb / dig upwards that way for a while, whatever the real goal was.
        Vec3d here = new Vec3d(bot.getX(), bot.getY(), bot.getZ());
        if (now - lastNavTick > 30 || progPos == null) { progPos = here; progTick = now; progStuck = 0; } // was busy with something else
        lastNavTick = now;
        if (now >= escapeUntil && now - progTick >= 120) {
            progStuck = progPos.distanceTo(here) < 2.0 ? progStuck + 1 : 0;
            progPos = here;
            progTick = now;
            if (progStuck >= 2) {
                progStuck = 0;
                escapeUntil = now + 240;
                escapeHeading = rnd.nextDouble() * Math.PI * 2;
                detourUntil = 0;
                mining = null;
            }
        }
        boolean escaping = now < escapeUntil;
        if (escaping) goal = new Vec3d(bot.getX() + Math.cos(escapeHeading) * 10, bot.getY() + 5, bot.getZ() + Math.sin(escapeHeading) * 10);

        double ax = goal.x - bot.getX(), az = goal.z - bot.getZ(), dy = goal.y - bot.getY();
        double len = Math.sqrt(ax * ax + az * az);
        int dyWant = dy > 1.6 ? 1 : dy < -1.6 ? -1 : 0;
        boolean wantDown = dyWant == -1;
        if (noDigDown && !escaping && dyWant == -1) dyWant = 0; // walk (and fall off ledges), but never dig a staircase / shaft down
        boolean aligned = Math.abs(ax) < 0.8 && Math.abs(az) < 0.8;
        if (aligned && dyWant == 0) { stopMoving(); return; } // arrived

        // are we stuck?
        if (now - lastPosTick >= 20) {
            double moved = lastPos == null ? 99 : dist(bot.getX(), bot.getZ(), lastPos.x, lastPos.z) + Math.abs(bot.getY() - lastPos.y);
            stuck = (moving && moved < 0.35) ? stuck + 1 : 0;
            lastPos = new Vec3d(bot.getX(), bot.getY(), bot.getZ());
            lastPosTick = now;
            if (stuck >= 2) { stuck = 0; detour(now); cmd("jump"); }
        }

        // Which way to walk? On level ground the bot heads straight for the goal in ANY direction (the block grid is only
        // used to check what is in the way, in 8 directions). Going up / down a staircase, detours and arriving still
        // use the old one-axis-at-a-time movement.
        int dx, dz;
        double ux = 0, uz = 0;
        boolean freeDir = false;
        if (now < detourUntil) { dx = detourDx; dz = detourDz; }
        else if (aligned || len < 0.01) { int[] c = cardinal(heading); dx = c[0]; dz = c[1]; }
        else {
            ux = ax / len;
            uz = az / len;
            dx = Math.abs(ux) > 0.38 ? (ux > 0 ? 1 : -1) : 0; // 22.5 degree sectors -> 8 directions
            dz = Math.abs(uz) > 0.38 ? (uz > 0 ? 1 : -1) : 0;
            freeDir = dyWant == 0;
        }

        BlockPos f = bot.getBlockPos();

        // a diagonal step needs both neighbouring cells free, otherwise slide along the longer axis like before
        if (dx != 0 && dz != 0 && (!freeDir || !(passable(world, f.add(dx, 0, 0)) && passable(world, f.add(dx, 1, 0))
                && passable(world, f.add(0, 0, dz)) && passable(world, f.add(0, 1, dz))))) {
            if (Math.abs(ax) >= Math.abs(az)) dz = 0; else dx = 0;
            freeDir = false;
        }

        lastWorld = world;
        lastFeet = f;
        lastDx = dx;
        lastDz = dz;
        if (dx != 0 && dz != 0) { if (Math.abs(ax) >= Math.abs(az)) lastDz = 0; else lastDx = 0; }

        // can't climb straight up (e.g. the top of a tree): give that target up
        if (aligned && dyWant == 1) {
            if (target != null) blacklist(target, now);
            target = null;
            exploreGoal = null;
            detour(now);
            return;
        }

        // straight down
        if (aligned && dyWant == -1 && now >= detourUntil) {
            BlockPos below = f.down();
            if (!world.getBlockState(below).isAir()) {
                if (solidFloor(world, f.down(2)) && canMine(world, bot, below)) { beginMine(bot, below); return; }
                detour(now);
                return;
            }
            stopMoving();
            return;
        }

        BlockPos n = f.add(dx, 0, dz);
        List<BlockPos> dig = new ArrayList<>(3);
        boolean jump = false;
        BlockPos landing = n; // where we expect to end up, for the fall check

        if (dyWant == 1 && solidFloor(world, n)) {          // staircase up: n stays as the step
            addIfBlocked(world, dig, f.up(2));
            addIfBlocked(world, dig, n.up());
            addIfBlocked(world, dig, n.up(2));
            jump = true;
            landing = n.up();
        } else if (dyWant == -1) {                          // staircase down
            addIfBlocked(world, dig, n.up());
            addIfBlocked(world, dig, n);
            addIfBlocked(world, dig, n.down());
            landing = n.down();
        } else if (passable(world, n) && passable(world, n.up())) {
            // plain walking
        } else if (!passable(world, n) && passable(world, n.up()) && passable(world, n.up(2)) && passable(world, f.up(2))
                && solidFloor(world, n)) {
            jump = true;                                    // natural 1-block step
            landing = n.up();
        } else {
            addIfBlocked(world, dig, n.up());
            addIfBlocked(world, dig, n);
        }

        if (!dig.isEmpty()) {
            BlockPos first = dig.get(0);
            if ((noDig && !escaping) || !canMine(world, bot, first)) { detour(now); return; }
            beginMine(bot, first);
            return;
        }

        // never walk off a cliff or into liquid, and start steering round lava / water / cliffs two blocks early
        if (!safeLanding(world, landing)) { detour(now); return; }
        // don't jump down into pits: only drop more than one block when the goal really is lower
        if (dyWant == 0 && !jump && !wantDown && dropAt(world, n) >= 2) { detour(now); return; }
        if (dyWant == 0 && !jump && dangerAhead(world, f.add(dx * 2, 0, dz * 2))) { detour(now); return; }

        // turn smoothly towards where we want to go instead of snapping round
        if (freeDir) turnToward(bot, bot.getX() + ux * 4, bot.getZ() + uz * 4, 38.0, (rnd.nextDouble() - 0.5) * 5.0);
        else turnToward(bot, n.getX() + 0.5, n.getZ() + 0.5, 55.0, 0.0);
        if (!moving) { cmd("move forward"); moving = true; }

        // sprint over longer distances, and bunny-hop while doing it when the ground ahead is flat and clear
        boolean far = dyWant == 0 && len > 9;
        if (autoSprint) setSprint(far && bot.getHungerManager().getFoodLevel() > 6);
        if (bot.isOnGround() && now - lastJump > 8 && (jump || bot.horizontalCollision)) {
            cmd("jump");
            lastJump = now;
        } else if (bot.isOnGround() && sprinting && far && now - lastJump > 12 && clearRun(world, f, dx, dz)) {
            cmd("jump");
            lastJump = now;
        }
    }

    /** Aim the bot at (tx, tz) by turning at most maxStep degrees per decision (plus a little jitter), via Carpet's "look at". */
    private void turnToward(ServerPlayerEntity bot, double tx, double tz, double maxStep, double jitterDeg) {
        double ux = tx - bot.getX(), uz = tz - bot.getZ();
        if (ux * ux + uz * uz < 1.0e-4) return;
        double want = Math.toDegrees(Math.atan2(-ux, uz)) + jitterDeg; // Minecraft yaw: 0 = +z, 90 = -x
        double cur = bot.getYaw();
        double diff = want - cur;
        diff = diff - 360.0 * Math.floor((diff + 180.0) / 360.0);      // wrap to [-180, 180)
        if (diff > maxStep) diff = maxStep;
        else if (diff < -maxStep) diff = -maxStep;
        double yaw = Math.toRadians(cur + diff);
        lookAt(bot.getX() - Math.sin(yaw) * 4.0, bot.getEyeY(), bot.getZ() + Math.cos(yaw) * 4.0);
    }

    /** Flat, open ground for the next 4 blocks in direction (dx, dz): safe to sprint-jump. */
    private static boolean clearRun(ServerWorld world, BlockPos f, int dx, int dz) {
        for (int k = 1; k <= 4; k++) {
            BlockPos c = f.add(dx * k, 0, dz * k);
            if (!passable(world, c) || !passable(world, c.up()) || !passable(world, c.up(2))) return false;
            if (!solidFloor(world, c.down())) return false;
        }
        return true;
    }

    private void addIfBlocked(ServerWorld world, List<BlockPos> list, BlockPos p) {
        if (!passable(world, p)) list.add(p);
    }

    /** True if stepping one block (dx, dz) from f (and the block after it) is open, flat enough and safe to walk on. */
    private static boolean sideFree(ServerWorld world, BlockPos f, int dx, int dz) {
        BlockPos c = f.add(dx, 0, dz);
        BlockPos c2 = f.add(dx * 2, 0, dz * 2);
        return passable(world, c) && passable(world, c.up()) && safeLanding(world, c) && dropAt(world, c) < 2
                && passable(world, c2) && passable(world, c2.up()) && !dangerAhead(world, c2);
    }

    /** How many blocks of air (or nothing solid) there are under this cell before there is ground (or liquid). */
    private static int dropAt(ServerWorld world, BlockPos feet) {
        for (int k = 1; k <= 6; k++) {
            if (!passable(world, feet.down(k))) return k - 1;
        }
        return 6;
    }

    /**
     * In water: hold jump, swim to the nearest dry land and ignore everything else until out. Returns true while swimming.
     * (Carpet's plain "jump" is a single hop, which is not enough to stay afloat, so bots used to drown.)
     */
    private boolean swimOut(ServerWorld world, ServerPlayerEntity bot) {
        if (!bot.isTouchingWater()) {
            if (swimming) {
                swimming = false;
                cmd("stop");
                moving = false;
                sprinting = false;
            }
            return false;
        }
        mining = null;
        huntTarget = null;
        if (!swimming) {
            swimming = true;
            moving = false;
            sprinting = false;
            cmd("jump continuous");
            cmd("move forward");
        }
        BlockPos c = bot.getBlockPos();
        BlockPos.Mutable m = new BlockPos.Mutable();
        BlockPos best = null;
        double bd = Double.MAX_VALUE;
        for (int dx = -9; dx <= 9; dx++) {
            for (int dz = -9; dz <= 9; dz++) {
                for (int dy = -1; dy <= 2; dy++) {
                    m.set(c.getX() + dx, c.getY() + dy, c.getZ() + dz);
                    if (!passable(world, m) || !passable(world, m.up()) || !solidFloor(world, m.down())) continue;
                    double d = dx * dx + dz * dz + dy * dy;
                    if (d < bd) { bd = d; best = m.toImmutable(); }
                }
            }
        }
        if (best != null) turnToward(bot, best.getX() + 0.5, best.getZ() + 0.5, 100.0, 0.0);
        else lookAt(bot.getX() + Math.cos(heading) * 4, bot.getEyeY(), bot.getZ() + Math.sin(heading) * 4);
        return true;
    }

    /** Lava, water, fire, cactus... in this cell, or a drop of more than 3 blocks below it. */
    private static boolean dangerAhead(ServerWorld world, BlockPos c) {
        BlockState s = world.getBlockState(c);
        if (!s.getFluidState().isEmpty() || hazard(s)) return true;
        return passable(world, c) && !safeLanding(world, c);
    }

    /** Step sideways for a few seconds; after repeated failures give up on the current target. */
    private void detour(long now) {
        stopMoving();
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        int[] d = dirs[rnd.nextInt(4)];
        // go round the obstacle: prefer a free side (left / right of where we were heading), then back off
        if (lastWorld != null && lastFeet != null && (lastDx != 0 || lastDz != 0)) {
            int[][] sides = rnd.nextBoolean()
                    ? new int[][]{{-lastDz, lastDx}, {lastDz, -lastDx}, {-lastDx, -lastDz}}
                    : new int[][]{{lastDz, -lastDx}, {-lastDz, lastDx}, {-lastDx, -lastDz}};
            for (int[] sd : sides) {
                if (sideFree(lastWorld, lastFeet, sd[0], sd[1])) { d = sd; break; }
            }
        }
        detourDx = d[0];
        detourDz = d[1];
        detourUntil = now + 40 + rnd.nextInt(40);
        if (++strikes > 6) {
            strikes = 0;
            if (target != null) blacklist(target, now);
            target = null;
            exploreGoal = null;
            ignoreItemsUntil = now + 100;
        }
    }

    private void stopMoving() {
        if (moving) { cmd("stop"); moving = false; sprinting = false; } // Carpet's "stop" also ends the sprint
    }

    private void setSprint(boolean on) {
        if (on == sprinting) return;
        cmd(on ? "sprint" : "unsprint");
        sprinting = on;
    }

    private static int[] cardinal(double h) {
        double cx = Math.cos(h), cz = Math.sin(h);
        return Math.abs(cx) >= Math.abs(cz) ? new int[]{cx > 0 ? 1 : -1, 0} : new int[]{0, cz > 0 ? 1 : -1};
    }

    // ================================================================== world queries

    static boolean hazard(BlockState s) {
        return s.isOf(Blocks.MAGMA_BLOCK) || s.isOf(Blocks.CACTUS) || s.isOf(Blocks.FIRE) || s.isOf(Blocks.SOUL_FIRE)
                || s.isOf(Blocks.CAMPFIRE) || s.isOf(Blocks.SWEET_BERRY_BUSH) || s.isOf(Blocks.COBWEB)
                || s.isOf(Blocks.POWDER_SNOW) || s.isOf(Blocks.WITHER_ROSE) || s.isOf(Blocks.LAVA)
                || s.isOf(Blocks.BEDROCK);
    }

    /** Free to walk through: no collision, no liquid, nothing that hurts. */
    private static boolean passable(ServerWorld world, BlockPos p) {
        BlockState s = world.getBlockState(p);
        return s.getCollisionShape(world, p).isEmpty() && s.getFluidState().isEmpty() && !hazard(s);
    }

    private static boolean solidFloor(ServerWorld world, BlockPos p) {
        BlockState s = world.getBlockState(p);
        return !s.getCollisionShape(world, p).isEmpty() && s.getFluidState().isEmpty() && !hazard(s);
    }

    /** True if standing in `feet` is safe: the ground is within a 3 block drop and it is not liquid. */
    private static boolean safeLanding(ServerWorld world, BlockPos feet) {
        for (int k = 1; k <= 4; k++) {
            BlockPos below = feet.down(k);
            BlockState s = world.getBlockState(below);
            if (!s.getFluidState().isEmpty() || hazard(s)) return false;
            if (!s.getCollisionShape(world, below).isEmpty()) return k <= 4;
        }
        return false;
    }

    private boolean canMine(ServerWorld world, ServerPlayerEntity bot, BlockPos pos) {
        BlockState s = world.getBlockState(pos);
        if (s.isAir()) return true;
        if (!s.getFluidState().isEmpty() || hazard(s) || s.hasBlockEntity()) return false;
        if (s.getHardness(world, pos) < 0) return false;
        for (Direction d : Direction.values()) {
            if (!world.getBlockState(pos.offset(d)).getFluidState().isEmpty()) return false; // would flood / burn us
        }
        selectToolFor(bot, s);
        float delta = s.calcBlockBreakingDelta(bot, world, pos);
        return delta > 0 && 1.0f / delta <= 160;
    }

    /** First solid block on the straight line from the bot's eyes to the target, or null if the view is clear. */
    private static BlockPos firstBlocker(ServerWorld world, Vec3d eye, Vec3d to, BlockPos target) {
        Vec3d step = to.subtract(eye);
        double len = step.length();
        if (len < 0.5) return null;
        step = step.multiply(1.0 / len);
        for (double t = 0.4; t < len - 0.4; t += 0.4) {
            BlockPos p = BlockPos.ofFloored(eye.x + step.x * t, eye.y + step.y * t, eye.z + step.z * t);
            if (p.equals(target)) continue;
            if (!passable(world, p)) return p;
        }
        return null;
    }

    private HostileEntity nearestHostile(ServerWorld world, ServerPlayerEntity bot, double range) {
        List<HostileEntity> list = world.getEntitiesByClass(HostileEntity.class, bot.getBoundingBox().expand(range),
                e -> e.isAlive());
        HostileEntity best = null;
        double bd = Double.MAX_VALUE;
        for (HostileEntity e : list) {
            double d = bot.squaredDistanceTo(e);
            if (d < bd) { bd = d; best = e; }
        }
        return best;
    }

    private ItemEntity nearestItem(ServerWorld world, ServerPlayerEntity bot, Vec3d anchor, double maxDist) {
        List<ItemEntity> list = world.getEntitiesByClass(ItemEntity.class, bot.getBoundingBox().expand(7, 2, 7),
                e -> e.isAlive());
        ItemEntity best = null;
        double bd = Double.MAX_VALUE;
        for (ItemEntity e : list) {
            if (Math.abs(e.getY() - bot.getY()) > 1.6) continue;
            if (anchor != null && dist(e.getX(), e.getZ(), anchor.x, anchor.z) > maxDist - 4) continue;
            double d = bot.squaredDistanceTo(e);
            if (d < bd) { bd = d; best = e; }
        }
        return best;
    }

    // ================================================================== chat

    private static final String[] CHAT_ANY = {
            "this world is huge", "anyone else lagging?", "lol", "ok where is everyone", "we are lifesteal", "lets goooo",
            "dont die guys", "is it day or night rn", "nice biome", "my keyboard is smoking", "honestly this is fun",
            "who else is just vibing", "wait what was that sound", "gg so far", "ok i have a plan. kinda", "lifesteal!!"
    };
    private static final String[] CHAT_WOOD = {
            "need more wood", "chopping trees rn", "these trees go on forever", "need planks for a pickaxe",
            "wood first, everything else later", "anyone got a spare axe?"
    };
    private static final String[] CHAT_STONE = {
            "stone time", "getting cobble for a furnace", "pickaxe go brrr", "need 8 cobble for the furnace",
            "stone tools are so much better"
    };
    private static final String[] CHAT_IRON = {
            "looking for a cave with iron", "anybody found a cave?", "need iron", "iron armor soon",
            "furnace is ready, just need ore", "these caves are scary"
    };
    private static final String[] CHAT_DIAMOND = {
            "diamonds diamonds diamonds", "iron gear done, time for diamonds", "found any diamonds yet?",
            "need a diamond pickaxe", "going deeper", "i can hear the caves"
    };
    private static final String[] CHAT_HUNGRY = {
            "im so hungry", "need food", "gonna hunt some cows", "starving rn", "anyone see a pig?", "where are all the animals"
    };
    private static final String[] CHAT_HURT = {
            "ouch", "low health!!", "that was close", "i need to heal", "im almost dead lol"
    };
    private static final String[] CHAT_WAR = {
            "for the team!", "stay together", "watch your back", "who has spare armor?", "dont go alone", "we got this"
    };
    private static final String[] CHAT_BOUNTY = {
            "anyone seen my target?", "this bounty is mine", "dont run", "where did they go", "hunting season", "gonna find them"
    };

    /** Every few minutes a bot says something about what it is doing. Throttled per bot and for the whole run. */
    private void chatter(ServerPlayerEntity bot, ChapterManager.Run run, long now) {
        LifestealConfig cfg = LifestealConfig.get();
        if (!cfg.chapterBotChat) return;
        if (run.chapter == 1 && !runDone) return; // still sprinting away from the spawn circle
        if (nextChat == 0) { nextChat = now + cfg.chapterBotChatMinTicks / 2 + rnd.nextInt(cfg.chapterBotChatMinTicks * 2); return; }
        if (now < nextChat) return;
        nextChat = now + cfg.chapterBotChatMinTicks + rnd.nextInt(cfg.chapterBotChatMinTicks * 2);
        if (now < run.nextChatAt) return;                 // somebody else spoke a moment ago
        run.nextChatAt = now + 160 + rnd.nextInt(240);
        String[] pool;
        int roll = rnd.nextInt(100);
        if (bot.getHealth() <= 8.0f && roll < 60) pool = CHAT_HURT;
        else if (run.chapter == 2) pool = roll < 55 ? CHAT_WAR : CHAT_ANY;
        else if (run.chapter == 3) pool = roll < 55 ? CHAT_BOUNTY : CHAT_ANY;
        else if (bot.getHungerManager().getFoodLevel() <= 10 && roll < 60) pool = CHAT_HUNGRY;
        else if (roll < 30) pool = CHAT_ANY;
        else {
            switch (currentTask(bot)) {
                case WOOD -> pool = CHAT_WOOD;
                case STONE -> pool = CHAT_STONE;
                case IRON -> pool = CHAT_IRON;
                default -> pool = CHAT_DIAMOND;
            }
        }
        String line = pool[rnd.nextInt(pool.length)];
        if (line.equals(lastLine)) return;
        lastLine = line;
        ChapterManager.say(server, name, line);
    }

    // ================================================================== food: hunting animals and harvesting crops

    /** Nutrition of one item as a bot eats it (raw meat counts as cooked once the bot has a furnace); 0 = not food. */
    private int foodValue(ItemStack s) {
        boolean cook = hasFurnace;
        if (s.isOf(Items.COOKED_BEEF) || s.isOf(Items.COOKED_PORKCHOP)) return 8;
        if (s.isOf(Items.COOKED_MUTTON) || s.isOf(Items.COOKED_CHICKEN)) return 6;
        if (s.isOf(Items.BEEF) || s.isOf(Items.PORKCHOP)) return cook ? 8 : 3;
        if (s.isOf(Items.MUTTON) || s.isOf(Items.CHICKEN)) return cook ? 6 : 2;
        if (s.isOf(Items.BREAD) || s.isOf(Items.BAKED_POTATO)) return 5;
        if (s.isOf(Items.POTATO)) return cook ? 5 : 1;
        if (s.isOf(Items.CARROT)) return 3;
        if (s.isOf(Items.BEETROOT)) return 1;
        return 0;
    }

    /** Eat the best food in the inventory (simulated: the stack shrinks and the hunger bar fills). */
    private void eat(ServerPlayerEntity bot) {
        var inv = bot.getInventory();
        int bestSlot = -1, bestVal = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getStack(i);
            if (st.isEmpty()) continue;
            int v = foodValue(st);
            if (v > bestVal) { bestVal = v; bestSlot = i; }
        }
        if (bestSlot < 0) return;
        inv.getStack(bestSlot).decrement(1);
        int food = bot.getHungerManager().getFoodLevel();
        bot.getHungerManager().setFoodLevel(Math.min(20, food + bestVal));
        bot.swingHand(Hand.MAIN_HAND, true);
    }

    /**
     * Chapter 1 food logic. Returns true if the bot is busy with food this decision.
     * Bots now really get hungry: they eat what they carry, and when they are running low they hunt cows, pigs, sheep and
     * chickens (picking up the meat that drops), or harvest ripe crops (and replant them) if there are any around.
     */
    private boolean foodStep(ServerWorld world, ServerPlayerEntity bot, Vec3d anchor, LifestealConfig cfg, long now) {
        if (now >= nextEat) {
            nextEat = now + 20;
            // 3 wheat -> 1 bread (simulated crafting)
            if (count(bot, s -> s.isOf(Items.WHEAT)) >= 3) {
                take(bot, s -> s.isOf(Items.WHEAT), 3);
                give(bot, new ItemStack(Items.BREAD, 1));
            }
            if (bot.getHungerManager().getFoodLevel() <= 14) eat(bot);
            // never starve to death in the middle of the story
            if (bot.getHungerManager().getFoodLevel() <= 1 && now >= nextSafetyFood) {
                bot.getHungerManager().setFoodLevel(6);
                nextSafetyFood = now + 1200;
            }
        }

        // put a harvested crop back (simulated seeds)
        if (replantPos != null) {
            if (world.getBlockState(replantPos).isAir() && replantBlock != null
                    && world.getBlockState(replantPos.down()).isOf(Blocks.FARMLAND)) {
                world.setBlockState(replantPos, replantBlock.getDefaultState());
            }
            if (mining == null) replantPos = null;
        }

        int food = bot.getHungerManager().getFoodLevel();
        int foodItems = count(bot, s -> foodValue(s) > 0);
        boolean need = foodItems < 2 && food <= 13;

        // ---- hunting
        if (huntTarget != null) {
            if (!huntTarget.isAlive() || huntTarget.isRemoved()) {
                huntTarget = null;
                stopMoving();
            } else if (now - huntStart > 600) { // couldn't get it: leave animals alone for a while
                huntTarget = null;
                noHuntUntil = now + 900;
                stopMoving();
            }
        }
        if (huntTarget == null && now >= noHuntUntil && need) { // only when really hungry: wood and tools come first
            AnimalEntity a = nearestAnimal(world, bot, anchor, cfg.chapterTeamMaxDist, 28);
            if (a != null) { huntTarget = a; huntStart = now; }
            else noHuntUntil = now + 100; // nothing around: look again in 5 seconds
        }
        if (huntTarget != null) {
            hunt(world, bot, huntTarget, now);
            return true;
        }

        // ---- farming: ripe crops nearby
        if (need && cropTarget == null && now >= nextHarvest) {
            nextHarvest = now + 60;
            cropTarget = findCrop(world, bot, anchor, cfg.chapterTeamMaxDist, now);
            cropStart = now;
        }
        if (cropTarget != null) {
            if (!ripeCrop(world, cropTarget) || now - cropStart > 400) {
                if (now - cropStart > 400) blacklist(cropTarget, now);
                cropTarget = null;
                return false;
            }
            Vec3d c = Vec3d.ofCenter(cropTarget);
            if (bot.getEyePos().distanceTo(c) <= 3.5) {
                replantPos = cropTarget;
                replantBlock = world.getBlockState(cropTarget).getBlock();
                beginMine(bot, cropTarget);
                cropTarget = null;
            } else {
                noDig = false;
                navigate(world, bot, c, now);
            }
            return true;
        }
        return false;
    }

    /** Chase and kill one animal: sprint at it, then swing the sword. */
    private void hunt(ServerWorld world, ServerPlayerEntity bot, AnimalEntity a, long now) {
        mining = null;
        double d = bot.distanceTo(a);
        selectHotbar(SLOT_SWORD);
        if (d > 3.0) {
            noDig = false; // break whatever is in the way (leaves, dirt, a hillside...)
            navigate(world, bot, new Vec3d(a.getX(), a.getY(), a.getZ()), now);
            if (autoSprint) setSprint(d > 5 && bot.getHungerManager().getFoodLevel() > 6);
            return;
        }
        stopMoving();
        lookAt(a.getX(), a.getY() + a.getHeight() * 0.6, a.getZ());
        if (now - lastAttack >= 12) {
            cmd("attack once");
            lastAttack = now;
        }
    }

    private AnimalEntity nearestAnimal(ServerWorld world, ServerPlayerEntity bot, Vec3d anchor, double maxDist, double radius) {
        List<AnimalEntity> list = world.getEntitiesByClass(AnimalEntity.class, bot.getBoundingBox().expand(radius, 8, radius),
                e -> e.isAlive() && !e.isBaby() && !e.hasCustomName()
                        && (e instanceof CowEntity || e instanceof PigEntity || e instanceof SheepEntity || e instanceof ChickenEntity));
        AnimalEntity best = null;
        double bd = Double.MAX_VALUE;
        for (AnimalEntity e : list) {
            if (Math.abs(e.getY() - bot.getY()) > 6) continue;
            if (anchor != null && dist(e.getX(), e.getZ(), anchor.x, anchor.z) > maxDist - 4) continue;
            double d = bot.squaredDistanceTo(e);
            if (d < bd) { bd = d; best = e; }
        }
        return best;
    }

    private static boolean ripeCrop(ServerWorld world, BlockPos p) {
        BlockState st = world.getBlockState(p);
        return st.getBlock() instanceof CropBlock crop && crop.isMature(st);
    }

    /** Nearest ripe wheat / carrot / potato / beetroot within 12 blocks of the bot (and inside the team area). */
    private BlockPos findCrop(ServerWorld world, ServerPlayerEntity bot, Vec3d anchor, double maxDist, long now) {
        BlockPos c = bot.getBlockPos();
        BlockPos.Mutable m = new BlockPos.Mutable();
        BlockPos best = null;
        double bd = Double.MAX_VALUE;
        for (int dx = -12; dx <= 12; dx++) {
            for (int dz = -12; dz <= 12; dz++) {
                for (int dy = -2; dy <= 2; dy++) {
                    m.set(c.getX() + dx, c.getY() + dy, c.getZ() + dz);
                    if (!ripeCrop(world, m) || blacklisted(m, now)) continue;
                    if (anchor != null && dist(m.getX() + 0.5, m.getZ() + 0.5, anchor.x, anchor.z) > maxDist - 4) continue;
                    double d = dx * dx + dz * dz + dy * dy;
                    if (d < bd) { bd = d; best = m.toImmutable(); }
                }
            }
        }
        return best;
    }

    // ================================================================== combat

    private void fight(ServerPlayerEntity bot, HostileEntity foe, long now) {
        stopMoving();
        mining = null;
        selectHotbar(SLOT_SWORD);
        lookAt(foe.getX(), foe.getY() + foe.getHeight() * 0.6, foe.getZ());
        if (bot.squaredDistanceTo(foe) < 3.3 * 3.3 && now - lastAttack >= 12) {
            cmd("attack once");
            lastAttack = now;
        }
    }

    // ================================================================== chapter 2: wars

    /** One decision for a Chapter 2 bot: run away if hurt, fight whoever it hates, then go where its mode says. */
    private void thinkWar(ServerWorld world, ServerPlayerEntity bot, ChapterManager.Run run, long now) {
        Chapter2 c2 = run.c2;
        Chapter2.BotData d = c2.data(name);
        LifestealConfig cfg = LifestealConfig.get();
        if (bot.isTouchingWater()) cmd("jump"); // swim up

        // badly hurt: sometimes better players than others turn and run for home
        if (bot.getHealth() <= 6.0f && now >= d.retreatCooldown && rnd.nextInt(100) < 70 - skill * 4) {
            d.retreatUntil = now + 100;
            d.retreatCooldown = now + 600;
        }
        if (now < d.retreatUntil) {
            Vec3d home = c2.homeOf(name, bot, d);
            if (home != null) {
                if (mining != null) mineTick(world, bot);
                else { noDig = false; navigate(world, bot, home, now); setSprint(true); }
                return;
            }
        }

        // fight whoever this bot is hostile to (enemy teams at war, grudges, relation below -40)
        double range = d.mode == Chapter2.Mode.WAR ? cfg.chapter2AggroRange + 8 : cfg.chapter2AggroRange;
        ServerPlayerEntity foe = c2.pickTarget(server, bot, d, now, range);
        if (foe != null) {
            mining = null;
            fightPlayer(bot, foe, now);
            return;
        }
        HostileEntity mob = nearestHostile(world, bot, 5.0);
        if (mob != null) {
            fight(bot, mob, now);
            return;
        }

        if (mining != null) { mineTick(world, bot); return; }

        Chapter2.Goal goal = c2.goalFor(server, bot, d, now);
        if (goal == null) { stopMoving(); return; }
        double dist = dist(bot.getX(), bot.getZ(), goal.pos().x, goal.pos().z);
        if (dist > goal.arrive()) {
            wander = null;
            // marching a long way may need tunnelling, but near home bots shouldn't dig into builds
            noDig = dist < 25 && d.mode != Chapter2.Mode.WAR;
            navigate(world, bot, goal.pos(), now);
            setSprint(goal.sprint() && dist > 12);
            return;
        }
        // arrived: stand around, wandering a few blocks every now and then
        setSprint(false);
        noDig = true;
        if (now >= nextWander) {
            nextWander = now + 80 + rnd.nextInt(120);
            double a = rnd.nextDouble() * Math.PI * 2, rr = 2 + rnd.nextDouble() * 6;
            wander = new Vec3d(goal.pos().x + Math.cos(a) * rr, bot.getY(), goal.pos().z + Math.sin(a) * rr);
        }
        if (wander != null && dist(bot.getX(), bot.getZ(), wander.x, wander.z) > 1.5) navigate(world, bot, wander, now);
        else stopMoving();
    }

    // ================================================================== chapter 3: bounty hunting

    /** One decision for a Chapter 3 bot: wait for a duel answer, fight whoever it should fight, else walk to its target. */
    private void thinkBounty(ServerWorld world, ServerPlayerEntity bot, ChapterManager.Run run, long now) {
        Chapter3 c3 = run.c3;
        Chapter3.BotData d = c3.data(name);
        if (bot.isTouchingWater()) cmd("jump"); // swim up

        // the bot hunting you asked for a duel: it stands still and watches you until you answer
        if (c3.waitingForDuel(name)) {
            ServerPlayerEntity human = server.getPlayerManager().getPlayer(run.owner);
            if (human != null) {
                Vec3d eye = human.getEyePos();
                lookAt(eye.x, eye.y - 0.25, eye.z);
            }
            stopMoving();
            return;
        }

        ServerPlayerEntity foe = c3.foeOf(server, bot, d, now);
        if (foe != null) {
            mining = null;
            fightPlayer(bot, foe, now);
            return;
        }
        HostileEntity mob = nearestHostile(world, bot, 5.0);
        if (mob != null) {
            fight(bot, mob, now);
            return;
        }
        if (mining != null) { mineTick(world, bot); return; }

        Vec3d goal = c3.goalFor(server, bot, d);
        if (goal == null) { stopMoving(); return; }
        double dist = dist(bot.getX(), bot.getZ(), goal.x, goal.z);
        if (dist > 2.5) {
            wander = null;
            noDig = false; // long walks may need tunnelling
            navigate(world, bot, goal, now);
            setSprint(dist > 10);
            return;
        }
        stopMoving();
    }

    /** Melee another player (bot or human): close in, crit-hop, swing. Better players swing a little faster. */
    private void fightPlayer(ServerPlayerEntity bot, ServerPlayerEntity foe, long now) {
        selectHotbar(SLOT_SWORD);
        Vec3d eye = foe.getEyePos();
        lookAt(eye.x, eye.y - 0.25, eye.z);
        double d = bot.distanceTo(foe);
        if (d > 2.4) {
            if (!moving) { cmd("move forward"); moving = true; }
            setSprint(true);
        } else if (moving && d < 1.6) {
            stopMoving();
        }
        if (bot.isOnGround() && now - lastJump > 8 && bot.horizontalCollision) {
            cmd("jump");
            lastJump = now;
        } else if (bot.isOnGround() && d < 3.6 && d > 1.5 && now - lastJump > 16) {
            cmd("jump"); // jump-attacks hit harder
            lastJump = now;
        }
        if (d < 3.2 && now - lastAttack >= 14 - skill / 2) {
            cmd("attack once");
            lastAttack = now;
        }
    }

    // ================================================================== mining

    private void beginMine(ServerPlayerEntity bot, BlockPos pos) {
        stopMoving();
        mining = pos;
        mineProgress = 0;
        mineNeeded = 0;
    }

    private void mineTick(ServerWorld world, ServerPlayerEntity bot) {
        BlockState s = world.getBlockState(mining);
        if (s.isAir()) { mining = null; return; }
        Vec3d c = Vec3d.ofCenter(mining);
        if (bot.getEyePos().distanceTo(c) > 5.0) { mining = null; return; }
        if (mineNeeded == 0) {
            selectToolFor(bot, s);
            float delta = s.calcBlockBreakingDelta(bot, world, mining);
            if (delta <= 0) { blacklist(mining, 0); mining = null; return; }
            double ticks = Math.ceil(1.0 / delta) * (1.5 - skill * 0.08); // better players mine faster
            mineNeeded = (int) Math.max(3, Math.min(200, ticks));
        }
        lookAt(c.x, c.y, c.z);
        bot.swingHand(Hand.MAIN_HAND, true);
        mineProgress += THINK;
        if (mineProgress >= mineNeeded) {
            BlockPos done = mining;
            bot.interactionManager.tryBreakBlock(done);
            mining = null;
            mineNeeded = 0;
            if (!world.getBlockState(done).isAir()) { // refused (protected / odd block): don't loop on it
                blacklist(done, now);
                if (done.equals(target)) target = null;
                detour(now);
            }
        }
    }

    private void selectToolFor(ServerPlayerEntity bot, BlockState s) {
        ItemStack axe = bot.getInventory().getStack(SLOT_AXE);
        ItemStack pick = bot.getInventory().getStack(SLOT_PICK);
        if (s.isIn(BlockTags.LOGS) && isOneOf(axe, AXES)) selectHotbar(SLOT_AXE);
        else if (isOneOf(pick, PICKS)) selectHotbar(SLOT_PICK);
        else selectHotbar(8); // bare hands / whatever is in the last slot
    }

    // ================================================================== crafting & inventory (simulated)

    private void progress(ServerPlayerEntity bot, long now) {
        if (smeltCount > 0 && now >= smeltDone) {
            give(bot, new ItemStack(Items.IRON_INGOT, smeltCount));
            smeltCount = 0;
        }

        int pick = bestTier(bot, PICKS);
        int sword = bestTier(bot, SWORDS);
        int axe = bestTier(bot, AXES);

        if (pick == 0) craft(bot, Items.WOODEN_PICKAXE, Mat.PLANK, 3, 2, SLOT_PICK);
        pick = bestTier(bot, PICKS);
        if (pick >= 1 && axe == 0) craft(bot, Items.WOODEN_AXE, Mat.PLANK, 3, 2, SLOT_AXE);
        if (pick >= 1 && sword == 0) craft(bot, Items.WOODEN_SWORD, Mat.PLANK, 2, 1, SLOT_SWORD);
        if (pick == 1) craft(bot, Items.STONE_PICKAXE, Mat.COBBLE, 3, 2, SLOT_PICK);
        pick = bestTier(bot, PICKS);
        if (pick >= 2 && sword < 2) craft(bot, Items.STONE_SWORD, Mat.COBBLE, 2, 1, SLOT_SWORD);
        if (pick >= 2 && axe < 2) craft(bot, Items.STONE_AXE, Mat.COBBLE, 3, 2, SLOT_AXE);

        if (!hasFurnace && pick >= 2 && count(bot, s -> s.isIn(ItemTags.STONE_CRAFTING_MATERIALS)) >= 8) {
            take(bot, s -> s.isIn(ItemTags.STONE_CRAFTING_MATERIALS), 8);
            hasFurnace = true;
        }

        // smelt raw iron (needs the furnace and ~1 log of fuel per 2 items)
        int raw = count(bot, s -> s.isOf(Items.RAW_IRON));
        if (hasFurnace && smeltCount == 0 && raw > 0) {
            int n = Math.min(raw, 8);
            int logFuel = (n + 1) / 2;
            boolean haveFuel = true;
            int coalFuel = (n + 7) / 8; // one coal smelts 8 items
            if (count(bot, s -> s.isOf(Items.COAL)) >= coalFuel) take(bot, s -> s.isOf(Items.COAL), coalFuel);
            else if (count(bot, s -> s.isIn(ItemTags.LOGS)) >= logFuel) take(bot, s -> s.isIn(ItemTags.LOGS), logFuel);
            else if (count(bot, s -> s.isIn(ItemTags.PLANKS)) >= n) take(bot, s -> s.isIn(ItemTags.PLANKS), n);
            else haveFuel = false;
            if (haveFuel) {
                take(bot, s -> s.isOf(Items.RAW_IRON), n);
                smeltCount = n;
                smeltDone = now + (long) (n * 100 * (1.4 - skill * 0.06));
            }
        }

        int ingots = count(bot, s -> s.isOf(Items.IRON_INGOT));
        if (pick == 2 && ingots >= 3) craft(bot, Items.IRON_PICKAXE, Mat.INGOT, 3, 2, SLOT_PICK);
        pick = bestTier(bot, PICKS);
        if (pick >= 3) {
            if (sword < 3 && count(bot, s -> s.isOf(Items.IRON_INGOT)) >= 2) craft(bot, Items.IRON_SWORD, Mat.INGOT, 2, 1, SLOT_SWORD);
            armour(bot, EquipmentSlot.CHEST, Items.IRON_CHESTPLATE, Items.DIAMOND_CHESTPLATE, 8);
            armour(bot, EquipmentSlot.LEGS, Items.IRON_LEGGINGS, Items.DIAMOND_LEGGINGS, 7);
            armour(bot, EquipmentSlot.HEAD, Items.IRON_HELMET, Items.DIAMOND_HELMET, 5);
            armour(bot, EquipmentSlot.FEET, Items.IRON_BOOTS, Items.DIAMOND_BOOTS, 4);
        }

        int diamonds = count(bot, s -> s.isOf(Items.DIAMOND));
        if (pick == 3 && diamonds >= 3) craft(bot, Items.DIAMOND_PICKAXE, Mat.DIAMOND, 3, 2, SLOT_PICK);
        pick = bestTier(bot, PICKS);
        if (pick >= 4 && sword < 4 && diamonds >= 2) craft(bot, Items.DIAMOND_SWORD, Mat.DIAMOND, 2, 1, SLOT_SWORD);
    }

    /** Iron armour into an empty slot, diamond armour over anything that isn't already diamond. */
    private void armour(ServerPlayerEntity bot, EquipmentSlot slot, Item iron, Item diamond, int cost) {
        ItemStack worn = bot.getEquippedStack(slot);
        if (worn.isOf(diamond)) return;
        if (count(bot, s -> s.isOf(Items.DIAMOND)) >= cost && bestTier(bot, PICKS) >= 4) {
            take(bot, s -> s.isOf(Items.DIAMOND), cost);
            bot.equipStack(slot, new ItemStack(diamond));
        } else if (worn.isEmpty() && count(bot, s -> s.isOf(Items.IRON_INGOT)) >= cost) {
            take(bot, s -> s.isOf(Items.IRON_INGOT), cost);
            bot.equipStack(slot, new ItemStack(iron));
        }
    }

    private boolean craft(ServerPlayerEntity bot, Item result, Mat mat, int matCost, int sticks, int hotbarSlot) {
        int haveSticks = count(bot, s -> s.isOf(Items.STICK));
        int stickBatches = haveSticks >= sticks ? 0 : (sticks - haveSticks + 3) / 4;
        int stickPlanks = stickBatches * 2;
        int planksNeeded = (mat == Mat.PLANK ? matCost : 0) + stickPlanks;

        if (mat != Mat.PLANK && count(bot, matPredicate(mat)) < matCost) return false;
        if (!ensurePlanks(bot, planksNeeded)) return false;

        if (stickBatches > 0) {
            take(bot, s -> s.isIn(ItemTags.PLANKS), stickPlanks);
            give(bot, new ItemStack(Items.STICK, stickBatches * 4));
        }
        take(bot, s -> s.isOf(Items.STICK), sticks);
        take(bot, matPredicate(mat), matCost);
        placeInHotbar(bot, hotbarSlot, new ItemStack(result));
        return true;
    }

    private static Predicate<ItemStack> matPredicate(Mat mat) {
        return switch (mat) {
            case PLANK -> s -> s.isIn(ItemTags.PLANKS);
            case COBBLE -> s -> s.isIn(ItemTags.STONE_CRAFTING_MATERIALS);
            case INGOT -> s -> s.isOf(Items.IRON_INGOT);
            case DIAMOND -> s -> s.isOf(Items.DIAMOND);
        };
    }

    /** Make sure the bot holds at least n planks, turning logs into planks if needed (1 log = 4 planks). */
    private boolean ensurePlanks(ServerPlayerEntity bot, int n) {
        if (n <= 0) return true;
        int planks = count(bot, s -> s.isIn(ItemTags.PLANKS));
        if (planks >= n) return true;
        int logsNeeded = (n - planks + 3) / 4;
        if (count(bot, s -> s.isIn(ItemTags.LOGS)) < logsNeeded) return false;
        take(bot, s -> s.isIn(ItemTags.LOGS), logsNeeded);
        give(bot, new ItemStack(Items.OAK_PLANKS, logsNeeded * 4));
        return true;
    }

    private int woodEquivalent(ServerPlayerEntity bot) {
        return count(bot, s -> s.isIn(ItemTags.LOGS)) + count(bot, s -> s.isIn(ItemTags.PLANKS)) / 4;
    }

    private int bestTier(ServerPlayerEntity bot, Item[] tiers) {
        int best = 0;
        for (int i = 0; i < tiers.length; i++) {
            final Item it = tiers[i];
            if (count(bot, s -> s.isOf(it)) > 0) best = i + 1;
        }
        return best;
    }

    private static boolean isOneOf(ItemStack s, Item[] items) {
        for (Item i : items) if (s.isOf(i)) return true;
        return false;
    }

    private static int count(ServerPlayerEntity bot, Predicate<ItemStack> p) {
        int total = 0;
        var inv = bot.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getStack(i);
            if (!s.isEmpty() && p.test(s)) total += s.getCount();
        }
        return total;
    }

    private static void take(ServerPlayerEntity bot, Predicate<ItemStack> p, int n) {
        var inv = bot.getInventory();
        for (int i = 0; i < 36 && n > 0; i++) {
            ItemStack s = inv.getStack(i);
            if (s.isEmpty() || !p.test(s)) continue;
            int t = Math.min(n, s.getCount());
            s.decrement(t);
            n -= t;
        }
    }

    private static void give(ServerPlayerEntity bot, ItemStack stack) {
        bot.getInventory().insertStack(stack);
        if (!stack.isEmpty()) bot.dropItem(stack, false); // inventory full
    }

    /** Put a tool into a fixed hotbar slot (replacing the old tier of that tool); displaced items move elsewhere. */
    private static void placeInHotbar(ServerPlayerEntity bot, int slot, ItemStack tool) {
        var inv = bot.getInventory();
        ItemStack old = inv.getStack(slot);
        inv.setStack(slot, tool);
        if (!old.isEmpty() && !isTool(old)) give(bot, old);
    }

    private static boolean isTool(ItemStack s) {
        return isOneOf(s, PICKS) || isOneOf(s, SWORDS) || isOneOf(s, AXES);
    }

    /** Throw away stuff bots would never use so the inventory doesn't fill up while tunnelling. */
    private static void cleanInventory(ServerPlayerEntity bot) {
        var inv = bot.getInventory();
        int cobble = 0;
        for (int i = 3; i < 36; i++) {
            ItemStack s = inv.getStack(i);
            if (s.isEmpty()) continue;
            boolean tooMuchCobble = false;
            if (s.isIn(ItemTags.STONE_CRAFTING_MATERIALS)) {
                cobble += s.getCount();
                tooMuchCobble = cobble > 192;
            }
            if (tooMuchCobble || s.isOf(Items.DIRT) || s.isOf(Items.GRAVEL) || s.isOf(Items.SAND) || s.isOf(Items.ANDESITE)
                    || s.isOf(Items.DIORITE) || s.isOf(Items.GRANITE) || s.isOf(Items.TUFF) || s.isOf(Items.COARSE_DIRT)
                    || s.isOf(Items.FLINT) || s.isIn(ItemTags.LEAVES) || s.isIn(ItemTags.SAPLINGS)) {
                inv.setStack(i, ItemStack.EMPTY);
            }
        }
    }

    // ================================================================== commands & small helpers

    private void selectHotbar(int slot) {
        if (curHotbar == slot) return;
        curHotbar = slot;
        cmd("hotbar " + (slot + 1));
    }

    private void lookAt(double x, double y, double z) {
        cmd(String.format(Locale.ROOT, "look at %.2f %.2f %.2f", x, y, z));
    }

    private void cmd(String c) {
        BotManager.run(server, "player " + name + " " + c);
    }

    private void blacklist(BlockPos p, long now) {
        blacklist.put(p.asLong(), now + 20 * 60);
    }

    private boolean blacklisted(BlockPos p, long now) {
        Long until = blacklist.get(p.asLong());
        if (until == null) return false;
        if (now > until) { blacklist.remove(p.asLong()); return false; }
        return true;
    }

    private static double dist(double x1, double z1, double x2, double z2) {
        double dx = x1 - x2, dz = z1 - z2;
        return Math.sqrt(dx * dx + dz * dz);
    }
}
