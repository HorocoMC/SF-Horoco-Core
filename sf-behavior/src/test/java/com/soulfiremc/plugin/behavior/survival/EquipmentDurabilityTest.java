package com.soulfiremc.plugin.behavior.survival;

import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EquipmentDurabilityTest {
    @BeforeAll
    static void bootstrapMinecraftRegistries() {
        SharedConstants.tryDetectVersion();
        SharedConstants.CHECK_DATA_FIXER_SCHEMA = false;
        Bootstrap.bootStrap();
        bindItemComponents(Items.SHIELD, 336);
        bindItemComponents(Items.DIAMOND_PICKAXE, 1_561);
        bindItemComponents(Items.STONE, 0);
    }

    private static void bindItemComponents(Item item, int maxDamage) {
        // Minecraft 26.3 binds item defaults during data loading; these tests need only durability defaults.
        var holder = item.builtInRegistryHolder();
        if (holder.areComponentsBound()) {
            return;
        }

        var components = maxDamage > 0
            ? DataComponentMap.builder().set(DataComponents.MAX_DAMAGE, maxDamage).build()
            : DataComponentMap.EMPTY;
        holder.bindComponents(components);
    }

    @Test
    void damagedEquipmentMustKeepTheConfiguredSafetyReserve() {
        var shield = new ItemStack(Items.SHIELD);
        shield.setDamageValue(shield.getMaxDamage() - EquipmentDurability.MIN_SHIELD_REMAINING_DURABILITY);
        assertEquals(EquipmentDurability.MIN_SHIELD_REMAINING_DURABILITY,
            EquipmentDurability.remainingDurability(shield));
        assertTrue(EquipmentDurability.meetsMinimum(
            shield, EquipmentDurability.MIN_SHIELD_REMAINING_DURABILITY));
        assertFalse(EquipmentDurability.meetsMinimum(
            shield, EquipmentDurability.MIN_SHIELD_REMAINING_DURABILITY + 1));

        var tool = new ItemStack(Items.DIAMOND_PICKAXE);
        tool.setDamageValue(tool.getMaxDamage() - EquipmentDurability.MIN_TOOL_REMAINING_DURABILITY + 1);
        assertFalse(EquipmentDurability.meetsMinimum(
            tool, EquipmentDurability.MIN_TOOL_REMAINING_DURABILITY));
    }

    @Test
    void nondamageableStacksCannotFailFromDurability() {
        var stone = new ItemStack(Items.STONE);
        assertEquals(0, EquipmentDurability.remainingDurability(stone));
        assertTrue(EquipmentDurability.meetsMinimum(stone, EquipmentDurability.MIN_TOOL_REMAINING_DURABILITY));
        assertFalse(EquipmentDurability.meetsMinimum(ItemStack.EMPTY, 1));
    }
}
