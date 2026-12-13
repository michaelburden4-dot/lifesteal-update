package com.lifesteal;

import com.lifesteal.net.TalkActionC2S;
import com.lifesteal.net.TalkStateS2C;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;

import java.util.Random;

/**
 * Talking to bots: crouch + right-click a player to open the talk screen. What a bot says or does depends on the
 * friendliness meter between you ({@link Relations}): friends chat back, neutral bots may ignore you, enemies
 * threaten you or just attack. You can chat, insult, give items, make peace, ask for an alliance, ask to join their
 * team, invite them to yours, and (for teammates) call them to a fight or tell them to hold the base.
 */
final class Dialogue {
    private Dialogue() {}

    // actions (TalkActionC2S)
    static final int CHAT = TalkActionC2S.CHAT, GIVE = TalkActionC2S.GIVE, ALLIANCE = TalkActionC2S.ALLIANCE,
            JOIN = TalkActionC2S.JOIN, INVITE = TalkActionC2S.INVITE, COME = TalkActionC2S.COME,
            STAY = TalkActionC2S.STAY, INSULT = TalkActionC2S.INSULT, PEACE = TalkActionC2S.PEACE;

    // flags (TalkStateS2C)
    static final int F_TEAMMATE = TalkStateS2C.F_TEAMMATE, F_ALLIED = TalkStateS2C.F_ALLIED, F_WAR = TalkStateS2C.F_WAR,
            F_CAN_JOIN = TalkStateS2C.F_CAN_JOIN, F_CAN_INVITE = TalkStateS2C.F_CAN_INVITE, F_BASE = TalkStateS2C.F_BASE,
            F_HOSTILE = TalkStateS2C.F_HOSTILE, F_CH2 = TalkStateS2C.F_CH2;

    static void register() {
        UseEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            if (world.isClient() || hand != Hand.MAIN_HAND || !player.isSneaking()) return ActionResult.PASS;
            if (!(player instanceof ServerPlayerEntity human) || !(entity instanceof ServerPlayerEntity bot)) return ActionResult.PASS;
            ChapterManager.Run r = ChapterManager.current();
            if (r == null || !r.owner.equals(human.getUuid()) || !ChapterManager.isChapterBot(bot)) return ActionResult.PASS;
            sendState(human, bot.getGameProfile().name(), "", true);
            return ActionResult.SUCCESS;
        });

        ServerPlayNetworking.registerGlobalReceiver(TalkActionC2S.ID, (payload, context) ->
                handle(context.player(), payload.name(), payload.action()));

        // hitting a bot makes it like you less (and usually hit back)
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (entity instanceof ServerPlayerEntity victim && source.getAttacker() instanceof ServerPlayerEntity atk) {
                ChapterManager.Run r = ChapterManager.current();
                if (r != null && r.c2 != null) r.c2.onPlayerHit(HeartManager.server(victim), victim, atk);
            }
            return true;
        });
    }

    // ================================================================== screen state

    static void sendState(ServerPlayerEntity player, String name, String line, boolean open) {
        MinecraftServer server = HeartManager.server(player);
        ChapterManager.Run r = ChapterManager.current();
        if (r == null) return;
        LifestealState state = LifestealState.get(server);
        String me = player.getGameProfile().name();
        int rel = Relations.get(state, name, me);
        int flags = 0, hearts = -1;
        String info = "";
        if (rel <= Relations.HOSTILE) flags |= F_HOSTILE;
        Chapter2 c2 = r.c2;
        if (c2 != null) {
            flags |= F_CH2;
            int g = c2.groupOfName(name);
            Chapter2.BotData d = c2.data(name);
            hearts = d.hearts;
            if (g == r.humanGroup) {
                flags |= F_TEAMMATE;
                if (c2.bases.containsKey(g)) flags |= F_BASE;
                info = switch (d.mode) {
                    case HOME -> "On your team - holding the base";
                    case WAR -> "On your team - at war";
                    case FIGHT -> "On your team - fighting with you";
                    default -> "On your team - following you";
                };
            } else {
                info = c2.teamName(g);
                if (c2.isAllied(g, r.humanGroup)) {
                    flags |= F_ALLIED;
                    info += " (allied)";
                }
                if (c2.atWar(g, r.humanGroup)) {
                    flags |= F_WAR;
                    info += " (at war with you)";
                }
                if (c2.alive(g).size() < 4) flags |= F_CAN_JOIN;
                if (c2.alive(r.humanGroup).size() < TeamRoster.MAX_TEAMMATES) flags |= F_CAN_INVITE;
            }
        }
        if (r.c3 != null) {
            hearts = r.c3.data(name).hearts;
            info = r.c3.describe(name);
        }
        ServerPlayNetworking.send(player, new TalkStateS2C(name, rel, hearts, flags, info, line, open));
    }

    // ================================================================== actions

    private static void handle(ServerPlayerEntity player, String rawName, int action) {
        MinecraftServer server = HeartManager.server(player);
        ChapterManager.Run r = ChapterManager.current();
        if (r == null || !r.owner.equals(player.getUuid())) return;
        String name = TeamRoster.canonical(rawName);
        ServerPlayerEntity bot = name == null ? null : server.getPlayerManager().getPlayer(name);
        if (bot == null || !r.present.contains(name)) {
            player.sendMessage(Text.literal("They're not around right now.").formatted(Formatting.RED), true);
            return;
        }
        String line;
        switch (action) {
            case CHAT -> line = chat(server, r, player, name);
            case GIVE -> line = give(server, r, player, bot, name);
            case INSULT -> line = insult(server, r, player, name);
            case PEACE -> line = peace(server, r, player, name);
            case ALLIANCE -> line = alliance(server, r, player, name);
            case JOIN -> line = join(server, r, player, name);
            case INVITE -> line = invite(server, r, player, name);
            case COME -> line = callMate(server, r, name, true);
            case STAY -> line = callMate(server, r, name, false);
            default -> line = "";
        }
        sendState(player, name, line, false);
    }

    private static String chat(MinecraftServer server, ChapterManager.Run r, ServerPlayerEntity p, String bot) {
        LifestealState state = LifestealState.get(server);
        String me = p.getGameProfile().name();
        int rel = Relations.get(state, bot, me);
        if (!responds(r.rnd, rel, bot)) return ignore(bot);
        if (rel >= 40) {
            Relations.add(state, bot, me, 2);
            return speak(server, bot, pick(r.rnd, FRIENDLY), me);
        }
        if (rel >= -20) {
            Relations.add(state, bot, me, 1);
            return speak(server, bot, pick(r.rnd, NEUTRAL), me);
        }
        if (rel > Relations.HOSTILE) return speak(server, bot, pick(r.rnd, COLD), me);
        if (r.rnd.nextInt(100) < 35) return attack(server, r, bot, me);
        return speak(server, bot, pick(r.rnd, HOSTILE), me);
    }

    private static String insult(MinecraftServer server, ChapterManager.Run r, ServerPlayerEntity p, String bot) {
        LifestealState state = LifestealState.get(server);
        String me = p.getGameProfile().name();
        int before = Relations.get(state, bot, me);
        int rel = Relations.add(state, bot, me, -12);
        if (before >= 40) return speak(server, bot, pick(r.rnd, HURT), me);
        if (rel <= -30 || r.rnd.nextBoolean()) return attack(server, r, bot, me);
        if (!responds(r.rnd, rel, bot)) return ignore(bot);
        return speak(server, bot, pick(r.rnd, HOSTILE), me);
    }

    private static String peace(MinecraftServer server, ChapterManager.Run r, ServerPlayerEntity p, String bot) {
        LifestealState state = LifestealState.get(server);
        String me = p.getGameProfile().name();
        int rel = Relations.get(state, bot, me);
        if (rel >= 15) return speak(server, bot, "We're fine, {p}. No hard feelings.", me);
        if (rel < -60 || r.rnd.nextInt(100) >= 65) {
            return responds(r.rnd, rel, bot) ? speak(server, bot, "Sorry doesn't cut it, {p}.", me) : ignore(bot);
        }
        Relations.add(state, bot, me, 20);
        if (r.c2 != null) r.c2.data(bot).grudge = null;
        return speak(server, bot, "...Fine. Let's call it even, {p}.", me);
    }

    private static String give(MinecraftServer server, ChapterManager.Run r, ServerPlayerEntity p,
                               ServerPlayerEntity bot, String name) {
        LifestealState state = LifestealState.get(server);
        String me = p.getGameProfile().name();
        ItemStack held = p.getMainHandStack();
        if (held.isEmpty()) return "(You aren't holding anything to give.)";
        int rel = Relations.get(state, name, me);
        if (rel <= -60 && r.rnd.nextInt(100) < 60) return speak(server, name, "I don't want anything from you, {p}.", me);

        Identifier id = Registries.ITEM.getId(held.getItem());
        int count = held.getCount();
        int value = giftValue(held, id.getPath());
        int gain = Math.min(30, value + (count - 1) * Math.max(1, value / 4));
        ItemStack gift = held.copy();
        held.decrement(held.getCount()); // takes it out of your hand

        String note = "";
        if (id.getNamespace().equals(Lifesteal.MOD_ID) && id.getPath().equals("heart") && r.c2 != null) {
            // a Heart item is eaten on the spot
            Chapter2.BotData d = r.c2.data(name);
            d.hearts = Math.min(LifestealConfig.get().maxHearts, d.hearts + count);
            note = " (+" + count + " heart" + (count == 1 ? "" : "s") + ")";
        } else {
            useGift(bot, gift);
            if (!gift.isEmpty()) {
                bot.getInventory().insertStack(gift);
                if (!gift.isEmpty()) bot.dropItem(gift, false);
            }
        }
        Relations.add(state, name, me, gain);
        String text = rel <= Relations.HOSTILE
                ? "...Fine. I'll take it. Doesn't make us friends, {p}."
                : gain >= 20 ? pick(r.rnd, THANKS_BIG) : pick(r.rnd, THANKS);
        return speak(server, name, text, me) + note;
    }

    private static String alliance(MinecraftServer server, ChapterManager.Run r, ServerPlayerEntity p, String bot) {
        if (r.c2 == null) return "(Alliances only matter in Chapter 2.)";
        Chapter2 c2 = r.c2;
        LifestealState state = LifestealState.get(server);
        String me = p.getGameProfile().name();
        int g = c2.groupOfName(bot);
        if (g == r.humanGroup) return speak(server, bot, "We're on the same team, {p}!", me);
        if (c2.isAllied(g, r.humanGroup)) return speak(server, bot, "We're already allies, {p}.", me);
        int rel = Relations.get(state, bot, me);
        if (rel >= 55 && !c2.atWar(g, r.humanGroup)) {
            c2.setAlly(g, r.humanGroup, true);
            Relations.add(state, bot, me, 10);
            server.getPlayerManager().broadcast(Text.literal("[ALLIANCE] " + c2.teamName(g) + " and your team are now allies!")
                    .formatted(Formatting.AQUA), false);
            return speak(server, bot, "Deal. Our team stands with you, {p}.", me);
        }
        if (!responds(r.rnd, rel, bot)) return ignore(bot);
        if (rel >= 25) return speak(server, bot, "Not yet, {p}. Prove yourself first.", me);
        if (rel > Relations.HOSTILE) return speak(server, bot, "An alliance? With you? I don't think so.", me);
        return speak(server, bot, "Ally with you? Get lost, {p}.", me);
    }

    private static String join(MinecraftServer server, ChapterManager.Run r, ServerPlayerEntity p, String bot) {
        if (r.c2 == null) return "(Teams only matter in Chapter 2.)";
        Chapter2 c2 = r.c2;
        LifestealState state = LifestealState.get(server);
        String me = p.getGameProfile().name();
        int g = c2.groupOfName(bot);
        if (g == r.humanGroup) return speak(server, bot, "You're already on our team, {p}.", me);
        int rel = Relations.get(state, bot, me);
        if (c2.alive(g).size() >= 4) return speak(server, bot, "We're full, {p}. Four is the limit.", me);
        if (rel >= 65) {
            if (c2.humanJoin(server, p, bot)) {
                server.getPlayerManager().broadcast(Text.literal("[TEAM] " + me + " has joined " + c2.teamName(g) + "!")
                        .formatted(Formatting.GREEN), false);
                return speak(server, bot, "Welcome to the team, {p}!", me);
            }
            return speak(server, bot, "Can't right now, {p}.", me);
        }
        if (!responds(r.rnd, rel, bot)) return ignore(bot);
        if (rel >= 30) return speak(server, bot, "Maybe someday, {p}. I don't know you well enough yet.", me);
        return speak(server, bot, "Join us? No chance, {p}.", me);
    }

    private static String invite(MinecraftServer server, ChapterManager.Run r, ServerPlayerEntity p, String bot) {
        if (r.c2 == null) return "(Teams only matter in Chapter 2.)";
        Chapter2 c2 = r.c2;
        LifestealState state = LifestealState.get(server);
        String me = p.getGameProfile().name();
        int g = c2.groupOfName(bot);
        if (g == r.humanGroup) return speak(server, bot, "I'm already on your team, {p}.", me);
        int rel = Relations.get(state, bot, me);
        if (c2.alive(r.humanGroup).size() >= TeamRoster.MAX_TEAMMATES) return "(Your team is full.)";
        if (rel >= 60 && !c2.atWar(g, r.humanGroup)) {
            if (c2.invite(server, bot)) return speak(server, bot, "I'm in, {p}. Lead the way.", me);
            return speak(server, bot, "Can't right now, {p}.", me);
        }
        if (!responds(r.rnd, rel, bot)) return ignore(bot);
        if (rel >= 30) return speak(server, bot, "I like my team, {p}. Ask me again when we're closer.", me);
        return speak(server, bot, "Leave my team for you? Ha.", me);
    }

    private static String callMate(MinecraftServer server, ChapterManager.Run r, String bot, boolean come) {
        if (r.c2 == null || r.c2.groupOfName(bot) != r.humanGroup) return "(They aren't on your team.)";
        Chapter2.BotData d = r.c2.data(bot);
        if (come) {
            d.mode = Chapter2.Mode.FIGHT;
            return speak(server, bot, pick(r.rnd, COMING), "");
        }
        d.mode = Chapter2.Mode.HOME;
        ServerPlayerEntity b = server.getPlayerManager().getPlayer(bot);
        if (b != null && !r.c2.bases.containsKey(r.humanGroup)) d.homePos = Compat.pos(b);
        return speak(server, bot, "Alright, I'll hold things down here.", "");
    }

    // ================================================================== helpers

    /** The bot attacks you for a while. In chapter 1 (no fighting AI) it only threatens. */
    private static String attack(MinecraftServer server, ChapterManager.Run r, String bot, String me) {
        if (r.c2 != null) {
            Chapter2.BotData d = r.c2.data(bot);
            d.grudge = me;
            d.grudgeUntil = ChapterManager.now() + 900;
        }
        if (r.c3 != null) r.c3.provoke(bot, me);
        speak(server, bot, pick(r.rnd, ATTACK), me);
        return "(" + bot + " attacks you!)";
    }

    private static String ignore(String bot) {
        return "(" + bot + " ignores you.)";
    }

    /** Say it in chat as the bot, and return the line for the talk screen. */
    private static String speak(MinecraftServer server, String bot, String text, String me) {
        String t = text.replace("{p}", me);
        ChapterManager.say(server, bot, t);
        return "\"" + t + "\"";
    }

    private static String pick(Random rnd, String[] lines) {
        return lines[rnd.nextInt(lines.length)];
    }

    /** Whether the bot answers at all: friends nearly always, enemies rarely, and some bots are chattier. */
    private static boolean responds(Random rnd, int rel, String bot) {
        double p = rel >= 40 ? 0.95 : rel >= 10 ? 0.8 : rel > -20 ? 0.6 : rel > -50 ? 0.4 : 0.3;
        p += (Math.floorMod(bot.hashCode(), 5) - 2) * 0.03;
        return rnd.nextDouble() < p;
    }

    private static int tier(String id) {
        if (id.contains("netherite")) return 5;
        if (id.contains("diamond")) return 4;
        if (id.contains("iron")) return 3;
        if (id.contains("chainmail") || id.contains("golden") || id.contains("stone")) return 2;
        if (id.contains("leather") || id.contains("wooden")) return 1;
        return 0;
    }

    private static int giftValue(ItemStack s, String id) {
        if (id.equals("heart")) return 40;
        if (id.startsWith("netherite_") || id.equals("diamond_block") || id.equals("totem_of_undying")
                || id.equals("enchanted_golden_apple") || id.equals("nether_star") || id.equals("elytra")) return 30;
        boolean gear = id.endsWith("_sword") || id.endsWith("_pickaxe") || id.endsWith("_axe") || id.endsWith("_helmet")
                || id.endsWith("_chestplate") || id.endsWith("_leggings") || id.endsWith("_boots");
        if (gear) return 3 + tier(id) * 3;
        if (id.equals("diamond") || id.equals("golden_apple") || id.equals("emerald_block") || id.equals("ancient_debris")) return 15;
        if (id.equals("iron_ingot") || id.equals("gold_ingot") || id.equals("emerald") || id.equals("ender_pearl")) return 6;
        if (s.contains(DataComponentTypes.FOOD)) return 4;
        return 1;
    }

    /** Wear or wield a gift if it's better than what the bot has. */
    private static void useGift(ServerPlayerEntity bot, ItemStack gift) {
        String id = Registries.ITEM.getId(gift.getItem()).getPath();
        EquipmentSlot slot = id.endsWith("_helmet") ? EquipmentSlot.HEAD
                : id.endsWith("_chestplate") ? EquipmentSlot.CHEST
                : id.endsWith("_leggings") ? EquipmentSlot.LEGS
                : id.endsWith("_boots") ? EquipmentSlot.FEET : null;
        if (slot != null) {
            ItemStack worn = bot.getEquippedStack(slot);
            if (tier(id) > tier(Registries.ITEM.getId(worn.getItem()).getPath())) {
                ItemStack old = worn.copy();
                bot.equipStack(slot, gift.copyWithCount(1));
                gift.decrement(1);
                if (!old.isEmpty()) bot.getInventory().insertStack(old);
            }
        } else if (id.endsWith("_sword")) {
            ItemStack cur = bot.getInventory().getStack(2); // the brain's sword slot
            if (tier(id) > tier(Registries.ITEM.getId(cur.getItem()).getPath())) {
                ItemStack old = cur.copy();
                bot.getInventory().setStack(2, gift.copyWithCount(1));
                gift.decrement(1);
                if (!old.isEmpty()) bot.getInventory().insertStack(old);
            }
        }
    }

    // ================================================================== what bots say

    private static final String[] FRIENDLY = {
            "Hey {p}! Good to see you.",
            "What's up, {p}? Staying alive out here?",
            "Lifesteal is getting wild. Stay safe, {p}.",
            "Need anything? Just ask.",
            "{p}! Glad you're around.",
            "Careful out there. Everyone's after hearts."};
    private static final String[] NEUTRAL = {
            "Hm? What do you want?",
            "Busy. Make it quick.",
            "Yeah?",
            "Hey.",
            "Can't talk long, {p}."};
    private static final String[] COLD = {
            "I don't have time for you.",
            "Back off, {p}.",
            "Why are you talking to me?",
            "Keep walking."};
    private static final String[] HOSTILE = {
            "Get away from me, {p}.",
            "You've got some nerve.",
            "Say one more word and I'll take your hearts.",
            "I haven't forgotten what you did."};
    private static final String[] HURT = {
            "Wow. That actually hurt, {p}.",
            "I thought we were friends...",
            "Really? After everything?"};
    private static final String[] ATTACK = {
            "That's it, {p}. You're done!",
            "I warned you!",
            "Your hearts are mine!",
            "Come here, {p}!"};
    private static final String[] THANKS = {
            "Thanks, {p}!",
            "Appreciate it.",
            "Oh, nice. Thank you!",
            "Cheers, {p}."};
    private static final String[] THANKS_BIG = {
            "No way, thank you so much {p}!!",
            "That's incredible, I owe you one, {p}.",
            "You're the best, {p}! Seriously."};
    private static final String[] COMING = {
            "On my way!",
            "Coming!",
            "Let's go, I'm right behind you.",
            "Show me where."};
}
