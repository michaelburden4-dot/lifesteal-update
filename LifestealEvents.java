package com.lifesteal;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.minecraft.entity.Entity;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.world.GameMode;

import java.util.UUID;

public final class LifestealEvents {
    private LifestealEvents() {}

    public static void register() {
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (!(entity instanceof ServerPlayerEntity victim)) return;
            LifestealConfig cfg = LifestealConfig.get();

            Entity attacker = source.getAttacker();
            ServerPlayerEntity killer = (attacker instanceof ServerPlayerEntity k && k != victim) ? k : null;

            // Chapter 2: bots have hearts too, and a death means a respawn at the base (or elimination)
            ChapterManager.onDeath(HeartManager.server(victim), victim, killer);

            // Victim loses hearts (always, or only to PvP depending on config).
            if (!BotManager.isBot(victim) && (killer != null || cfg.loseHeartOnNonPvpDeath)) {
                int newHearts = HeartManager.getHearts(victim) - cfg.heartsLostOnDeath;
                HeartManager.setHearts(victim, newHearts);
            }

            // Killer steals hearts.
            if (killer != null && cfg.heartsGainedOnKill > 0
                    && !BotManager.isBot(killer)
                    && (!BotManager.isBot(victim) || cfg.botKillsGiveHearts)) {
                int current = HeartManager.getHearts(killer);
                int room = Math.max(0, cfg.maxHearts - current);
                int gained = Math.min(room, cfg.heartsGainedOnKill);
                int overflow = cfg.heartsGainedOnKill - gained;

                if (gained > 0) {
                    HeartManager.setHearts(killer, current + gained);
                    killer.setHealth(Math.min(killer.getMaxHealth(), killer.getHealth() + gained * 2.0f));
                    killer.sendMessage(Text.literal("You stole " + gained + " heart" + (gained == 1 ? "" : "s")
                            + " from " + victim.getGameProfile().name() + "!").formatted(Formatting.RED), false);
                }
                if (overflow > 0 && cfg.giveHeartItemWhenKillerAtMax) {
                    for (int i = 0; i < overflow; i++) {
                        killer.giveItemStack(new ItemStack(ModItems.HEART));
                    }
                    killer.sendMessage(Text.literal("You're at max hearts, so you got a Heart item instead.")
                            .formatted(Formatting.GOLD), false);
                }
            }
        });

        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            LifestealState state = LifestealState.get(HeartManager.server(newPlayer));
            if (state.eliminated.containsKey(newPlayer.getUuid()) && !LifestealConfig.get().banOnElimination()) {
                newPlayer.changeGameMode(GameMode.SPECTATOR);
            }
            HeartManager.applyHearts(newPlayer);
            newPlayer.setHealth(newPlayer.getMaxHealth());
        });

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerPlayerEntity player = handler.getPlayer();
            if (BotManager.isBot(player)) return;
            LifestealState state = LifestealState.get(server);
            UUID id = player.getUuid();

            if (state.pendingRevive.remove(id)) {
                state.markDirty();
                player.changeGameMode(GameMode.SURVIVAL);
                HeartManager.sendToSpawn(player);
                HeartManager.applyHearts(player);
                player.setHealth(player.getMaxHealth());
                player.sendMessage(Text.literal("You have been revived!").formatted(Formatting.GREEN), false);
                return;
            }
            if (state.eliminated.containsKey(id) && !LifestealConfig.get().banOnElimination()) {
                player.changeGameMode(GameMode.SPECTATOR);
            }
            HeartManager.applyHearts(player);
        });
    }
}
