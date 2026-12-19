package com.soulfiremc.plugin.elytra.flight;

import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ElytraControllerTest {
    @BeforeAll
    static void bootstrapMinecraftRegistries() {
        SharedConstants.tryDetectVersion();
        SharedConstants.CHECK_DATA_FIXER_SCHEMA = false;
        Bootstrap.bootStrap();
        bindItemComponents(Items.ELYTRA, 432);
        bindItemComponents(Items.IRON_CHESTPLATE, 240);
    }

    private static void bindItemComponents(Item item, int maxDamage) {
        // Minecraft 26.3 binds item defaults during data loading; these tests need only durability defaults.
        var holder = item.builtInRegistryHolder();
        if (holder.areComponentsBound()) {
            return;
        }

        var components = DataComponentMap.builder().set(DataComponents.MAX_DAMAGE, maxDamage).build();
        holder.bindComponents(components);
    }

    @Test
    void elytraBelowTheConfiguredReserveIsRejectedEvenForEmergencyFlight() {
        var minimumRemaining = 80;
        var safe = new ItemStack(Items.ELYTRA);
        safe.setDamageValue(safe.getMaxDamage() - minimumRemaining);
        assertTrue(ElytraController.hasSufficientElytraDurability(safe, minimumRemaining));

        var worn = new ItemStack(Items.ELYTRA);
        worn.setDamageValue(worn.getMaxDamage() - minimumRemaining + 1);
        assertFalse(ElytraController.hasSufficientElytraDurability(worn, minimumRemaining));
        assertFalse(ElytraController.hasSufficientElytraDurability(new ItemStack(Items.IRON_CHESTPLATE), 1));
    }
}
