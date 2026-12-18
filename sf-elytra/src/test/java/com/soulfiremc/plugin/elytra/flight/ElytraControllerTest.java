package com.soulfiremc.plugin.elytra.flight;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ElytraControllerTest {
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
