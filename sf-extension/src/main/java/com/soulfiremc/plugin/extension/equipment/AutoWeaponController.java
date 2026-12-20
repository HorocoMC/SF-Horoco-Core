package com.soulfiremc.plugin.extension.equipment;

import com.soulfiremc.plugin.extension.combat.TargetSelector;
import com.soulfiremc.plugin.extension.state.ExtensionState;
import com.soulfiremc.sfcore.api.context.ActionPriority;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotResourceLock;
import net.minecraft.client.player.LocalPlayer;

/**
 * Selects the highest-damage hotbar weapon while a hostile mob is nearby. Only the carried slot
 * changes, so no container transaction is needed; the main-hand lease keeps the switch out of
 * eating, bridging, and attack windows.
 */
public final class AutoWeaponController {
    private static final String OWNER_ID = "sf-extension:auto-weapon";
    private static final int SWITCH_COOLDOWN_TICKS = 4;
    private static final int HOTBAR_SIZE = 9;
    private static final double WEAPON_SCAN_RANGE_SQUARED = 6.0D * 6.0D;

    private AutoWeaponController() {
    }

    /** Runs from the owning Bot's serialized tick callback. */
    public static void tick(BotContext context, ExtensionState state, LocalPlayer player) {
        if (context == null || state == null || player == null || context.isClosed()
            || !state.autoWeaponEnabled() || state.weaponCooldownTicks() > 0
            || state.armorSwapPending() || context.inventoryLimiter().isBusy()
            || player.isUsingItem() || player.hasContainerOpen()
            || !player.inventoryMenu.getCarried().isEmpty()) {
            return;
        }
        var includePlayers = state.pvpEnabled();
        var hasNearbyTarget = TargetSelector.findTargetById(player, state.targetEntityId(), includePlayers) != null
            || TargetSelector.findNearestTarget(player, WEAPON_SCAN_RANGE_SQUARED, includePlayers) != null;
        if (!hasNearbyTarget) {
            return;
        }
        var inventory = player.getInventory();
        var selectedSlot = inventory.getSelectedSlot();
        var bestSlot = -1;
        var bestScore = WeaponScoring.score(inventory.getItem(selectedSlot), player);
        for (var slot = 0; slot < HOTBAR_SIZE; slot++) {
            var score = WeaponScoring.score(inventory.getItem(slot), player);
            if (score > bestScore) {
                bestScore = score;
                bestSlot = slot;
            }
        }
        if (bestSlot < 0 || bestSlot == selectedSlot) {
            return;
        }
        var lock = context.resourceLock();
        if (!lock.tryAcquire(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID,
            ActionPriority.COMBAT_FOLLOW)) {
            return;
        }
        try {
            if (state.autoWeaponEnabled() && !player.isUsingItem()) {
                inventory.setSelectedSlot(bestSlot);
                state.setWeaponCooldownTicks(SWITCH_COOLDOWN_TICKS);
            }
        } finally {
            lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
        }
    }
}