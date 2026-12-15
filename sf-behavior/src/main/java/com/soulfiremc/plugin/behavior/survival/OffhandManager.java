package com.soulfiremc.plugin.behavior.survival;

import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.sfcore.api.context.ActionPriority;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotResourceLock;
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

    /** @return true when an offhand inventory swap took priority this tick. */
    public static boolean tick(BotContext context, BehaviorState state, LocalPlayer player) {
        if (context == null || context.isClosed() || state == null || player == null) {
            return false;
        }
        state.tickOffhandSwapCooldown();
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

        if (offhand.is(desiredItem) || state.offhandSwapCooldown() > 0
            || player.hasContainerOpen() || !player.inventoryMenu.getCarried().isEmpty()) {
            return false;
        }
        if (state.isEatingNow() && !crisis) {
            return false;
        }

        var bot = context.connection();
        var minecraft = bot.minecraft();
        var gameMode = minecraft == null ? null : minecraft.gameMode;
        if (gameMode == null) {
            return false;
        }

        var lock = context.resourceLock();
        var priority = crisis ? ActionPriority.CRITICAL_SURVIVAL : ActionPriority.SHIELD_BLOCK;
        if (!lock.tryAcquire(BotResourceLock.ResourceType.OFFHAND_SLOT, OWNER_ID, priority)) {
            return false;
        }
        if (!lock.tryAcquire(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID, priority)) {
            lock.release(BotResourceLock.ResourceType.OFFHAND_SLOT, OWNER_ID);
            return false;
        }

        try {
            AutoShieldController.stopBlocking(context, state, player);
            if (state.isEatingNow()) {
                AutoEatController.stop(context, state, player);
                if (state.isEatingNow()) {
                    return false;
                }
            }

            // Stopping an inventory-swapped food session can move items between slots. Resolve
            // the desired stack only after restoration, not before it.
            var sourceInventoryIndex = findInventoryItem(player, desiredItem);
            if (sourceInventoryIndex < 0) {
                return false;
            }
            var sourceMenuSlot = sourceInventoryIndex < HOTBAR_SIZE
                ? sourceInventoryIndex + 36
                : sourceInventoryIndex;
            if (!InventoryClickHelper.moveToOffhand(gameMode, player, sourceMenuSlot, desiredItem)) {
                return false;
            }
            state.setOffhandSwapCooldown(SWAP_COOLDOWN_TICKS);
            return true;
        } finally {
            lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
            lock.release(BotResourceLock.ResourceType.OFFHAND_SLOT, OWNER_ID);
        }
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
        if (hasNearbyExplosionThreat(player) || AutoShieldController.hasIncomingFireball(player)) {
            return true;
        }
        return offhand.is(Items.SHIELD) && player.getCooldowns().isOnCooldown(Items.SHIELD);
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
            if (inventory.getItem(index).is(desiredItem)) {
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
