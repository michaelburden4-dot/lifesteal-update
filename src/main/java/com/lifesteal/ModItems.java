package com.lifesteal;

import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.item.Item;
import net.minecraft.item.ItemGroups;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.util.Identifier;
import net.minecraft.util.Rarity;

import java.util.function.Function;

public final class ModItems {
    private ModItems() {}

    public static Item HEART;
    public static Item REVIVE_BEACON;

    public static void register() {
        HEART = register("heart", settings -> new HeartItem(settings.maxCount(16).rarity(Rarity.EPIC)));
        REVIVE_BEACON = register("revive_beacon", settings -> new ReviveBeaconItem(settings.maxCount(1).rarity(Rarity.EPIC)));

        ItemGroupEvents.modifyEntriesEvent(ItemGroups.INGREDIENTS).register(entries -> {
            entries.add(HEART);
            entries.add(REVIVE_BEACON);
        });
    }

    /** Since 1.21.2 an item's settings must know its registry key before the item is built. */
    private static Item register(String path, Function<Item.Settings, Item> factory) {
        RegistryKey<Item> key = RegistryKey.of(RegistryKeys.ITEM, Identifier.of(Lifesteal.MOD_ID, path));
        Item item = factory.apply(new Item.Settings().registryKey(key));
        return Registry.register(Registries.ITEM, key, item);
    }
}
