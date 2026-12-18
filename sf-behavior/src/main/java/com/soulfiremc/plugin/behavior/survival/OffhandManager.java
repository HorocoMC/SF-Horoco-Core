package com.soulfiremc.plugin.behavior.survival;

import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.sfcore.api.context.ActionPriority;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotResourceLock;
import com.soulfiremc.sfcore.api.context.PlayerInventoryTransaction;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/** Maintains a default offhand shield, with crisis totems and hysteretic shield restoration. */
public final class OffhandManager {
    private static final int INVENTORY_SIZE = 36;
    private static final int HOTBAR_SIZE = 9;
    private static final int SWAP_COOLDOWN_TICKS = 4;
    private static final double EXPLOSIVE_RADIUS_SQUARED = 6.0D * 6.0D;
    private static final String OWNER_ID = "sf-behavior:offhand-manager";

    private OffhandManager() {
    }

    /** @return true when an offhand inventory swap was submitted this tick. */
    public static boolean tick(BotContext context, BehaviorState state, LocalPlayer player) {
        if (context == null || context.isClosed() || state == null || state.isDisposed() || player == null) {
            return false;
        }
        state.tickOffhandSwapCooldown();
        if (state.shouldScanOffhandThreats(context.tickScheduler())) {
            state.setOffhandEntityThreatDetected(state.autoTotem()
                && (hasNearbyExplosionThreat(player) || AutoShieldController.hasIncomingFireball(player)));
        } else if (!state.autoTotem()) {
            state.setOffhandEntityThreatDetected(false);
        }
        var offhand = player.getOffhandItem();
        var crisis = state.autoTotem() && isCrisis(state, player, offhand);

        final Item desiredItem;
        if (crisis) {
            desiredItem = Items.TOTEM_OF_UNDYING;
        } else if (offhand.is(Items.TOTEM_OF_UNDYING)) {
            if (player.getHealth() + player.getAbsorptionAmount() < state.shieldReturnHealthThreshold()) {
                return false;
            }
            desiredItem = Items.SHIELD;
        } else {
            desiredItem = Items.SHIELD;
        }

        if (hasDesiredItemEquipped(player, desiredItem) || state.offhandSwapCooldown() > 0
            || state.isOffhandSwapPending()
            || player.hasContainerOpen() || !player.inventoryMenu.getCarried().isEmpty()) {
            return false;
        }
        if (state.isEatingSwapPending() || state.isEatingRestorePending()) {
            return false;
        }
        if (state.isEatingNow() && !crisis) {
            return false;
        }

        if (state.isEatingNow()) {
            // Eating is stopped first; if a swapped food stack still needs restoring, the offhand
            // transaction waits so a critical totem cannot redirect the inventory cursor.
            AutoEatController.stop(context, state, player);
            if (state.isEatingNow()) {
                return false;
            }
        }

        if (state.isEatingSwapPending() || state.isEatingRestorePending()) {
            return false;
        }
        var sourceInventoryIndex = findInventoryItem(player, desiredItem);
        if (sourceInventoryIndex < 0) {
            return false;
        }
        AutoShieldController.stopBlocking(context, state, player);
        if (!state.markOffhandSwapPending()) {
            return false;
        }

        var sourceMenuSlot = sourceInventoryIndex < HOTBAR_SIZE
            ? sourceInventoryIndex + 36
            : sourceInventoryIndex;
        var priority = crisis ? ActionPriority.CRITICAL_SURVIVAL : ActionPriority.SHIELD_BLOCK;
        var transaction = PlayerInventoryTransaction.exchangeItem(
            sourceMenuSlot,
            InventoryClickHelper.OFFHAND_MENU_SLOT,
            desiredItem,
            OWNER_ID,
            priority,
            BotResourceLock.ResourceType.OFFHAND_SLOT);
        transaction.onlyIf(tickContext -> !state.isDisposed()
            && state.isOffhandSwapPending()
            && !state.isEatingNow()
            && !state.isEatingSwapPending()
            && !state.isEatingRestorePending()
            && !hasDesiredItemEquipped(player, desiredItem)
            && isDesiredItemStack(player.getInventory().getItem(sourceInventoryIndex), desiredItem)
            && !player.hasContainerOpen()
            && player.inventoryMenu.getCarried().isEmpty()
            && desiredItemStillNeeded(state, player, desiredItem));
        transaction.onComplete(success -> {
            state.setOffhandSwapPending(false);
            if (success && !context.isClosed() && !state.isDisposed()) {
                state.setOffhandSwapCooldown(SWAP_COOLDOWN_TICKS);
            }
        });
        if (!context.inventoryLimiter().enqueue(transaction)) {
            state.setOffhandSwapPending(false);
            return false;
        }
        return true;
    }

    private static boolean desiredItemStillNeeded(BehaviorState state, LocalPlayer player, Item desiredItem) {
        var crisis = state.autoTotem() && isCrisis(state, player, player.getOffhandItem());
        if (crisis) {
            return desiredItem == Items.TOTEM_OF_UNDYING;
        }
        if (player.getOffhandItem().is(Items.TOTEM_OF_UNDYING)
            && player.getHealth() + player.getAbsorptionAmount() < state.shieldReturnHealthThreshold()) {
            return false;
        }
        return desiredItem == Items.SHIELD;
    }

    private static boolean hasDesiredItemEquipped(LocalPlayer player, Item desiredItem) {
        return player != null && isDesiredItemStack(player.getOffhandItem(), desiredItem);
    }

    private static boolean isDesiredItemStack(net.minecraft.world.item.ItemStack stack, Item desiredItem) {
        return stack != null && stack.is(desiredItem)
            && (desiredItem != Items.SHIELD
                || EquipmentDurability.meetsMinimum(stack, EquipmentDurability.MIN_SHIELD_REMAINING_DURABILITY));
    }

    private static boolean isCrisis(
        BehaviorState state,
        LocalPlayer player,
        net.minecraft.world.item.ItemStack offhand
    ) {
        var totalHealth = player.getHealth() + player.getAbsorptionAmount();
        if (totalHealth <= state.lowHpTotemThreshold()) {
            return true;
        }
        if (!player.isFallFlying() && player.fallDistance > 6.0F) {
            return true;
        }
        if (state.offhandEntityThreatDetected()) {
            return true;
        }
        return offhand.is(Items.SHIELD)
            && (player.getCooldowns().isOnCooldown(offhand)
                || !EquipmentDurability.meetsMinimum(
                    offhand, EquipmentDurability.MIN_SHIELD_REMAINING_DURABILITY));
    }

    private static boolean hasNearbyExplosionThreat(LocalPlayer player) {
        if (!(player.level() instanceof ClientLevel level)) {
            return false;
        }
        for (Entity entity : level.entitiesForRendering()) {
            if (entity == null || entity == player || entity.isRemoved()
                || entity.distanceToSqr(player) > EXPLOSIVE_RADIUS_SQUARED) {
                continue;
            }
            if (entity instanceof EndCrystal) {
                return true;
            }
            if (entity instanceof Creeper creeper && (creeper.isIgnited() || creeper.getSwellDir() > 0)) {
                return true;
            }
        }
        return false;
    }

    private static int findInventoryItem(LocalPlayer player, Item desiredItem) {
        var inventory = player.getInventory();
        for (var index = 0; index < INVENTORY_SIZE; index++) {
            if (isDesiredItemStack(inventory.getItem(index), desiredItem)) {
                return index;
            }
        }
        return -1;
    }

    /** @return the inventory-menu slot used for offhand actions (45). */
    public static int offhandMenuSlot() {
        return InventoryClickHelper.OFFHAND_MENU_SLOT;
    }
}
