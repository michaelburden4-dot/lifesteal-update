package com.lifesteal;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.command.CommandSource;
import net.minecraft.command.argument.EntityArgumentType;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

/**
 * /lifesteal hearts                         - see your hearts
 * /lifesteal menu                          - reopen the Story Mode menu
 * /lifesteal bot spawn|kill <name>, killall, list - PvP bots (op, needs Fabric Carpet)
 * /lifesteal chapter start 1|2|3 | stop | status - Story Mode chapters (op, needs Fabric Carpet)
 * /base                                     - make where you stand your team's base (respawn, armour, villagers)
 * /base come | stay                         - Chapter 2: call your teammates to a fight / send them back to the base
 * /lifesteal withdraw <amount>              - turn hearts into Heart items
 * /lifesteal admin get|set|add <player> ... - op only
 * /lifesteal admin revive <name>            - op only
 * /lifesteal admin reload                   - op only
 */
public final class LifestealCommands {
    private LifestealCommands() {}

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> build(dispatcher));
    }

    private static void build(CommandDispatcher<ServerCommandSource> dispatcher) {
        dispatcher.register(CommandManager.literal("base")
                .executes(ctx -> {
                    ServerPlayerEntity p = ctx.getSource().getPlayerOrThrow();
                    BaseManager.set(ctx.getSource().getServer(), p);
                    return 1;
                })
                .then(CommandManager.literal("come").executes(ctx -> {
                    ChapterManager.callTeam(ctx.getSource().getPlayerOrThrow(), true);
                    return 1;
                }))
                .then(CommandManager.literal("stay").executes(ctx -> {
                    ChapterManager.callTeam(ctx.getSource().getPlayerOrThrow(), false);
                    return 1;
                })));

        dispatcher.register(CommandManager.literal("lifesteal")
                .then(CommandManager.literal("hearts").executes(ctx -> {
                    ServerPlayerEntity p = ctx.getSource().getPlayerOrThrow();
                    int h = HeartManager.getHearts(p);
                    ctx.getSource().sendFeedback(() -> Text.literal("You have " + h + " hearts.").formatted(Formatting.RED), false);
                    return h;
                }))
                .then(CommandManager.literal("menu").executes(ctx -> {
                    TeamManager.openMenu(ctx.getSource().getPlayerOrThrow());
                    return 1;
                }))
                .then(CommandManager.literal("chapter")
                        .requires(CommandManager.requirePermissionLevel(CommandManager.GAMEMASTERS_CHECK))
                        .then(CommandManager.literal("start")
                                .then(CommandManager.argument("number", IntegerArgumentType.integer(1, 3)).executes(ctx -> {
                                    ServerPlayerEntity p = ctx.getSource().getPlayerOrThrow();
                                    ChapterManager.start(ctx.getSource().getServer(), p, IntegerArgumentType.getInteger(ctx, "number"));
                                    return 1;
                                })))
                        .then(CommandManager.literal("stop").executes(ctx -> {
                            ChapterManager.stop(ctx.getSource().getServer(), ctx.getSource().getPlayerOrThrow());
                            return 1;
                        }))
                        .then(CommandManager.literal("status").executes(ctx -> {
                            ChapterManager.Run r = ChapterManager.current();
                            if (r == null || (r.c2 == null && r.c3 == null)) {
                                ctx.getSource().sendError(Text.literal("Chapter 2 or 3 isn't running."));
                                return 0;
                            }
                            java.util.List<String> lines = r.c2 != null
                                    ? r.c2.statusLines(ctx.getSource().getServer())
                                    : r.c3.statusLines(ctx.getSource().getServer());
                            for (String line : lines) {
                                ctx.getSource().sendFeedback(() -> Text.literal(line), false);
                            }
                            return 1;
                        })))
                .then(CommandManager.literal("withdraw")
                        .then(CommandManager.argument("amount", IntegerArgumentType.integer(1, 64)).executes(ctx -> {
                            ServerPlayerEntity p = ctx.getSource().getPlayerOrThrow();
                            int amount = IntegerArgumentType.getInteger(ctx, "amount");
                            int current = HeartManager.getHearts(p);
                            int minKeep = LifestealConfig.get().withdrawMinHearts;
                            if (current - amount < minKeep) {
                                ctx.getSource().sendError(Text.literal("You must keep at least " + minKeep + " heart(s). You have " + current + "."));
                                return 0;
                            }
                            HeartManager.setHearts(p, current - amount);
                            for (int i = 0; i < amount; i++) p.giveItemStack(new ItemStack(ModItems.HEART));
                            ctx.getSource().sendFeedback(() -> Text.literal("Withdrew " + amount + " heart(s).").formatted(Formatting.RED), false);
                            return amount;
                        })))
                .then(CommandManager.literal("bot")
                        .requires(CommandManager.requirePermissionLevel(CommandManager.GAMEMASTERS_CHECK))
                        .then(CommandManager.literal("spawn")
                                .then(CommandManager.argument("name", StringArgumentType.word())
                                        .suggests((ctx, builder) -> CommandSource.suggestMatching(TeamRoster.NAMES, builder))
                                        .executes(ctx -> {
                                            ServerPlayerEntity owner = ctx.getSource().getPlayerOrThrow();
                                            String name = StringArgumentType.getString(ctx, "name");
                                            String err = BotManager.spawn(ctx.getSource().getServer(), owner, name);
                                            if (err != null) {
                                                ctx.getSource().sendError(Text.literal(err));
                                                return 0;
                                            }
                                            ctx.getSource().sendFeedback(() -> Text.literal("Spawning bot " + name + "...").formatted(Formatting.GREEN), false);
                                            return 1;
                                        })))
                        .then(CommandManager.literal("kill")
                                .then(CommandManager.argument("name", StringArgumentType.word())
                                        .suggests((ctx, builder) -> CommandSource.suggestMatching(BotManager.names(), builder))
                                        .executes(ctx -> {
                                            String name = StringArgumentType.getString(ctx, "name");
                                            if (!BotManager.kill(ctx.getSource().getServer(), name)) {
                                                ctx.getSource().sendError(Text.literal(name + " is not a bot."));
                                                return 0;
                                            }
                                            return 1;
                                        })))
                        .then(CommandManager.literal("killall").executes(ctx -> BotManager.killAll(ctx.getSource().getServer())))
                        .then(CommandManager.literal("list").executes(ctx -> {
                            java.util.List<String> names = BotManager.names();
                            ctx.getSource().sendFeedback(() -> Text.literal("Bots: " + (names.isEmpty() ? "none" : String.join(", ", names))), false);
                            return names.size();
                        })))
                .then(CommandManager.literal("admin")
                        .requires(CommandManager.requirePermissionLevel(CommandManager.GAMEMASTERS_CHECK))
                        .then(CommandManager.literal("get")
                                .then(CommandManager.argument("player", EntityArgumentType.player()).executes(ctx -> {
                                    ServerPlayerEntity t = EntityArgumentType.getPlayer(ctx, "player");
                                    int h = HeartManager.getHearts(t);
                                    ctx.getSource().sendFeedback(() -> Text.literal(t.getGameProfile().name() + " has " + h + " hearts."), false);
                                    return h;
                                })))
                        .then(CommandManager.literal("set")
                                .then(CommandManager.argument("player", EntityArgumentType.player())
                                        .then(CommandManager.argument("hearts", IntegerArgumentType.integer(0)).executes(ctx -> {
                                            ServerPlayerEntity t = EntityArgumentType.getPlayer(ctx, "player");
                                            int h = HeartManager.setHearts(t, IntegerArgumentType.getInteger(ctx, "hearts"));
                                            ctx.getSource().sendFeedback(() -> Text.literal("Set " + t.getGameProfile().name() + " to " + h + " hearts."), true);
                                            return h;
                                        }))))
                        .then(CommandManager.literal("add")
                                .then(CommandManager.argument("player", EntityArgumentType.player())
                                        .then(CommandManager.argument("hearts", IntegerArgumentType.integer()).executes(ctx -> {
                                            ServerPlayerEntity t = EntityArgumentType.getPlayer(ctx, "player");
                                            int h = HeartManager.setHearts(t, HeartManager.getHearts(t) + IntegerArgumentType.getInteger(ctx, "hearts"));
                                            ctx.getSource().sendFeedback(() -> Text.literal(t.getGameProfile().name() + " now has " + h + " hearts."), true);
                                            return h;
                                        }))))
                        .then(CommandManager.literal("revive")
                                .then(CommandManager.argument("name", StringArgumentType.word())
                                        .suggests((ctx, builder) -> CommandSource.suggestMatching(
                                                LifestealState.get(ctx.getSource().getServer()).eliminated.values(), builder))
                                        .executes(ctx -> {
                                            String name = StringArgumentType.getString(ctx, "name");
                                            if (!HeartManager.revive(ctx.getSource().getServer(), name)) {
                                                ctx.getSource().sendError(Text.literal(name + " is not an eliminated player."));
                                                return 0;
                                            }
                                            return 1;
                                        })))
                        .then(CommandManager.literal("reload").executes(ctx -> {
                            LifestealConfig.load();
                            ctx.getSource().sendFeedback(() -> Text.literal("Lifesteal config reloaded."), true);
                            return 1;
                        }))));
    }
}
