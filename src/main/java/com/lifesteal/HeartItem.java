package com.lifesteal;

import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.world.World;

/** Right-click to permanently gain one heart (up to the max). */
public class HeartItem extends Item {
    public HeartItem(Settings settings) {
        super(settings);
    }

    @Override
    public boolean hasGlint(ItemStack stack) {
        return true;
    }

    @Override
    public ActionResult use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (!(world instanceof ServerWorld) || !(user instanceof ServerPlayerEntity player)) {
            return ActionResult.SUCCESS; // client side: just swing, the server decides
        }

        int current = HeartManager.getHearts(player);
        int max = LifestealConfig.get().maxHearts;
        if (current >= max) {
            player.sendMessage(Text.literal("You already have the maximum of " + max + " hearts.").formatted(Formatting.RED), true);
            return ActionResult.FAIL;
        }

        HeartManager.setHearts(player, current + 1);
        player.setHealth(Math.min(player.getMaxHealth(), player.getHealth() + 2.0f));
        if (!player.isCreative()) stack.decrement(1);

        world.playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 1.0f, 1.0f);
        player.sendMessage(Text.literal("+1 heart! You now have " + (current + 1) + ".").formatted(Formatting.RED), true);
        return ActionResult.SUCCESS;
    }
}
