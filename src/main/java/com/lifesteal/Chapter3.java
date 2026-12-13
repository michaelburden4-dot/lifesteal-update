package com.lifesteal;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.attribute.EntityAttributeInstance;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.MutableText;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Chapter 3: "The Bounty Hunters".
 *
 * Everybody (you and every bot) has a bounty target: one other player they are hunting. Yours is shown at the bottom
 * of your screen (action bar): the name and how many blocks away they are.
 *  - Kill your bounty target: you get 2 hearts instead of 1 and you take over THEIR bounty target.
 *  - Bots hunt each other, so they fight each other all over the map and deaths come up in chat.
 *  - After every death a few other bots react in chat (lol, LMAO, rip, ggs, f, :O, rip name, bro got cooked...).
 *  - One bot at a time has YOU as its target. It walks up to you and either jumps you straight away, asks for a
 *    duel (walk up to it or hit it to accept), or loses its nerve and gives up. A new hunter shows up later.
 *
 * Bots have hearts like in Chapter 2: a death costs one, at 0 the bot is out for good, otherwise it respawns somewhere
 * around you. One Chapter3 belongs to one ChapterManager.Run; the per-bot movement is ChapterBotBrain.thinkBounty.
 */
final class Chapter3 {
    /** What the bot that is hunting the human is doing. */
    enum Plan {
        /** Walking towards the human. */
        HUNT,
        /** Attacking the human. */
        AMBUSH,
        /** Asked for a duel and is standing still waiting for an answer. */
        DUEL_WAIT,
        /** Duel accepted: fighting. */
        DUEL_FIGHT
    }

    static final class BotData {
        int hearts;
        Vec3d lastDeath;
        /** Somebody who just hit this bot: it hits back until revengeUntil. */
        String revenge;
        long revengeUntil;
        // only used while this bot is the one hunting the human
        Plan plan = Plan.HUNT;
        boolean decided;
        boolean duelOffered;
        long planUntil;
    }

    record Respawn(String name, long at) {}

    record Chat(String name, String text, long at) {}

    final ChapterManager.Run run;
    final Random rnd = new Random();
    private final String humanName;
    private final Map<String, BotData> datas = new HashMap<>();
    /** lower-case hunter name -> the name of the player they are hunting. The human is in here too. */
    private final Map<String, String> targets = new HashMap<>();
    /** Every bot that is in this chapter and not eliminated. */
    private final List<String> roster = new ArrayList<>();
    final Set<String> died = new HashSet<>();
    final Set<String> eliminated = new HashSet<>();
    final List<Respawn> respawns = new ArrayList<>();
    final ArrayDeque<String> toPlace = new ArrayDeque<>();
    private final Map<String, Integer> placeTries = new HashMap<>();
    private final List<Chat> chats = new ArrayList<>();
    private Vec3d humanOrigin = Vec3d.ZERO;

    /** The bot hunting the human right now (null when there is none). */
    private String hunter;
    private long nextHunterAt;
    private boolean warnedClose;
    private int bountiesClaimed;

    private Chapter3(ChapterManager.Run run, String humanName) {
        this.run = run;
        this.humanName = humanName;
    }

    // ================================================================== start

    static void register() {
        // somebody hit a bot: it hits back (and a hunter that asked for a duel takes that as a yes)
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            ChapterManager.Run r = ChapterManager.current();
            if (r == null || r.c3 == null) return true;
            if (entity instanceof ServerPlayerEntity victim && source.getAttacker() instanceof ServerPlayerEntity atk
                    && victim != atk) {
                r.c3.onHit(victim, atk);
            }
            return true;
        });
    }

    static void start(MinecraftServer server, ServerPlayerEntity player) {
        LifestealConfig cfg = LifestealConfig.get();
        ServerWorld world = Compat.world(player);
        String me = player.getGameProfile().name();

        List<String> pool = new ArrayList<>();
        for (String n : TeamRoster.NAMES) {
            if (n.equalsIgnoreCase(me) || ChapterManager.isOnline(server, n)) continue;
            pool.add(n);
        }
        Collections.shuffle(pool, new Random());
        while (pool.size() > cfg.chapter3MaxBots) pool.remove(pool.size() - 1);
        if (pool.size() < 3) {
            ChapterManager.tell(player, "Not enough roster players left to spawn (need at least 3).", Formatting.RED);
            return;
        }

        ChapterManager.Run r = new ChapterManager.Run(player.getUuid(), world, 3);
        Chapter3 c3 = new Chapter3(r, me);
        r.c3 = c3;
        c3.humanOrigin = Compat.pos(player);
        c3.roster.addAll(pool);
        c3.toPlace.addAll(pool);

        ChapterManager.begin(server, r);
        player.sendMessage(Text.literal("Chapter 3: The Bounty Hunters. " + pool.size()
                + " players are spreading out around you...").formatted(Formatting.GOLD), false);
    }

    // ================================================================== placing bots (start and respawns)

    private Vec3d center(MinecraftServer server) {
        ServerPlayerEntity h = server.getPlayerManager().getPlayer(run.owner);
        if (h != null && Compat.world(h) == run.world) return Compat.pos(h);
        return humanOrigin;
    }

    /** One bot per tick gets a spot somewhere around you (a few tries each, so the server doesn't stall on chunk loads). */
    private void place(MinecraftServer server) {
        String name = toPlace.peek();
        if (name == null) return;
        LifestealConfig cfg = LifestealConfig.get();
        Vec3d c = center(server);
        boolean last = placeTries.merge(name, 1, Integer::sum) > 6;
        for (int attempt = 0; attempt < 2; attempt++) {
            double a = rnd.nextDouble() * Math.PI * 2;
            double rad = last ? 20 + rnd.nextInt(15)
                    : cfg.chapter3MinRadius + rnd.nextDouble() * (cfg.chapter3MaxRadius - cfg.chapter3MinRadius);
            int bx = (int) Math.floor(c.x + Math.cos(a) * rad);
            int bz = (int) Math.floor(c.z + Math.sin(a) * rad);
            int by = ChapterManager.groundY(run.world, bx, bz);
            if (by == ChapterManager.INVALID) continue;
            spawnAt(server, name, bx + 0.5, by, bz + 0.5);
            return;
        }
        if (last) { // nothing found after several tries: put them near you rather than never
            spawnAt(server, name, c.x + 22, c.y, c.z + 22);
        }
    }

    private void spawnAt(MinecraftServer server, String name, double x, double y, double z) {
        toPlace.poll();
        placeTries.remove(name);
        ChapterManager.spawnSlot(server, run, new ChapterManager.Slot(name, x, y, z, rnd.nextFloat() * 360f - 180f));
    }

    void onAllArrived(MinecraftServer server, ServerPlayerEntity owner, long tick) {
        LifestealConfig cfg = LifestealConfig.get();
        for (String n : roster) assignTarget(server, n);
        assignTarget(server, humanName);
        nextHunterAt = tick + cfg.chapter3FirstHunterTicks;
        ChapterManager.tell(owner, "Everyone has a bounty on somebody. Your target is shown at the bottom of your screen.",
                Formatting.GOLD);
        ChapterManager.tell(owner, "Kill your target for 2 hearts instead of 1 and take over their bounty. Somebody is also after YOU.",
                Formatting.GRAY);
    }

    // ================================================================== bounty targets

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    BotData data(String name) {
        return datas.computeIfAbsent(key(name), k -> {
            BotData d = new BotData();
            d.hearts = LifestealConfig.get().startingHearts;
            return d;
        });
    }

    String targetOf(String name) {
        return targets.get(key(name));
    }

    boolean isHuman(String name) {
        return name.equalsIgnoreCase(humanName);
    }

    private boolean isRosterBot(String name) {
        for (String n : roster) if (n.equalsIgnoreCase(name)) return true;
        return false;
    }

    private boolean isHunter(String name) {
        return hunter != null && hunter.equalsIgnoreCase(name);
    }

    private double distTo(MinecraftServer server, ServerPlayerEntity from, String name) {
        ServerPlayerEntity p = server.getPlayerManager().getPlayer(name);
        if (from == null || p == null) return Double.MAX_VALUE;
        return from.squaredDistanceTo(p);
    }

    /**
     * Give somebody a new bounty target. Bots pick one of the few bots nearest to them (so fights actually happen);
     * you get a random bot. Nobody except the one hunter has the human as a target.
     */
    String assignTarget(MinecraftServer server, String who) {
        boolean human = isHuman(who);
        List<String> cands = new ArrayList<>();
        for (String n : roster) {
            if (n.equalsIgnoreCase(who) || eliminated.contains(n) || !run.present.contains(n)) continue;
            if (human && isHunter(n)) continue; // your target is never the one hunting you
            cands.add(n);
        }
        if (cands.isEmpty()) {
            targets.remove(key(who));
            return null;
        }
        String pick;
        if (human) {
            pick = cands.get(rnd.nextInt(cands.size()));
        } else {
            final ServerPlayerEntity me = server.getPlayerManager().getPlayer(who);
            cands.sort(Comparator.comparingDouble((String n) -> distTo(server, me, n)));
            pick = cands.get(rnd.nextInt(Math.min(5, cands.size())));
        }
        targets.put(key(who), pick);
        return pick;
    }

    private boolean validTarget(String name, String forWho) {
        if (name == null || name.equalsIgnoreCase(forWho) || eliminated.contains(name)) return false;
        if (isHuman(name)) return false;
        if (isHuman(forWho) && isHunter(name)) return false;
        return isRosterBot(name);
    }

    /** Make one bot hunt you. Prefers a bot that is a fair walk away so it doesn't just appear next to you. */
    private void pickHunter(MinecraftServer server, ServerPlayerEntity owner, long tick) {
        String myTarget = targetOf(humanName);
        List<String> far = new ArrayList<>();
        List<String> any = new ArrayList<>();
        for (String n : run.present) {
            if (!isRosterBot(n) || eliminated.contains(n) || n.equalsIgnoreCase(myTarget)) continue;
            any.add(n);
            ServerPlayerEntity b = server.getPlayerManager().getPlayer(n);
            if (b != null && Compat.world(b) == run.world) {
                double d = b.distanceTo(owner);
                if (d >= 40 && d <= 220) far.add(n);
            }
        }
        List<String> from = far.isEmpty() ? any : far;
        if (from.isEmpty()) return;
        hunter = from.get(rnd.nextInt(from.size()));
        targets.put(key(hunter), humanName);
        BotData d = data(hunter);
        d.plan = Plan.HUNT;
        d.decided = false;
        d.duelOffered = false;
        warnedClose = false;
    }

    private void endHunt(MinecraftServer server, long tick, double delayFactor) {
        String old = hunter;
        hunter = null;
        warnedClose = false;
        nextHunterAt = tick + (long) (LifestealConfig.get().chapter3NewHunterTicks * delayFactor);
        if (old != null) {
            data(old).plan = Plan.HUNT;
            String t = targetOf(old);
            if (t != null && isHuman(t)) assignTarget(server, old); // it hunts somebody else now
        }
    }

    // ================================================================== tick

    void tick(MinecraftServer server, ServerPlayerEntity owner, long tick) {
        place(server);
        if (tick % 5 == 0) processRespawns(tick);
        processChats(server, tick);
        if (run.phase != ChapterManager.Phase.WAR) return;
        if (tick % 5 == 0) hunterLogic(server, owner, tick);
        if (tick % 10 == 0) hud(server, owner);
    }

    private void processRespawns(long tick) {
        for (Iterator<Respawn> it = respawns.iterator(); it.hasNext(); ) {
            Respawn rs = it.next();
            if (tick < rs.at()) continue;
            it.remove();
            if (!eliminated.contains(rs.name())) toPlace.add(rs.name());
        }
    }

    private void processChats(MinecraftServer server, long tick) {
        for (Iterator<Chat> it = chats.iterator(); it.hasNext(); ) {
            Chat c = it.next();
            if (tick < c.at()) continue;
            it.remove();
            ChapterManager.say(server, c.name(), c.text());
        }
    }

    // ================================================================== the bottom-of-the-screen bounty display

    private void hud(MinecraftServer server, ServerPlayerEntity owner) {
        if (!owner.isAlive() || owner.isSpectator()) return;
        String t = targetOf(humanName);
        if (t == null) return;
        MutableText out = Text.literal("BOUNTY  ").formatted(Formatting.RED, Formatting.BOLD)
                .append(Text.literal(t).formatted(Formatting.WHITE, Formatting.BOLD));
        ServerPlayerEntity tp = server.getPlayerManager().getPlayer(t);
        if (tp == null || Compat.world(tp) != Compat.world(owner)) {
            out.append(Text.literal("  respawning...").formatted(Formatting.GRAY));
        } else {
            int blocks = (int) Math.round(owner.distanceTo(tp));
            double yawToTarget = BountyLogic.yawTo(owner.getX(), owner.getZ(), tp.getX(), tp.getZ());
            String arrow = BountyLogic.arrow(yawToTarget - owner.getYaw());
            out.append(Text.literal("  " + blocks + " blocks " + arrow).formatted(Formatting.YELLOW));
        }
        out.append(Text.literal("   +2 hearts").formatted(Formatting.GOLD));
        owner.sendMessage(out, true);
    }

    // ================================================================== the bot that hunts you

    private static final String[] DUEL_LINES = {
            "{p}, I've got a bounty on you. Fair 1v1? Walk up to me or hit me to accept.",
            "Hey {p}. Your head is worth hearts. Want to settle it 1v1?",
            "{p}! Duel me. No tricks, just us. Hit me if you're in."
    };
    private static final String[] DUEL_GO_LINES = {"Alright, let's go. 1v1.", "Good. Let's do this.", "Here we go!"};
    private static final String[] DUEL_LATE_LINES = {"No answer? I'll take that as a yes.", "Too slow. Here I come."};
    private static final String[] DUEL_RUN_LINES = {"Running? Fine, I'll find you.", "Coward. I'm coming anyway."};
    private static final String[] AMBUSH_LINES = {"Nothing personal, {p}.", "Found you, {p}!", "Your head is worth hearts, {p}."};
    private static final String[] GIVE_UP_LINES = {
            "You know what, {p}? Not worth it. I'm out.",
            "Nope. I'm not fighting you. Good luck.",
            "That bounty isn't worth dying for... gg.",
            "I just saw your gear. I'm going home."
    };

    private String line(String[] pool, String me) {
        return pool[rnd.nextInt(pool.length)].replace("{p}", me);
    }

    private void hunterLogic(MinecraftServer server, ServerPlayerEntity owner, long tick) {
        if (hunter == null) {
            if (tick >= nextHunterAt && owner.isAlive() && run.present.size() >= 2) pickHunter(server, owner, tick);
            return;
        }
        ServerPlayerEntity hb = server.getPlayerManager().getPlayer(hunter);
        if (hb == null || !run.present.contains(hunter) || Compat.world(hb) != Compat.world(owner)) return; // respawning
        BotData d = data(hunter);
        double dist = hb.distanceTo(owner);

        if (!warnedClose && dist < 45) {
            warnedClose = true;
            ChapterManager.tell(owner, "Somebody is hunting you, and they're close.", Formatting.RED);
        }

        switch (d.plan) {
            case HUNT -> {
                if (!d.decided && dist <= 12 && owner.isAlive()) decide(server, owner, hb, d, tick);
            }
            case DUEL_WAIT -> {
                boolean hit = d.revenge != null && d.revenge.equalsIgnoreCase(humanName) && tick < d.revengeUntil;
                if (dist <= 3.2 || hit) {
                    d.plan = Plan.DUEL_FIGHT;
                    ChapterManager.say(server, hunter, line(DUEL_GO_LINES, humanName));
                } else if (dist > 32) {
                    d.plan = Plan.AMBUSH;
                    ChapterManager.say(server, hunter, line(DUEL_RUN_LINES, humanName));
                } else if (tick >= d.planUntil) {
                    d.plan = Plan.AMBUSH;
                    ChapterManager.say(server, hunter, line(DUEL_LATE_LINES, humanName));
                }
            }
            default -> { }
        }
    }

    private void decide(MinecraftServer server, ServerPlayerEntity owner, ServerPlayerEntity hb, BotData d, long tick) {
        d.decided = true;
        int skill = LifestealState.get(server).skillOf(hunter);
        BountyLogic.Decision choice = BountyLogic.decide(rnd, skill, d.hearts, HeartManager.getHearts(owner), !d.duelOffered);
        switch (choice) {
            case GIVE_UP -> {
                ChapterManager.say(server, hunter, line(GIVE_UP_LINES, humanName));
                ChapterManager.tell(owner, hunter + " gave up on your bounty.", Formatting.GREEN);
                endHunt(server, tick, 1.0);
            }
            case DUEL -> {
                d.duelOffered = true;
                d.plan = Plan.DUEL_WAIT;
                d.planUntil = tick + 300; // 15 s to answer
                ChapterManager.say(server, hunter, line(DUEL_LINES, humanName));
            }
            default -> {
                d.plan = Plan.AMBUSH;
                if (rnd.nextInt(100) < 45) ChapterManager.say(server, hunter, line(AMBUSH_LINES, humanName));
            }
        }
    }

    /** True while this bot is the hunter standing still and waiting for your answer to its duel offer. */
    boolean waitingForDuel(String name) {
        return isHunter(name) && data(name).plan == Plan.DUEL_WAIT;
    }

    // ================================================================== what bots do (called from ChapterBotBrain)

    private boolean usable(ServerPlayerEntity bot, ServerPlayerEntity p) {
        return p != null && p != bot && p.isAlive() && !p.isSpectator() && !p.isCreative()
                && Compat.world(p) == Compat.world(bot);
    }

    /** The player this bot wants to be fighting right now, or null (then it just walks towards its bounty target). */
    ServerPlayerEntity foeOf(MinecraftServer server, ServerPlayerEntity bot, BotData d, long now) {
        String bn = bot.getGameProfile().name();

        // somebody just hit us: hit back
        if (d.revenge != null && now < d.revengeUntil) {
            ServerPlayerEntity p = server.getPlayerManager().getPlayer(d.revenge);
            if (usable(bot, p) && bot.squaredDistanceTo(p) < 24 * 24) return p;
        }

        // somebody hunting us who has caught up with us: defend
        for (Map.Entry<String, String> e : targets.entrySet()) {
            if (!e.getValue().equalsIgnoreCase(bn)) continue;
            ServerPlayerEntity p = server.getPlayerManager().getPlayer(e.getKey().equals(key(humanName)) ? humanName : realName(e.getKey()));
            if (usable(bot, p) && bot.squaredDistanceTo(p) <= 12 * 12) return p;
        }

        // our own bounty target
        String t = targetOf(bn);
        if (t == null) return null;
        ServerPlayerEntity tp = server.getPlayerManager().getPlayer(t);
        if (!usable(bot, tp)) return null;
        double dist = bot.distanceTo(tp);
        if (isHunter(bn)) {
            // the bot hunting you only fights when it has decided to
            if ((d.plan == Plan.AMBUSH || d.plan == Plan.DUEL_FIGHT) && dist <= 64) return tp;
            return null;
        }
        return dist <= 28 ? tp : null;
    }

    private String realName(String lower) {
        for (String n : roster) if (n.equalsIgnoreCase(lower)) return n;
        return lower;
    }

    /** Where a bot walks to: its bounty target (nothing while it is waiting for a duel answer). */
    Vec3d goalFor(MinecraftServer server, ServerPlayerEntity bot, BotData d) {
        String bn = bot.getGameProfile().name();
        if (waitingForDuel(bn)) return null;
        String t = targetOf(bn);
        if (t == null) return null;
        ServerPlayerEntity tp = server.getPlayerManager().getPlayer(t);
        if (!usable(bot, tp)) return null;
        return Compat.pos(tp);
    }

    void onHit(ServerPlayerEntity victim, ServerPlayerEntity attacker) {
        String vn = victim.getGameProfile().name();
        if (!isRosterBot(vn)) return;
        BotData d = data(vn);
        d.revenge = attacker.getGameProfile().name();
        d.revengeUntil = ChapterManager.now() + 300;
    }

    /** From the talk menu: this bot is angry at you for a while. */
    void provoke(String bot, String me) {
        if (!isRosterBot(bot)) return;
        BotData d = data(bot);
        d.revenge = me;
        d.revengeUntil = ChapterManager.now() + 900;
    }

    // ================================================================== bots joining, dying, leaving

    void onBotJoined(MinecraftServer server, String name) {
        ServerPlayerEntity bot = server.getPlayerManager().getPlayer(name);
        if (bot == null) return;
        BotData d = data(name);
        setMaxHearts(bot, d.hearts);
        bot.setHealth(bot.getMaxHealth());
        giveKit(server, bot, name);
        ChapterManager.startBrain(server, run, name);
        if (run.phase == ChapterManager.Phase.WAR && targetOf(name) == null) assignTarget(server, name);
    }

    private static void setMaxHearts(ServerPlayerEntity bot, int hearts) {
        EntityAttributeInstance attr = bot.getAttributeInstance(EntityAttributes.MAX_HEALTH);
        if (attr != null) attr.setBaseValue(Math.max(1, hearts) * 2.0);
    }

    /** Gear by skill level, like Chapter 2 (diamond for the best, stone sword and chainmail for the weakest). */
    private void giveKit(MinecraftServer server, ServerPlayerEntity bot, String name) {
        int roll = LifestealState.get(server).skillOf(name) + rnd.nextInt(3) - 1;
        Item sword, helm, chest, legs, boots;
        if (roll >= 9) {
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

    /** A bot (or you) just died. Hearts and bounties move, chat reacts, and bots get queued to respawn. */
    void onDeath(MinecraftServer server, ServerPlayerEntity victim, ServerPlayerEntity killer) {
        LifestealConfig cfg = LifestealConfig.get();
        LifestealState state = LifestealState.get(server);
        long now = ChapterManager.now();
        String vn = victim.getGameProfile().name();
        String kn = killer == null ? null : killer.getGameProfile().name();
        boolean victimIsHuman = isHuman(vn);
        boolean victimBot = isRosterBot(vn);
        boolean killerIsHuman = kn != null && isHuman(kn);
        boolean killerBot = kn != null && isRosterBot(kn);
        if (!victimIsHuman && !victimBot) return; // somebody who isn't part of the story

        String killersTarget = kn == null ? null : targetOf(kn);
        boolean bounty = killersTarget != null && killersTarget.equalsIgnoreCase(vn);
        int base = Math.max(1, cfg.heartsGainedOnKill);

        // the victim loses a heart (bots here, you through the normal Lifesteal rules)
        boolean out = false;
        if (victimBot) {
            BotData vd = data(vn);
            vd.hearts--;
            vd.lastDeath = Compat.pos(victim);
            vd.revenge = null;
            died.add(vn);
            if (vd.hearts <= 0) {
                eliminated.add(vn);
                out = true;
            }
        }

        // the killer is paid
        if (killerBot) {
            BotData kd = data(kn);
            int gain = bounty ? base * 2 : base;
            int before = kd.hearts;
            kd.hearts = Math.min(cfg.maxHearts, kd.hearts + gain);
            if (kd.hearts != before) {
                setMaxHearts(killer, kd.hearts);
                killer.setHealth(Math.min(killer.getMaxHealth(), killer.getHealth() + (kd.hearts - before) * 2.0f));
            }
        } else if (killerIsHuman && bounty) {
            // the normal Lifesteal rules already give the usual heart(s); the bounty doubles it
            for (int i = 0; i < base; i++) bonusHeart(killer);
        }
        if (kn != null) {
            Relations.add(state, vn, kn, -45);
            if (bounty) bountiesClaimed++;
        }

        // the killer takes over the victim's own bounty
        String inherited = null;
        if (bounty) {
            String vt = targetOf(vn);
            if (validTarget(vt, kn)) {
                targets.put(key(kn), vt);
                inherited = vt;
            } else {
                inherited = assignTarget(server, kn);
            }
        }

        // everybody else who was after the victim needs a new target (you dying doesn't change who hunts you)
        for (Map.Entry<String, String> e : new ArrayList<>(targets.entrySet())) {
            if (!victimBot || !e.getValue().equalsIgnoreCase(vn)) continue;
            if (kn != null && e.getKey().equals(key(kn)) && bounty) continue; // already handled above
            String who = e.getKey().equals(key(humanName)) ? humanName : realName(e.getKey());
            String fresh = assignTarget(server, who);
            if (isHuman(who)) {
                ServerPlayerEntity h = server.getPlayerManager().getPlayer(run.owner);
                if (h != null && !killerIsHuman) {
                    ChapterManager.tell(h, "Your bounty " + vn + " was taken out" + (kn == null ? "" : " by " + kn)
                            + "." + (fresh == null ? "" : " New bounty: " + fresh + "."), Formatting.YELLOW);
                }
            }
        }

        // the hunter's story ends when it dies or when it kills you
        if (victimBot && isHunter(vn)) {
            ServerPlayerEntity h = server.getPlayerManager().getPlayer(run.owner);
            if (h != null && killerIsHuman) ChapterManager.tell(h, "The bounty hunter after you is down. Another one will come.", Formatting.GREEN);
            endHunt(server, now, 1.0);
        } else if (victimIsHuman && killerBot && isHunter(kn)) {
            endHunt(server, now, 0.7);
        }

        // messages
        if (bounty && kn != null) {
            int shown = base * 2;
            server.getPlayerManager().broadcast(Text.literal("[BOUNTY] " + kn + " claimed the bounty on " + vn
                    + " (+" + shown + " hearts)").formatted(Formatting.GOLD), false);
            if (killerIsHuman) {
                ServerPlayerEntity h = server.getPlayerManager().getPlayer(run.owner);
                if (h != null) {
                    ChapterManager.tell(h, "Bounty claimed! You got " + shown + " hearts."
                            + (inherited == null ? "" : " Your new bounty is " + inherited + "."), Formatting.GOLD);
                }
            }
        }
        if (out) {
            server.getPlayerManager().broadcast(Text.literal("[BOUNTY] " + vn + " is out of hearts and has been eliminated!")
                    .formatted(Formatting.DARK_RED), false);
        }

        react(vn, kn, now);
    }

    private void bonusHeart(ServerPlayerEntity human) {
        LifestealConfig cfg = LifestealConfig.get();
        int cur = HeartManager.getHearts(human);
        if (cur < cfg.maxHearts) {
            HeartManager.setHearts(human, cur + 1);
            human.setHealth(Math.min(human.getMaxHealth(), human.getHealth() + 2.0f));
        } else if (cfg.giveHeartItemWhenKillerAtMax) {
            human.giveItemStack(new ItemStack(ModItems.HEART));
        }
    }

    /** Called when a bot has disconnected. Deaths turn into respawns (or elimination); anything else is final. */
    void onBotGone(MinecraftServer server, String name) {
        if (!died.remove(name)) return;
        if (eliminated.contains(name) || data(name).hearts <= 0) {
            eliminated.add(name);
            roster.removeIf(n -> n.equalsIgnoreCase(name));
            targets.remove(key(name));
            return;
        }
        respawns.add(new Respawn(name, ChapterManager.now() + LifestealConfig.get().chapter3RespawnTicks));
    }

    // ================================================================== chat

    /** A few other bots react to a death in chat after a moment. */
    private void react(String victim, String killer, long now) {
        if (!LifestealConfig.get().chapter3ChatReactions) return;
        List<String> speakers = new ArrayList<>(run.present);
        speakers.removeIf(n -> n.equalsIgnoreCase(victim));
        Collections.shuffle(speakers, rnd);
        int n = Math.min(speakers.size(), 1 + rnd.nextInt(4));
        long at = now + 10 + rnd.nextInt(30);
        for (int i = 0; i < n; i++) {
            at += 4 + rnd.nextInt(40);
            chats.add(new Chat(speakers.get(i), BountyLogic.reaction(rnd, victim, killer), at));
        }
    }

    // ================================================================== misc

    /** Talk menu line: what this bot is up to, without giving away who is hunting you. */
    String describe(String bot) {
        String t = targetOf(bot);
        if (t == null) return "Looking for a bounty";
        return "Hunting " + (isHuman(t) ? "somebody" : t);
    }

    List<String> statusLines(MinecraftServer server) {
        List<String> out = new ArrayList<>();
        out.add("Your bounty: " + (targetOf(humanName) == null ? "none" : targetOf(humanName)));
        out.add("Hunter after you: " + (hunter == null ? "none" : hunter + " (" + data(hunter).plan + ")"));
        out.add("Bots alive: " + run.present.size() + ", respawning: " + respawns.size() + ", eliminated: " + eliminated.size());
        out.add("Bounties claimed: " + bountiesClaimed);
        Map<String, Integer> hearts = new LinkedHashMap<>();
        for (String n : roster) hearts.put(n, data(n).hearts);
        List<Map.Entry<String, Integer>> all = new ArrayList<>(hearts.entrySet());
        all.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        StringBuilder sb = new StringBuilder("Most hearts: ");
        for (int i = 0; i < Math.min(5, all.size()); i++) {
            if (i > 0) sb.append(", ");
            sb.append(all.get(i).getKey()).append(" ").append(all.get(i).getValue());
        }
        out.add(sb.toString());
        return out;
    }
}
