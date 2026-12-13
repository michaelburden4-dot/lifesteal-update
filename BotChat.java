package com.lifesteal;

import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * Chapter bots chatting. Every so often one bot says something about what it is doing; other bots (mostly its
 * teammates) answer it, sometimes a third joins in. They also answer the player when you write in chat, and say
 * goodbye / "back" when BotChurn takes them out of the game and brings them back.
 */
final class BotChat {
    private BotChat() {}

    private record Line(String text, String[] replies) {}

    /** A message waiting for its turn to be sent. */
    private record Pending(String name, String text, long at, int depth, String[] replies) {}

    private static Line L(String text, String... replies) {
        return new Line(text, replies);
    }

    private static final Random RNG = new Random();

    // ---------------------------------------------------------------- what bots say
    private static final Line[] WOOD = {
            L("need more wood", "same lol", "there's a forest right behind me", "i have a stack if you need it"),
            L("chopping trees rn", "nice", "get an axe it's way faster", "oak or birch?"),
            L("these trees go on forever", "fr", "good, free wood", "lol"),
            L("wood first, everything else later", "facts", "that's the only way", "yep"),
            L("need planks for a pickaxe", "just punch a tree lol", "same", "ez")};
    private static final Line[] STONE = {
            L("getting cobble for a furnace", "smart", "dont forget the stone pick first", "need 8 right?"),
            L("pickaxe go brrr", "lmao", "stone pick is such an upgrade", "gg"),
            L("stone tools are so much better", "100%", "fr", "wood pick is so slow")};
    private static final Line[] IRON = {
            L("looking for a cave with iron", "caves are scary", "careful of lava", "good luck lol"),
            L("anyone seen iron?", "found some earlier, a bit east", "nope, none here", "check the caves"),
            L("smelting iron rn", "nice", "need fuel?", "so slow lol"),
            L("iron pick when", "soon", "same, almost there", "lets gooo")};
    private static final Line[] DIAMOND = {
            L("diamonds when", "ive got none yet", "i heard y -58", "lucky if you find one"),
            L("i need diamonds so bad", "same", "dig... oh wait we dont dig down", "go find a cave"),
            L("any diamonds yet?", "nope", "not yet", "dont talk to me about diamonds"),
            L("found diamonds!!", "WHAT", "no way", "share!!", "gg")};
    private static final Line[] LAPIS = {
            L("anyone seen lapis", "its always deep", "i saw some blue stuff in a cave", "nope"),
            L("need lapis for enchanting", "same", "ooh enchanting time", "good plan")};
    private static final Line[] ENCHANT = {
            L("just enchanted my sword", "sharpness??", "ooh nice", "i want that too"),
            L("enchanting table is so worth it", "100%", "how many diamonds?", "2 diamonds i think"),
            L("my gear is enchanted now", "gg", "nice one", "show off lol")};
    private static final Line[] GENERAL = {
            L("this world is huge", "right?", "i keep getting lost", "fr"),
            L("ok where is everyone", "i'm with my team", "no idea lol", "behind you"),
            L("we are lifesteal", "WE ARE LIFESTEAL", "always", "lol yes"),
            L("dont die guys", "no promises", "lol", "ill try"),
            L("is it day or night rn", "day i think", "night soon", "dont look at me"),
            L("honestly this is fun", "yeah its great", "agreed", "same"),
            L("who else is just vibing", "me", "meee", "always"),
            L("wait what was that sound", "creeper??", "probably nothing", "i heard it too"),
            L("im starving", "kill a cow", "same", "i have bread, not sharing"),
            L("any food?", "nope", "go hunt something", "i ate my last carrot")};

    private static final String[] GENERIC_REPLIES = {
            "lol", "fr", "true", "same", "yeah", "no way", "haha", "facts", "nice", "bruh", "ok", "w", "gg", "lmao",
            "i was thinking the same thing", "wait really?", "ya"};
    private static final String[] HELLO = {"hey", "hey!", "yo", "sup", "hello", "heyy", "wsg"};
    private static final String[] QUESTION = {
            "idk lol", "maybe?", "good question", "not sure tbh", "probably", "no clue", "i think so", "ask someone else lol"};
    private static final String[] BYE = {
            "gtg", "brb", "be right back", "gotta eat, brb", "my wifi is dying", "lag, brb", "mom is calling me", "afk for a sec",
            "one sec brb", "bathroom brb"};
    private static final String[] BACK = {
            "back", "im back", "ok im back", "sorry, back now", "what did i miss", "back lol", "back!!", "wb me"};

    // ---------------------------------------------------------------- state
    private static ChapterManager.Run lastRun;
    private static long nextAmbient;
    private static final List<Pending> PENDING = new ArrayList<>();
    private static final Map<String, Long> LAST_SPOKE = new HashMap<>();

    static void register() {
        // the player talks: a bot (one named in the message, else one of their teammates / any bot) may answer
        ServerMessageEvents.CHAT_MESSAGE.register((message, sender, params) ->
                onHumanChat(sender, message.getContent().getString()));
    }

    // ---------------------------------------------------------------- ticking

    static void tick(MinecraftServer server, ChapterManager.Run r, long now) {
        LifestealConfig cfg = LifestealConfig.get();
        if (r != lastRun) {
            lastRun = r;
            PENDING.clear();
            LAST_SPOKE.clear();
            nextAmbient = now + cfg.chapterBotChatMinTicks;
        }
        if (!cfg.chapterBotChat) return;

        for (Iterator<Pending> it = PENDING.iterator(); it.hasNext(); ) {
            Pending p = it.next();
            if (now < p.at) continue;
            it.remove();
            if (server.getPlayerManager().getPlayer(p.name) == null) continue;
            speak(server, r, p.name, p.text, now);
            followUp(server, r, p.name, p.replies, p.depth, now);
        }

        // something is going on in chat: don't start a new topic
        if (now < nextAmbient || !PENDING.isEmpty()) return;
        nextAmbient = now + cfg.chapterBotChatMinTicks + RNG.nextInt(Math.max(1, cfg.chapterBotChatMinTicks * 2));

        List<String> names = new ArrayList<>();
        for (ChapterBotBrain b : r.brains.values()) names.add(b.name);
        if (names.isEmpty()) return;
        String who = names.get(RNG.nextInt(names.size()));
        ChapterBotBrain brain = r.brains.get(who.toLowerCase(Locale.ROOT));
        if (server.getPlayerManager().getPlayer(who) == null || cooling(who, now, 600)) return;

        Line line = pick(topicLines(brain == null ? "general" : brain.topic()));
        speak(server, r, who, line.text(), now);
        followUp(server, r, who, line.replies(), 0, now);
    }

    private static Line[] topicLines(String topic) {
        Line[] lines = switch (topic) {
            case "wood" -> WOOD;
            case "stone" -> STONE;
            case "iron" -> IRON;
            case "diamond" -> DIAMOND;
            case "lapis" -> LAPIS;
            case "enchant" -> ENCHANT;
            default -> GENERAL;
        };
        return RNG.nextInt(100) < 25 ? GENERAL : lines; // sometimes just small talk
    }

    private static Line pick(Line[] lines) {
        return lines[RNG.nextInt(lines.length)];
    }

    private static void speak(MinecraftServer server, ChapterManager.Run r, String name, String text, long now) {
        ChapterManager.say(server, name, text);
        LAST_SPOKE.put(name.toLowerCase(Locale.ROOT), now);
    }

    private static boolean cooling(String name, long now, long ticks) {
        Long last = LAST_SPOKE.get(name.toLowerCase(Locale.ROOT));
        return last != null && now - last < ticks;
    }

    /** After a bot spoke: maybe another bot (usually a teammate) answers, maybe a third one joins in. */
    private static void followUp(MinecraftServer server, ChapterManager.Run r, String speaker, String[] replies,
                                 int depth, long now) {
        if (depth >= 3) return;
        int chance = depth == 0 ? 65 : depth == 1 ? 35 : 15;
        if (RNG.nextInt(100) >= chance) return;
        String who = responder(server, r, speaker, now);
        if (who == null) return;
        String[] pool = depth == 0 && replies != null && replies.length > 0 && RNG.nextInt(100) < 80 ? replies : GENERIC_REPLIES;
        String text = pool[RNG.nextInt(pool.length)];
        if (RNG.nextInt(100) < 25) text = speaker + " " + text; // sometimes answers by name
        PENDING.add(new Pending(who, text, now + 40 + RNG.nextInt(100), depth + 1, GENERIC_REPLIES));
    }

    /** A bot that isn't the speaker, preferably in the same team, that has not talked for a while. */
    private static String responder(MinecraftServer server, ChapterManager.Run r, String speaker, long now) {
        int g = r.groupOf.getOrDefault(speaker.toLowerCase(Locale.ROOT), -1);
        List<String> mates = new ArrayList<>();
        List<String> others = new ArrayList<>();
        for (String n : r.present) {
            if (n.equalsIgnoreCase(speaker) || cooling(n, now, 200)) continue;
            if (server.getPlayerManager().getPlayer(n) == null) continue;
            (r.groupOf.getOrDefault(n.toLowerCase(Locale.ROOT), -2) == g ? mates : others).add(n);
        }
        List<String> from = !mates.isEmpty() && (others.isEmpty() || RNG.nextInt(100) < 70) ? mates : others;
        return from.isEmpty() ? null : from.get(RNG.nextInt(from.size()));
    }

    // ---------------------------------------------------------------- the player talks

    private static void onHumanChat(ServerPlayerEntity sender, String text) {
        ChapterManager.Run r = ChapterManager.current();
        LifestealConfig cfg = LifestealConfig.get();
        if (r == null || !cfg.chapterBotChat || !r.owner.equals(sender.getUuid()) || r.present.isEmpty()) return;
        if (r != lastRun) { // first chat message of this run
            lastRun = r;
            PENDING.clear();
            LAST_SPOKE.clear();
            nextAmbient = ChapterManager.now() + cfg.chapterBotChatMinTicks;
        }
        long now = ChapterManager.now();
        String low = text.toLowerCase(Locale.ROOT);

        String who = null;
        for (String n : r.present) {
            if (low.contains(n.toLowerCase(Locale.ROOT))) { who = n; break; }
        }
        if (who == null) {
            if (RNG.nextInt(100) >= 60) return; // not everybody answers everything
            List<String> mates = new ArrayList<>(r.groups.getOrDefault(r.humanGroup, List.of()));
            mates.retainAll(r.present);
            List<String> all = new ArrayList<>(r.present);
            List<String> from = !mates.isEmpty() && RNG.nextInt(100) < 60 ? mates : all;
            who = from.get(RNG.nextInt(from.size()));
        }

        String[] pool;
        if (low.matches(".*\\b(hi|hey|hello|yo|sup|hii|heyy)\\b.*")) pool = HELLO;
        else if (low.contains("?")) pool = QUESTION;
        else pool = GENERIC_REPLIES;
        PENDING.add(new Pending(who, pool[RNG.nextInt(pool.length)], now + 20 + RNG.nextInt(60), 1, GENERIC_REPLIES));
    }

    // ---------------------------------------------------------------- used by BotChurn

    static void goodbye(MinecraftServer server, ChapterManager.Run r, String name, long now) {
        if (!LifestealConfig.get().chapterBotChat) return;
        speak(server, r, name, BYE[RNG.nextInt(BYE.length)], now);
    }

    static void welcomeBack(String name, long now) {
        if (!LifestealConfig.get().chapterBotChat) return;
        PENDING.add(new Pending(name, BACK[RNG.nextInt(BACK.length)], now + 30 + RNG.nextInt(60), 1, GENERIC_REPLIES));
    }
}
