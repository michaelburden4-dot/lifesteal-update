package com.lifesteal;

import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.attribute.EntityAttributeInstance;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Chapter 2: "The First Wars".
 *
 * Every team already has a base somewhere around the world and is kitted out for its skill level. Over time:
 *  - teams declare war on each other, march across the map and kill each other for hearts (bots have hearts too;
 *    a bot at 0 hearts is out for good, otherwise it respawns at its team's base),
 *  - friendly teams slowly drift into alliances and call each other in when a war starts,
 *  - the team nearest to you slowly gets annoyed at you and eventually declares war on you,
 *  - /base gives your team a base (respawn point, diamond armour stock, villagers). Once you have one, your
 *    teammates sometimes stay back there and you have to call them to fights.
 *
 * One Chapter2 object belongs to one ChapterManager.Run. The per-bot movement is in ChapterBotBrain.thinkWar.
 */
final class Chapter2 {
    enum Mode {
        /** Hang around the base (or the spot they were told to hold). */
        HOME,
        /** Walk with the human. */
        FOLLOW,
        /** Walk with the human and go after anything hostile near them. */
        FIGHT,
        /** Marching on an enemy team. */
        WAR
    }

    static final class BotData {
        int hearts;
        Mode mode = Mode.HOME;
        /** Name of the player this bot is currently angry at, until grudgeUntil. */
        String grudge;
        long grudgeUntil;
        long retreatUntil, retreatCooldown;
        /** Where to stay when the team has no base. */
        Vec3d homePos;
        Vec3d lastDeath;
    }

    static final class War {
        final int att, def;
        final long start, end;

        War(int att, int def, long start, long end) {
            this.att = att;
            this.def = def;
            this.start = start;
            this.end = end;
        }
    }

    record Respawn(String name, long at) {}

    record Goal(Vec3d pos, double arrive, boolean sprint) {}

    final ChapterManager.Run run;
    final Random rnd = new Random();
    private final Map<String, BotData> datas = new HashMap<>();
    /** group id -> base position */
    final Map<Integer, Vec3d> bases = new HashMap<>();
    /** group id -> diamond armour sets still in the base's stock */
    final Map<Integer, Integer> armorStock = new HashMap<>();
    final List<War> wars = new ArrayList<>();
    /** Alliances between groups, "lo-hi". */
    private final Set<String> allies = new HashSet<>();
    /** Bots that really died (as opposed to being removed) and are about to disconnect. */
    final Set<String> died = new HashSet<>();
    final Set<String> eliminated = new HashSet<>();
    final List<Respawn> respawns = new ArrayList<>();
    final ArrayDeque<Integer> toPlace = new ArrayDeque<>();
    private final Map<Integer, Integer> placeTries = new HashMap<>();
    private Vec3d humanOrigin = Vec3d.ZERO;

    private long nextWarAt, nextRivalAt, nextAllyAt, nextRollAt;
    int rivalGroup = -1;
    /** 0 calm, 1 annoyed, 2 hostile, 3 at war with you, -1 resolved */
    int rivalStage = 0;
    private boolean tipShown;

    private Chapter2(ChapterManager.Run run) {
        this.run = run;
    }

    // ================================================================== start

    static void start(MinecraftServer server, ServerPlayerEntity player) {
        LifestealConfig cfg = LifestealConfig.get();
        LifestealState state = LifestealState.get(server);
        ServerWorld world = Compat.world(player);
        String me = player.getGameProfile().name();
        Random rnd = new Random();

        List<String> team = new ArrayList<>();
        for (String n : state.teams.getOrDefault(player.getUuid(), List.of())) {
            String c = TeamRoster.canonical(n);
            if (c != null && !c.equalsIgnoreCase(me) && !team.contains(c) && !ChapterManager.isOnline(server, c)) team.add(c);
        }
        if (team.size() > TeamRoster.MAX_TEAMMATES) team = new ArrayList<>(team.subList(0, TeamRoster.MAX_TEAMMATES));

        List<String> pool = new ArrayList<>();
        for (String n : TeamRoster.NAMES) {
            if (n.equalsIgnoreCase(me) || team.contains(n) || ChapterManager.isOnline(server, n)) continue;
            pool.add(n);
        }
        Collections.shuffle(pool, rnd);
        int room = Math.max(4, cfg.chapter2MaxBots - team.size());
        while (pool.size() > room) pool.remove(pool.size() - 1);
        if (pool.isEmpty()) {
            ChapterManager.tell(player, "Nobody left on the roster to spawn.", Formatting.RED);
            return;
        }

        ChapterManager.Run r = new ChapterManager.Run(player.getUuid(), world, 2);
        Chapter2 c2 = new Chapter2(r);
        r.c2 = c2;
        r.humanGroup = 0;
        c2.humanOrigin = Compat.pos(player);

        // teams: yours = group 0, everybody else grouped by skill (similar skill together, with some randomness)
        final Map<String, Double> sortKey = new HashMap<>();
        for (String n : pool) sortKey.put(n, state.skillOf(n) + (rnd.nextDouble() - 0.5) * 2.5);
        pool.sort(Comparator.comparingDouble((String n) -> sortKey.get(n)).reversed());
        r.groups.put(0, new ArrayList<>(team));
        for (String n : team) r.groupOf.put(n.toLowerCase(Locale.ROOT), 0);
        for (int i = 0; i < pool.size(); i++) {
            int g = 1 + i / 4;
            r.groups.computeIfAbsent(g, k -> new ArrayList<>()).add(pool.get(i));
            r.groupOf.put(pool.get(i).toLowerCase(Locale.ROOT), g);
        }
        for (Integer g : r.groups.keySet()) r.groupHeading.put(g, rnd.nextDouble() * Math.PI * 2);

        // friendship starting values: teammates like each other, and your teammates like you
        for (Map.Entry<Integer, List<String>> e : r.groups.entrySet()) {
            List<String> mem = e.getValue();
            for (int i = 0; i < mem.size(); i++) {
                for (int j = i + 1; j < mem.size(); j++) {
                    Relations.setIfAbsent(state, mem.get(i), mem.get(j), 45 + rnd.nextInt(20));
                }
                if (e.getKey() == 0) Relations.setIfAbsent(state, mem.get(i), me, 50 + rnd.nextInt(20));
            }
        }

        for (String n : team) c2.data(n).mode = Mode.FOLLOW;

        // a base you set earlier with /base is still yours
        String saved = state.bases.get(player.getUuid().toString());
        if (saved != null) {
            try {
                String[] p = saved.split(",");
                c2.bases.put(0, new Vec3d(Integer.parseInt(p[0]) + 0.5, Integer.parseInt(p[1]), Integer.parseInt(p[2]) + 0.5));
                c2.armorStock.put(0, 4);
                for (String n : team) c2.data(n).mode = Mode.HOME;
            } catch (RuntimeException ignored) {
                // corrupt entry: ignore it
            }
        }

        // your teammates spawn around you
        Vec3d here = c2.humanOrigin;
        for (int i = 0; i < team.size(); i++) {
            double a = Math.PI * 2 * i / Math.max(1, team.size()) + rnd.nextDouble();
            double x = here.x + Math.cos(a) * 3, z = here.z + Math.sin(a) * 3;
            int gy = ChapterManager.groundY(world, (int) Math.floor(x), (int) Math.floor(z));
            double y = gy == ChapterManager.INVALID ? here.y : gy;
            ChapterManager.enqueue(r, new ChapterManager.Slot(team.get(i), x, y, z, 0f));
        }

        // every other team gets a base somewhere around you (found a bit at a time so the server doesn't stall)
        for (Integer g : r.groups.keySet()) if (g != 0) c2.toPlace.add(g);

        ChapterManager.begin(server, r);
        player.sendMessage(Text.literal("Chapter 2: The First Wars. " + (team.size() + pool.size())
                + " players are heading to their bases...").formatted(Formatting.GOLD), false);
    }

    // ================================================================== base placement

    void tickPlacing(MinecraftServer server, long tick) {
        Integer g = toPlace.peek();
        if (g == null) return;
        LifestealConfig cfg = LifestealConfig.get();
        ServerWorld world = run.world;
        boolean last = placeTries.merge(g, 1, Integer::sum) > 30;
        for (int attempt = 0; attempt < 3; attempt++) {
            double a = rnd.nextDouble() * Math.PI * 2;
            double rad = last ? 30 + rnd.nextInt(30)
                    : cfg.chapter2MinRadius + rnd.nextDouble() * (cfg.chapter2MaxRadius - cfg.chapter2MinRadius);
            int bx = (int) Math.floor(humanOrigin.x + Math.cos(a) * rad);
            int bz = (int) Math.floor(humanOrigin.z + Math.sin(a) * rad);
            int by = ChapterManager.groundY(world, bx, bz);
            if (by == ChapterManager.INVALID) continue;
            if (!last && (!flatEnough(world, bx, bz, by) || tooClose(bx, bz, 70))) continue;
            place(g, new Vec3d(bx + 0.5, by, bz + 0.5));
            toPlace.poll();
            return;
        }
        if (last) { // nothing found after 30 tries: put them near you rather than never
            place(g, new Vec3d(humanOrigin.x + 25, humanOrigin.y, humanOrigin.z + 25));
            toPlace.poll();
        }
    }

    private boolean flatEnough(ServerWorld world, int x, int z, int y) {
        int[][] d = {{6, 0}, {-6, 0}, {0, 6}, {0, -6}};
        for (int[] o : d) {
            int h = ChapterManager.groundY(world, x + o[0], z + o[1]);
            if (h == ChapterManager.INVALID || Math.abs(h - y) > 4) return false;
        }
        return true;
    }

    private boolean tooClose(int x, int z, double min) {
        for (Vec3d b : bases.values()) {
            double dx = b.x - x, dz = b.z - z;
            if (dx * dx + dz * dz < min * min) return true;
        }
        double dx = humanOrigin.x - x, dz = humanOrigin.z - z;
        return dx * dx + dz * dz < min * min;
    }

    private void place(int g, Vec3d base) {
        bases.put(g, base);
        armorStock.put(g, 2);
        List<String> mem = run.groups.getOrDefault(g, List.of());
        for (int i = 0; i < mem.size(); i++) {
            double a = Math.PI * 2 * i / Math.max(1, mem.size());
            double x = base.x + Math.cos(a) * 3, z = base.z + Math.sin(a) * 3;
            int gy = ChapterManager.groundY(run.world, (int) Math.floor(x), (int) Math.floor(z));
            double y = gy == ChapterManager.INVALID ? base.y : gy;
            ChapterManager.enqueue(run, new ChapterManager.Slot(mem.get(i), x, y, z, 0f));
        }
    }

    void onAllArrived(MinecraftServer server, ServerPlayerEntity owner, long tick) {
        LifestealConfig cfg = LifestealConfig.get();
        LifestealState state = LifestealState.get(server);
        // the team whose base is nearest to you becomes your rival
        double best = Double.MAX_VALUE;
        for (Integer g : run.groups.keySet()) {
            if (g == run.humanGroup) continue;
            Vec3d b = bases.get(g);
            if (b == null) continue;
            double dx = b.x - humanOrigin.x, dz = b.z - humanOrigin.z;
            double d = dx * dx + dz * dz;
            if (d < best) {
                best = d;
                rivalGroup = g;
            }
        }
        if (rivalGroup >= 0) {
            String me = owner.getGameProfile().name();
            for (String m : run.groups.getOrDefault(rivalGroup, List.of())) {
                Relations.set(state, m, me, Math.min(Relations.get(state, m, me), -5));
            }
        }
        nextWarAt = tick + cfg.chapter2FirstWarTicks;
        nextRivalAt = tick + cfg.chapter2RivalStageTicks;
        nextAllyAt = tick + 600;
        nextRollAt = tick + 600;
        ChapterManager.tell(owner, "Everyone is at their base. The first wars are coming...", Formatting.GOLD);
        ChapterManager.tell(owner, "Crouch + right-click a player to talk to them. /base sets your team's base.",
                Formatting.GRAY);
    }

    // ================================================================== groups & helpers

    BotData data(String name) {
        return datas.computeIfAbsent(name.toLowerCase(Locale.ROOT), k -> {
            BotData d = new BotData();
            d.hearts = LifestealConfig.get().startingHearts;
            return d;
        });
    }

    int groupOfName(String name) {
        return run.groupOf.getOrDefault(name.toLowerCase(Locale.ROOT), -1);
    }

    int groupOfPlayer(ServerPlayerEntity p) {
        if (p.getUuid().equals(run.owner)) return run.humanGroup;
        return groupOfName(p.getGameProfile().name());
    }

    /** Members of a group that are in the world right now. */
    List<String> alive(int g) {
        List<String> out = new ArrayList<>();
        for (String n : run.groups.getOrDefault(g, List.of())) if (run.present.contains(n)) out.add(n);
        return out;
    }

    String teamName(int g) {
        if (g == run.humanGroup) return "your team";
        List<String> m = run.groups.getOrDefault(g, List.of());
        return m.isEmpty() ? "an unknown team" : m.get(0) + "'s team";
    }

    /** Where a group is: its base, or else the middle of whoever is alive. null if nobody. */
    Vec3d groupPos(MinecraftServer server, int g) {
        Vec3d base = bases.get(g);
        if (base != null) return base;
        if (g == run.humanGroup) {
            // no base yet: the fight is wherever you are
            ServerPlayerEntity h = server.getPlayerManager().getPlayer(run.owner);
            if (h != null && Compat.world(h) == run.world) return Compat.pos(h);
        }
        double sx = 0, sy = 0, sz = 0;
        int n = 0;
        for (String m : alive(g)) {
            ServerPlayerEntity p = server.getPlayerManager().getPlayer(m);
            if (p == null) continue;
            sx += p.getX();
            sy += p.getY();
            sz += p.getZ();
            n++;
        }
        if (g == run.humanGroup) {
            ServerPlayerEntity h = server.getPlayerManager().getPlayer(run.owner);
            if (h != null && Compat.world(h) == run.world) {
                sx += h.getX();
                sy += h.getY();
                sz += h.getZ();
                n++;
            }
        }
        return n == 0 ? null : new Vec3d(sx / n, sy / n, sz / n);
    }

    private static String pairKey(int a, int b) {
        return Math.min(a, b) + "-" + Math.max(a, b);
    }

    boolean isAllied(int a, int b) {
        return a != b && allies.contains(pairKey(a, b));
    }

    void setAlly(int a, int b, boolean on) {
        if (on) allies.add(pairKey(a, b));
        else allies.remove(pairKey(a, b));
    }

    boolean atWar(int a, int b) {
        for (War w : wars) if ((w.att == a && w.def == b) || (w.att == b && w.def == a)) return true;
        return false;
    }

    private boolean isAttacker(int g) {
        for (War w : wars) if (w.att == g) return true;
        return false;
    }

    /** Average friendliness between two teams (a couple of sampled pairs). */
    double groupRelation(LifestealState state, int a, int b) {
        List<String> ma = run.groups.getOrDefault(a, List.of());
        List<String> mb = run.groups.getOrDefault(b, List.of());
        if (ma.isEmpty() || mb.isEmpty()) return 0;
        double sum = 0;
        int n = 0;
        for (int i = 0; i < Math.min(2, ma.size()); i++) {
            for (int j = 0; j < Math.min(2, mb.size()); j++) {
                sum += Relations.get(state, ma.get(i), mb.get(j));
                n++;
            }
        }
        return sum / n;
    }

    private static void broadcast(MinecraftServer server, String msg, Formatting color) {
        server.getPlayerManager().broadcast(Text.literal(msg).formatted(color), false);
    }

    private String leaderOf(int g) {
        List<String> a = alive(g);
        return a.isEmpty() ? null : a.get(0);
    }

    // ================================================================== tick

    void tick(MinecraftServer server, ServerPlayerEntity owner, long tick) {
        if (tick % 5 == 0) processRespawns(server, tick);
        if (run.phase != ChapterManager.Phase.WAR || tick % 20 != 0) return;
        LifestealState state = LifestealState.get(server);
        rivalLogic(server, owner, state, tick);
        warLogic(server, owner, state, tick);
        allianceLogic(server, state, tick);
        baseRoll(server, owner, tick);
    }

    // ---- respawns

    private void processRespawns(MinecraftServer server, long tick) {
        for (Iterator<Respawn> it = respawns.iterator(); it.hasNext(); ) {
            Respawn rs = it.next();
            if (tick < rs.at()) continue;
            it.remove();
            if (eliminated.contains(rs.name())) continue;
            int g = groupOfName(rs.name());
            if (g < 0) continue;
            BotData d = data(rs.name());
            Vec3d pos = bases.get(g);
            if (pos == null) pos = groupPos(server, g);
            if (pos == null) pos = d.lastDeath;
            if (pos == null) continue;
            double a = rnd.nextDouble() * Math.PI * 2;
            double x = pos.x + Math.cos(a) * 2.5, z = pos.z + Math.sin(a) * 2.5;
            int gy = ChapterManager.groundY(run.world, (int) Math.floor(x), (int) Math.floor(z));
            double y = gy == ChapterManager.INVALID ? pos.y : gy;
            // your teammates wait at the base when you have one: you have to call them
            d.mode = (g == run.humanGroup && !bases.containsKey(g)) ? Mode.FOLLOW : Mode.HOME;
            if (g == run.humanGroup && !bases.containsKey(g)) d.homePos = null;
            ChapterManager.spawnSlot(server, run, new ChapterManager.Slot(rs.name(), x, y, z, 0f));
        }
    }

    // ---- wars

    private void warLogic(MinecraftServer server, ServerPlayerEntity owner, LifestealState state, long tick) {
        LifestealConfig cfg = LifestealConfig.get();

        for (Iterator<War> it = wars.iterator(); it.hasNext(); ) {
            War w = it.next();
            boolean anyWarrior = false;
            for (String n : alive(w.att)) {
                if (data(n).mode == Mode.WAR) {
                    anyWarrior = true;
                    break;
                }
            }
            boolean defGone = w.def != run.humanGroup && alive(w.def).isEmpty();
            if (tick >= w.end || !anyWarrior || defGone) {
                it.remove();
                if (!isAttacker(w.att)) {
                    for (String n : alive(w.att)) if (data(n).mode == Mode.WAR) data(n).mode = Mode.HOME;
                }
                broadcast(server, "[WAR] The war between " + teamName(w.att) + " and " + teamName(w.def) + " is over.",
                        Formatting.YELLOW);
            }
        }

        if (tick < nextWarAt || wars.size() >= cfg.chapter2MaxWars) return;
        nextWarAt = tick + cfg.chapter2WarIntervalTicks / 2 + rnd.nextInt(Math.max(1, cfg.chapter2WarIntervalTicks));

        List<Integer> attackers = new ArrayList<>();
        for (Integer g : run.groups.keySet()) {
            if (g == run.humanGroup || isAttacker(g) || alive(g).size() < 2) continue;
            attackers.add(g);
        }
        if (attackers.isEmpty()) return;
        int a = attackers.get(rnd.nextInt(attackers.size()));
        int best = -1;
        double bestScore = Double.MAX_VALUE;
        for (Integer g : run.groups.keySet()) {
            if (g == a || isAllied(a, g) || atWar(a, g) || (alive(g).isEmpty() && g != run.humanGroup)) continue;
            // the human's team is a slightly less likely target: the rival has its own storyline
            double score = groupRelation(state, a, g) + (rnd.nextDouble() - 0.5) * 30 + (g == run.humanGroup ? 15 : 0);
            if (score < bestScore) {
                bestScore = score;
                best = g;
            }
        }
        if (best >= 0) declareWar(server, owner, a, best, tick, false);
    }

    void declareWar(MinecraftServer server, ServerPlayerEntity owner, int att, int def, long tick, boolean support) {
        if (att == def || att == run.humanGroup || atWar(att, def) || isAllied(att, def)) return;
        LifestealConfig cfg = LifestealConfig.get();
        List<String> members = alive(att);
        if (members.isEmpty()) return;
        wars.add(new War(att, def, tick, tick + cfg.chapter2WarDurationTicks));

        Collections.shuffle(members, rnd);
        int send = Math.max(1, (int) Math.ceil(members.size() * 0.6));
        if (members.size() > 1) send = Math.min(send, members.size() - 1); // somebody stays to hold the base
        for (int i = 0; i < send; i++) data(members.get(i)).mode = Mode.WAR;

        String text = support
                ? "[WAR] " + teamName(att) + " joins the war against " + teamName(def) + "!"
                : "[WAR] " + teamName(att) + " has declared war on " + teamName(def) + "!";
        broadcast(server, text, Formatting.RED);
        if (def == run.humanGroup) {
            Vec3d from = groupPos(server, att);
            String where = "";
            if (from != null) where = " They are coming from around " + (int) from.x + ", " + (int) from.z + ".";
            ChapterManager.tell(owner, "They are marching on your team!" + where, Formatting.RED);
        }

        if (!support) {
            // allies of either side get dragged in
            for (Integer h : new ArrayList<>(run.groups.keySet())) {
                if (h == att || h == def || h == run.humanGroup) continue;
                if (isAllied(h, def) && rnd.nextInt(100) < 70) declareWar(server, owner, h, att, tick, true);
                else if (isAllied(h, att) && rnd.nextInt(100) < 70) declareWar(server, owner, h, def, tick, true);
            }
        }
    }

    /** Where a bot in WAR mode is heading, or null if its team has no war to fight. */
    private Vec3d warTarget(MinecraftServer server, int g) {
        for (War w : wars) if (w.att == g) return groupPos(server, w.def);
        return null;
    }

    // ---- alliances

    private void allianceLogic(MinecraftServer server, LifestealState state, long tick) {
        if (tick < nextAllyAt) return;
        nextAllyAt = tick + 400;
        // the friendliest pair of teams grows a little closer each time, until they ally
        int bestA = -1, bestB = -1;
        double best = -1000;
        List<Integer> ids = new ArrayList<>(run.groups.keySet());
        for (int i = 0; i < ids.size(); i++) {
            for (int j = i + 1; j < ids.size(); j++) {
                int a = ids.get(i), b = ids.get(j);
                if (a == run.humanGroup || b == run.humanGroup) continue; // you make your own alliances
                if (isAllied(a, b) || atWar(a, b) || alive(a).isEmpty() || alive(b).isEmpty()) continue;
                double rel = groupRelation(state, a, b);
                if (rel > best) {
                    best = rel;
                    bestA = a;
                    bestB = b;
                }
            }
        }
        if (bestA < 0) return;
        if (best >= 40) {
            setAlly(bestA, bestB, true);
            broadcast(server, "[ALLIANCE] " + teamName(bestA) + " and " + teamName(bestB) + " have formed an alliance!",
                    Formatting.AQUA);
        } else {
            String x = alive(bestA).get(0), y = alive(bestB).get(0);
            Relations.add(state, x, y, 6);
        }
    }

    // ---- the team next door gets annoyed at you

    private void rivalLogic(MinecraftServer server, ServerPlayerEntity owner, LifestealState state, long tick) {
        if (rivalGroup < 0 || rivalStage < 0 || tick < nextRivalAt) return;
        LifestealConfig cfg = LifestealConfig.get();
        String leader = leaderOf(rivalGroup);
        if (leader == null) {
            rivalStage = -1;
            return;
        }
        String me = owner.getGameProfile().name();

        // you made peace (or an alliance) with them: the story ends here
        double rel = 0;
        List<String> rm = alive(rivalGroup);
        for (String m : rm) rel += Relations.get(state, m, me);
        rel /= rm.size();
        if (isAllied(rivalGroup, run.humanGroup) || rivalGroup == run.humanGroup || rel >= 15) {
            if (rivalStage > 0) ChapterManager.say(server, leader, "Alright " + me + ", maybe I was wrong about you. We're good.");
            rivalStage = -1;
            return;
        }

        switch (rivalStage) {
            case 0 -> {
                ChapterManager.say(server, leader, me + ", your team has been building awfully close to our land...");
                for (String m : rm) Relations.add(state, m, me, -15);
                rivalStage = 1;
                nextRivalAt = tick + cfg.chapter2RivalStageTicks;
            }
            case 1 -> {
                ChapterManager.say(server, leader, me + ", last warning. Take your team and get off our territory.");
                for (String m : rm) Relations.add(state, m, me, -25);
                rivalStage = 2;
                nextRivalAt = tick + cfg.chapter2RivalStageTicks;
                ChapterManager.tell(owner, leader + "'s team has started to hate you. Give them gifts or talk to make peace.",
                        Formatting.RED);
            }
            case 2 -> {
                ChapterManager.say(server, leader, "That's it, " + me + "! We're coming for your base!");
                declareWar(server, owner, rivalGroup, run.humanGroup, tick, false);
                rivalStage = 3;
                nextRivalAt = tick + cfg.chapter2RivalStageTicks;
            }
            default -> {
                // at war: when it has ended and they are still angry they come back for another go
                if (!atWar(rivalGroup, run.humanGroup)) {
                    rivalStage = 2;
                    nextRivalAt = tick + cfg.chapter2RivalStageTicks / 2;
                } else {
                    nextRivalAt = tick + 200;
                }
            }
        }
    }

    // ---- teammates staying back at the base

    private static final String[] STAY_LINES = {
            "I'll stay back and guard the base.",
            "Someone has to watch the villagers. Shout if you need me.",
            "I'm going to hold down the base. Call me when it's a real fight.",
            "Not my fight right now. I'll be at the base."
    };

    private void baseRoll(MinecraftServer server, ServerPlayerEntity owner, long tick) {
        if (tick < nextRollAt) return;
        nextRollAt = tick + 400;
        Vec3d base = bases.get(run.humanGroup);
        if (base == null) return;
        double dx = owner.getX() - base.x, dz = owner.getZ() - base.z;
        if (dx * dx + dz * dz < 30 * 30) return; // you are home: everyone is fine
        LifestealState state = LifestealState.get(server);
        boolean someoneStayed = false;
        for (String n : alive(run.humanGroup)) {
            BotData d = data(n);
            if (d.mode != Mode.FOLLOW) continue;
            int skill = state.skillOf(n);
            if (rnd.nextInt(100) < 22 + (10 - skill) * 2) {
                d.mode = Mode.HOME;
                ChapterManager.say(server, n, STAY_LINES[rnd.nextInt(STAY_LINES.length)]);
                someoneStayed = true;
            }
        }
        if (someoneStayed && !tipShown) {
            tipShown = true;
            ChapterManager.tell(owner, "Tip: crouch + right-click a teammate (or use /base come) to call them to a fight.",
                    Formatting.GRAY);
        }
    }

    // ================================================================== bots joining, dying, leaving

    void onBotJoined(MinecraftServer server, String name) {
        ServerPlayerEntity bot = server.getPlayerManager().getPlayer(name);
        if (bot == null) return;
        BotData d = data(name);
        applyHearts(bot, d.hearts);
        giveKit(server, bot, name, groupOfName(name));
        ChapterManager.startBrain(server, run, name);
    }

    private static void applyHearts(ServerPlayerEntity bot, int hearts) {
        EntityAttributeInstance attr = bot.getAttributeInstance(EntityAttributes.MAX_HEALTH);
        if (attr != null) attr.setBaseValue(Math.max(1, hearts) * 2.0);
        bot.setHealth(bot.getMaxHealth());
    }

    /** Gear by skill level. A base with diamond armour in stock hands out a full set instead. */
    private void giveKit(MinecraftServer server, ServerPlayerEntity bot, String name, int g) {
        int roll = LifestealState.get(server).skillOf(name) + rnd.nextInt(3) - 1;
        Item sword, helm, chest, legs, boots;
        if (armorStock.getOrDefault(g, 0) > 0) {
            armorStock.merge(g, -1, Integer::sum);
            sword = roll >= 7 ? Items.DIAMOND_SWORD : Items.IRON_SWORD;
            helm = Items.DIAMOND_HELMET;
            chest = Items.DIAMOND_CHESTPLATE;
            legs = Items.DIAMOND_LEGGINGS;
            boots = Items.DIAMOND_BOOTS;
        } else if (roll >= 9) {
            sword = Items.DIAMOND_SWORD;
            helm = Items.DIAMOND_HELMET;
            chest = Items.DIAMOND_CHESTPLATE;
            legs = Items.DIAMOND_LEGGINGS;
            boots = Items.DIAMOND_BOOTS;
        } else if (roll >= 7) {
            sword = Items.DIAMOND_SWORD;
            helm = Items.DIAMOND_HELMET;
            chest = Items.IRON_CHESTPLATE;
            legs = Items.IRON_LEGGINGS;
            boots = Items.DIAMOND_BOOTS;
        } else if (roll >= 5) {
            sword = Items.IRON_SWORD;
            helm = Items.IRON_HELMET;
            chest = Items.IRON_CHESTPLATE;
            legs = Items.IRON_LEGGINGS;
            boots = Items.IRON_BOOTS;
        } else if (roll >= 3) {
            sword = Items.STONE_SWORD;
            helm = Items.IRON_HELMET;
            chest = Items.IRON_CHESTPLATE;
            legs = Items.CHAINMAIL_LEGGINGS;
            boots = Items.CHAINMAIL_BOOTS;
        } else {
            sword = Items.STONE_SWORD;
            helm = Items.CHAINMAIL_HELMET;
            chest = Items.CHAINMAIL_CHESTPLATE;
            legs = Items.LEATHER_LEGGINGS;
            boots = Items.LEATHER_BOOTS;
        }
        bot.equipStack(EquipmentSlot.HEAD, new ItemStack(helm));
        bot.equipStack(EquipmentSlot.CHEST, new ItemStack(chest));
        bot.equipStack(EquipmentSlot.LEGS, new ItemStack(legs));
        bot.equipStack(EquipmentSlot.FEET, new ItemStack(boots));
        bot.getInventory().setStack(2, new ItemStack(sword)); // hotbar slot 3 = the brain's sword slot
    }

    /** A bot (or you) just died. Hearts move, grudges form, and bots get queued to respawn. */
    void onDeath(MinecraftServer server, ServerPlayerEntity victim, ServerPlayerEntity killer) {
        LifestealState state = LifestealState.get(server);
        LifestealConfig cfg = LifestealConfig.get();
        String vn = victim.getGameProfile().name();
        String kn = killer == null ? null : killer.getGameProfile().name();
        boolean victimBot = run.all.contains(vn.toLowerCase(Locale.ROOT));
        boolean killerBot = kn != null && run.all.contains(kn.toLowerCase(Locale.ROOT));
        int vg = groupOfPlayer(victim);
        int kg = killer == null ? -1 : groupOfPlayer(killer);

        if (victimBot) {
            BotData vd = data(vn);
            vd.hearts--;
            vd.lastDeath = Compat.pos(victim);
            died.add(vn);
            if (killerBot) {
                BotData kd = data(kn);
                if (kd.hearts < cfg.maxHearts) kd.hearts++;
            }
            if (killer != null) {
                Relations.add(state, vn, kn, -45);
                for (String mate : alive(vg)) if (!mate.equalsIgnoreCase(vn)) Relations.add(state, mate, kn, -20);
                if (vg >= 0 && kg >= 0 && isAllied(vg, kg)) {
                    setAlly(vg, kg, false);
                    broadcast(server, "[ALLIANCE] " + teamName(vg) + " and " + teamName(kg) + " have broken their alliance!",
                            Formatting.GOLD);
                }
            }
            String by = kn == null ? "something" : kn;
            if (vd.hearts <= 0) {
                eliminated.add(vn);
                broadcast(server, "[WAR] " + by + " killed " + vn + ". " + vn + " is out of hearts and has been eliminated!",
                        Formatting.DARK_RED);
            } else {
                broadcast(server, "[WAR] " + by + " killed " + vn + " (" + vd.hearts + " heart"
                        + (vd.hearts == 1 ? "" : "s") + " left)", Formatting.GRAY);
            }
        } else if (killerBot && victim.getUuid().equals(run.owner)) {
            Relations.add(state, kn, vn, -15);
        }
    }

    /** Called when a bot has disconnected. Deaths turn into respawns (or elimination); anything else is final. */
    void onBotGone(MinecraftServer server, String name) {
        if (!died.remove(name)) return;
        if (eliminated.contains(name) || data(name).hearts <= 0) {
            int g = groupOfName(name);
            List<String> mem = run.groups.get(g);
            if (mem != null) mem.remove(name);
            run.groupOf.remove(name.toLowerCase(Locale.ROOT));
            return;
        }
        respawns.add(new Respawn(name, ChapterManager.now() + LifestealConfig.get().chapter2RespawnTicks));
    }

    // ================================================================== fighting

    /** Nearest player (bot or you) this bot wants to fight right now, or null. */
    ServerPlayerEntity pickTarget(MinecraftServer server, ServerPlayerEntity bot, BotData d, long now, double range) {
        LifestealState state = null;
        ServerPlayerEntity best = null;
        double bestD = range * range;
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            if (p == bot || !p.isAlive() || p.isSpectator() || p.isCreative()) continue;
            if (Compat.world(p) != run.world) continue;
            double dist = bot.squaredDistanceTo(p);
            if (dist >= bestD) continue;
            if (state == null) state = LifestealState.get(server);
            if (!hostile(state, bot, d, p, now)) continue;
            bestD = dist;
            best = p;
        }
        return best;
    }

    private boolean hostile(LifestealState state, ServerPlayerEntity bot, BotData d, ServerPlayerEntity p, long now) {
        int gp = groupOfPlayer(p);
        if (gp < 0) return false; // somebody who isn't part of the story
        String bn = bot.getGameProfile().name();
        int gb = groupOfName(bn);
        if (gb == gp || isAllied(gb, gp)) return false;
        String pn = p.getGameProfile().name();
        if (d.grudge != null && now < d.grudgeUntil && d.grudge.equalsIgnoreCase(pn)) return true;
        if (atWar(gb, gp)) return true;
        return Relations.get(state, bn, pn) <= Relations.HOSTILE;
    }

    /** You hit a bot. It gets angrier, and usually hits back. */
    void onPlayerHit(MinecraftServer server, ServerPlayerEntity victim, ServerPlayerEntity attacker) {
        if (!attacker.getUuid().equals(run.owner)) return;
        String vn = victim.getGameProfile().name();
        if (!run.all.contains(vn.toLowerCase(Locale.ROOT))) return;
        LifestealState state = LifestealState.get(server);
        String me = attacker.getGameProfile().name();
        int rel = Relations.add(state, vn, me, -3);
        BotData d = data(vn);
        // a good friend shrugs off the odd accidental hit
        if (rel > 30) return;
        d.grudge = me;
        d.grudgeUntil = ChapterManager.now() + 400;
    }

    // ================================================================== movement goals

    Goal goalFor(MinecraftServer server, ServerPlayerEntity bot, BotData d, long now) {
        String name = bot.getGameProfile().name();
        int g = groupOfName(name);
        if (d.mode == Mode.WAR) {
            Vec3d t = warTarget(server, g);
            if (t != null) return new Goal(t, 5, true);
            d.mode = Mode.HOME;
        }
        if (d.mode == Mode.FOLLOW || d.mode == Mode.FIGHT) {
            ServerPlayerEntity human = server.getPlayerManager().getPlayer(run.owner);
            if (human != null && human.isAlive() && Compat.world(human) == run.world && g == run.humanGroup) {
                return new Goal(Compat.pos(human), d.mode == Mode.FIGHT ? 4 : 6, true);
            }
            d.mode = Mode.HOME;
        }
        Vec3d home = homeOf(name, bot, d);
        return home == null ? null : new Goal(home, 10, false);
    }

    /** The spot a bot stays at: its team's base, or the place it was told to hold. */
    Vec3d homeOf(String name, ServerPlayerEntity bot, BotData d) {
        Vec3d base = bases.get(groupOfName(name));
        if (base != null) return base;
        if (d.homePos == null) d.homePos = Compat.pos(bot);
        return d.homePos;
    }

    // ================================================================== talking to bots

    /** "Come fight with me" (true) or "stay at the base" (false) for the whole team. Returns how many heard it. */
    int callTeam(MinecraftServer server, boolean come) {
        int n = 0;
        for (String m : alive(run.humanGroup)) {
            BotData d = data(m);
            d.mode = come ? Mode.FIGHT : Mode.HOME;
            if (!come && !bases.containsKey(run.humanGroup)) {
                ServerPlayerEntity b = server.getPlayerManager().getPlayer(m);
                if (b != null) d.homePos = Compat.pos(b);
            }
            if (n < 2) ChapterManager.say(server, m, come ? "On my way!" : "Got it, holding here.");
            n++;
        }
        return n;
    }

    /** /base: your team's base moved here. */
    void setHumanBase(MinecraftServer server, ServerPlayerEntity player, Vec3d pos) {
        bases.put(run.humanGroup, pos);
        armorStock.put(run.humanGroup, 4);
        for (String m : alive(run.humanGroup)) data(m).homePos = null;
    }

    /** Move a bot into another team. */
    void moveBot(String name, int to) {
        int from = groupOfName(name);
        if (from >= 0) {
            List<String> mem = run.groups.get(from);
            if (mem != null) mem.remove(name);
        }
        run.groups.computeIfAbsent(to, k -> new ArrayList<>()).add(name);
        run.groupOf.put(name.toLowerCase(Locale.ROOT), to);
    }

    /** The bot agrees to join your team. false if you are full. */
    boolean invite(MinecraftServer server, String botName) {
        int g = groupOfName(botName);
        if (g < 0 || g == run.humanGroup) return false;
        if (alive(run.humanGroup).size() >= TeamRoster.MAX_TEAMMATES) return false;
        LifestealState state = LifestealState.get(server);
        for (String m : alive(g)) if (!m.equalsIgnoreCase(botName)) Relations.add(state, m, botName, -8);
        moveBot(botName, run.humanGroup);
        data(botName).mode = Mode.FOLLOW;
        data(botName).homePos = null;
        return true;
    }

    /** You join the bot's team. Your old teammates become a team of their own. false if that team is full. */
    boolean humanJoin(MinecraftServer server, ServerPlayerEntity player, String botName) {
        int g = groupOfName(botName);
        int old = run.humanGroup;
        if (g < 0 || g == old || alive(g).size() >= 4) return false;
        LifestealState state = LifestealState.get(server);
        String me = player.getGameProfile().name();
        for (String m : alive(old)) {
            BotData d = data(m);
            d.mode = Mode.HOME;
            ServerPlayerEntity b = server.getPlayerManager().getPlayer(m);
            if (b != null && !bases.containsKey(old)) d.homePos = Compat.pos(b);
            Relations.add(state, m, me, -15);
        }
        run.humanGroup = g;
        data(botName).mode = Mode.FOLLOW;
        if (rivalGroup == g) rivalStage = -1;
        Vec3d b = bases.get(g);
        if (b != null) {
            BotManager.run(server, String.format(Locale.ROOT,
                    "execute in minecraft:overworld run spawnpoint %s %d %d %d", me,
                    (int) Math.floor(b.x), (int) Math.floor(b.y), (int) Math.floor(b.z)));
        }
        return true;
    }

    /** One line for the chapter status command. */
    List<String> statusLines(MinecraftServer server) {
        List<String> out = new ArrayList<>();
        out.add("Wars running: " + wars.size());
        for (War w : wars) out.add("  " + teamName(w.att) + " -> " + teamName(w.def));
        out.add("Rival: " + (rivalGroup < 0 ? "none" : teamName(rivalGroup)) + " (stage " + rivalStage + ")");
        List<Map.Entry<String, BotData>> all = new ArrayList<>(datas.entrySet());
        all.sort((a, b) -> Integer.compare(b.getValue().hearts, a.getValue().hearts));
        StringBuilder sb = new StringBuilder("Most hearts: ");
        for (int i = 0; i < Math.min(5, all.size()); i++) {
            if (i > 0) sb.append(", ");
            sb.append(all.get(i).getKey()).append(" ").append(all.get(i).getValue().hearts);
        }
        out.add(sb.toString());
        out.add("Eliminated: " + eliminated.size());
        return out;
    }
}
