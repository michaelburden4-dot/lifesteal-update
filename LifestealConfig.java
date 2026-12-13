package com.lifesteal;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;

/** Config file: config/lifesteal.json (created on first launch, reload with /lifesteal admin reload). */
public class LifestealConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static LifestealConfig instance = new LifestealConfig();

    /** Hearts every new player starts with. */
    public int startingHearts = 10;
    /** Upper cap on hearts a player can hold. */
    public int maxHearts = 20;
    /** Hearts lost per death. */
    public int heartsLostOnDeath = 1;
    /** Hearts the killer steals when they kill another player. */
    public int heartsGainedOnKill = 1;
    /** If false, you only lose a heart when another player kills you (not for fall damage, lava, mobs...). */
    public boolean loseHeartOnNonPvpDeath = true;
    /** If the killer is already at maxHearts they get a Heart item instead. */
    public boolean giveHeartItemWhenKillerAtMax = true;
    /** What happens at 0 hearts: "SPECTATOR" or "BAN". */
    public String eliminationAction = "SPECTATOR";
    /** Hearts a player comes back with after being revived. */
    public int reviveHearts = 5;
    /** Minimum hearts you must keep when using /lifesteal withdraw. */
    public int withdrawMinHearts = 1;

    /** PvP bots (need Fabric Carpet): armor/sword tier "IRON", "DIAMOND", "NETHERITE" or "NONE". */
    public String botKit = "NETHERITE";
    /** Bots get Sharpness V / Protection IV gear and a Totem of Undying in the offhand. */
    public boolean botEnchanted = true;
    /** Bots attack the nearest non-team player within this many blocks. */
    public double botAggroRange = 32;
    /** Max bots at once. */
    public int maxBots = 10;
    /** If true, killing a bot steals a heart like killing a player. */
    public boolean botKillsGiveHearts = true;

    // ---- Chapters (need Fabric Carpet, same as bots) ----
    /** Chapter 1: most bots that can be spawned at once (the whole roster is ~66). */
    public int chapterMaxBots = 80;
    /** Chapter 1: how many bots are spawned per server tick (lower = less lag spike). */
    public int chapterSpawnPerTick = 3;
    /** Chapter 1: ticks between everyone arriving and the centre player saying "We are lifesteal" (400 = 20s). */
    public int chapterSpeechDelayTicks = 400;
    /** Chapter 1: who stands in the middle of the circle (falls back to the best-skilled bot if not available). */
    public String chapterLeader = "Mapicc";
    /** Chapter 1: bots try to stay between these distances (blocks) of their teammates. */
    public double chapterTeamMinDist = 10;
    public double chapterTeamMaxDist = 50;
    /** Chapter 1: after "We are lifesteal" every team sprints this far (blocks, roughly) away from the spawn circle. 0 = off. */
    public double chapterRunDist = 250;
    /** Chapter 1: give up on the run after this many ticks (3000 = 2.5 min), e.g. if a team is stuck behind an ocean. */
    public int chapterRunTimeoutTicks = 3000;
    /** Chapter 1: if true your teammates also keep within chapterTeamMaxDist of YOU (so they come back to you); if false they only stay with each other. */
    public boolean chapterTeamFollowsYou = true;

    /** Chapter 1: bots chat now and then, answer each other and answer you. */
    public boolean chapterBotChat = true;
    /** Chapter 1: ticks between small-talk messages (20 ticks = 1 s; the real gap is this plus up to twice this). */
    public int chapterBotChatMinTicks = 600;
    /** Chapter 1: bots sometimes say goodbye, leave the game and join back later (keeping their gear and progress). */
    public boolean chapterBotChurn = true;
    /** Chapter 1: roughly how often (ticks) somebody leaves. */
    public int chapterChurnMinTicks = 2400;
    /** Chapter 1: how long a bot stays away (ticks). */
    public int chapterChurnAwayMinTicks = 600;
    public int chapterChurnAwayMaxTicks = 3600;

    // ---- Chapter 2: The First Wars ----
    /** Chapter 2: most bots spawned (each one is a real fake player, so this is heavy). */
    public int chapter2MaxBots = 40;
    /** Chapter 2: other teams' bases are placed between these distances (blocks) from you. */
    public int chapter2MinRadius = 120;
    public int chapter2MaxRadius = 320;
    /** Chapter 2: ticks after everyone arrived until the first war (1200 = 60s). */
    public int chapter2FirstWarTicks = 1200;
    /** Chapter 2: average ticks between new war declarations. */
    public int chapter2WarIntervalTicks = 2400;
    /** Chapter 2: how long one war lasts (3600 = 3 min). */
    public int chapter2WarDurationTicks = 3600;
    /** Chapter 2: most wars running at the same time. */
    public int chapter2MaxWars = 3;
    /** Chapter 2: ticks between the steps of the rival team's anger (2400 = 2 min per step). */
    public int chapter2RivalStageTicks = 2400;
    /** Chapter 2: ticks before a dead bot respawns at its base (100 = 5s). */
    public int chapter2RespawnTicks = 100;
    /** Chapter 2: bots notice and attack enemies within this many blocks. */
    public double chapter2AggroRange = 24;

    // ---- Chapter 3: The Bounty Hunters ----
    /** Chapter 3: most bots spawned (each one is a real fake player). */
    public int chapter3MaxBots = 24;
    /** Chapter 3: bots are placed (and respawn) between these distances (blocks) from you. */
    public int chapter3MinRadius = 40;
    public int chapter3MaxRadius = 160;
    /** Chapter 3: ticks before a dead bot respawns (100 = 5 s). */
    public int chapter3RespawnTicks = 100;
    /** Chapter 3: ticks after everybody arrived until the first bot starts hunting you (600 = 30 s). */
    public int chapter3FirstHunterTicks = 600;
    /** Chapter 3: ticks until the next bot hunts you after the last hunter died, gave up or got you (1800 = 90 s). */
    public int chapter3NewHunterTicks = 1800;
    /** Chapter 3: other bots react in chat when somebody dies (lol, LMAO, rip, ggs...). */
    public boolean chapter3ChatReactions = true;

    public static LifestealConfig get() {
        return instance;
    }

    public boolean banOnElimination() {
        return "BAN".equalsIgnoreCase(eliminationAction);
    }

    private static Path path() {
        return FabricLoader.getInstance().getConfigDir().resolve("lifesteal.json");
    }

    public static void load() {
        Path p = path();
        if (Files.exists(p)) {
            try (Reader r = Files.newBufferedReader(p)) {
                LifestealConfig loaded = GSON.fromJson(r, LifestealConfig.class);
                if (loaded != null) instance = loaded;
            } catch (Exception e) {
                Lifesteal.LOGGER.error("Could not read lifesteal.json, using defaults", e);
            }
        }
        instance.sanitize();
        save(); // writes defaults / adds any new fields
    }

    private void sanitize() {
        maxHearts = Math.max(1, maxHearts);
        startingHearts = Math.max(1, Math.min(startingHearts, maxHearts));
        heartsLostOnDeath = Math.max(0, heartsLostOnDeath);
        heartsGainedOnKill = Math.max(0, heartsGainedOnKill);
        reviveHearts = Math.max(1, Math.min(reviveHearts, maxHearts));
        withdrawMinHearts = Math.max(1, withdrawMinHearts);
        botAggroRange = Math.max(4, botAggroRange);
        maxBots = Math.max(1, maxBots);
        chapterMaxBots = Math.max(5, chapterMaxBots);
        chapterSpawnPerTick = Math.max(1, chapterSpawnPerTick);
        chapterSpeechDelayTicks = Math.max(20, chapterSpeechDelayTicks);
        if (chapterLeader == null) chapterLeader = "Mapicc";
        chapterTeamMinDist = Math.max(3, chapterTeamMinDist);
        chapterTeamMaxDist = Math.max(chapterTeamMinDist + 10, chapterTeamMaxDist);
        chapterRunDist = Math.max(0, chapterRunDist);
        chapterBotChatMinTicks = Math.max(100, chapterBotChatMinTicks);
        chapterChurnMinTicks = Math.max(200, chapterChurnMinTicks);
        chapterChurnAwayMinTicks = Math.max(100, chapterChurnAwayMinTicks);
        chapterChurnAwayMaxTicks = Math.max(chapterChurnAwayMinTicks + 100, chapterChurnAwayMaxTicks);
        chapterRunTimeoutTicks = Math.max(200, chapterRunTimeoutTicks);
        chapter2MaxBots = Math.max(5, chapter2MaxBots);
        chapter2MinRadius = Math.max(40, chapter2MinRadius);
        chapter2MaxRadius = Math.max(chapter2MinRadius + 20, chapter2MaxRadius);
        chapter2FirstWarTicks = Math.max(100, chapter2FirstWarTicks);
        chapter2WarIntervalTicks = Math.max(200, chapter2WarIntervalTicks);
        chapter2WarDurationTicks = Math.max(400, chapter2WarDurationTicks);
        chapter2MaxWars = Math.max(1, chapter2MaxWars);
        chapter2RivalStageTicks = Math.max(200, chapter2RivalStageTicks);
        chapter2RespawnTicks = Math.max(20, chapter2RespawnTicks);
        chapter2AggroRange = Math.max(8, chapter2AggroRange);
        chapter3MaxBots = Math.max(3, chapter3MaxBots);
        chapter3MinRadius = Math.max(15, chapter3MinRadius);
        chapter3MaxRadius = Math.max(chapter3MinRadius + 20, chapter3MaxRadius);
        chapter3RespawnTicks = Math.max(20, chapter3RespawnTicks);
        chapter3FirstHunterTicks = Math.max(100, chapter3FirstHunterTicks);
        chapter3NewHunterTicks = Math.max(100, chapter3NewHunterTicks);
        if (botKit == null) botKit = "NONE";
        if (eliminationAction == null) eliminationAction = "SPECTATOR";
    }

    public static void save() {
        try {
            Files.createDirectories(path().getParent());
            try (Writer w = Files.newBufferedWriter(path())) {
                GSON.toJson(instance, w);
            }
        } catch (IOException e) {
            Lifesteal.LOGGER.error("Could not write lifesteal.json", e);
        }
    }
}
