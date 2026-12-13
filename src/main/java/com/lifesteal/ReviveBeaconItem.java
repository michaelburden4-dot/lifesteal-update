package com.lifesteal;

import net.minecraft.component.DataComponentTypes;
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

/**
 * Rename it in an anvil to the exact name of an eliminated player, then right-click to bring them back.
 */
public class ReviveBeaconItem extends Item {
    public ReviveBeaconItem(Settings settings) {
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
            return ActionResult.SUCCESS;
        }

        Text custom = stack.get(DataComponentTypes.CUSTOM_NAME);
        if (custom == null || custom.getString().isBlank()) {
            player.sendMessage(Text.literal("Rename this in an anvil to the name of the player you want to revive.")
                    .formatted(Formatting.RED), true);
            return ActionResult.FAIL;
        }

        String name = custom.getString().trim();
        if (!HeartManager.revive(HeartManager.server(player), name)) {
            player.sendMessage(Text.literal("\"" + name + "\" is not an eliminated player.").formatted(Formatting.RED), true);
            return ActionResult.FAIL;
        }

        if (!player.isCreative()) stack.decrement(1);
        world.playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.BLOCK_BEACON_ACTIVATE, SoundCategory.PLAYERS, 1.0f, 1.0f);
        return ActionResult.SUCCESS;
    }
}
