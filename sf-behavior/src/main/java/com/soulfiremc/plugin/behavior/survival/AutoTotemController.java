package com.soulfiremc.plugin.behavior.survival;

import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.server.bot.BotConnection;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.Items;

/** Keeps an available Totem of Undying in offhand slot 45 with a four-tick anti-spam cooldown. */
public final class AutoTotemController {
    private static final int INVENTORY_SIZE = 36;
    private static final int HOTBAR_SIZE = 9;
    private static final int SWAP_COOLDOWN_TICKS = 4;

    private AutoTotemController() {
    }

    /** @return true when a totem inventory operation took priority this tick. */
    public static boolean tick(BotConnection bot, BehaviorState state, LocalPlayer player) {
        state.tickTotemSwapCooldown();
        if (!state.autoTotem()
            || player.inventoryMenu.getSlot(InventoryClickHelper.OFFHAND_MENU_SLOT).getItem().is(Items.TOTEM_OF_UNDYING)
            || state.totemSwapCooldown() > 0) {
            return false;
        }

        var minecraft = bot.minecraft();
        var gameMode = minecraft == null ? null : minecraft.gameMode;
        if (gameMode == null) {
            return false;
        }

        var inventory = player.getInventory();
        var inventoryIndex = findTotem(inventory);
        if (inventoryIndex < 0 || player.hasContainerOpen() || !player.inventoryMenu.getCarried().isEmpty()) {
            return false;
        }

        if (state.isEatingNow()) {
            AutoEatController.stop(bot, state, player);
            if (state.isEatingNow()) {
                return false;
            }
            // Restoring an eaten item can move the displaced hotbar stack; resolve its slot again.
            inventoryIndex = findTotem(inventory);
            if (inventoryIndex < 0) {
                return false;
            }
        }

        // Inventory indices 0-8 map to menu slots 36-44; 9-35 already match their menu slots.
        var sourceMenuSlot = inventoryIndex < HOTBAR_SIZE
            ? inventoryIndex + 36
            : inventoryIndex;
        if (InventoryClickHelper.moveToOffhand(gameMode, player, sourceMenuSlot)) {
            state.setTotemSwapCooldown(SWAP_COOLDOWN_TICKS);
            return true;
        }
        return false;
    }

    private static int findTotem(net.minecraft.world.entity.player.Inventory inventory) {
        for (var inventoryIndex = 0; inventoryIndex < INVENTORY_SIZE; inventoryIndex++) {
            if (inventory.getItem(inventoryIndex).is(Items.TOTEM_OF_UNDYING)) {
                return inventoryIndex;
            }
        }
        return -1;
    }

    /** @return the inventory-menu slot used for offhand actions (45). */
    public static int offhandMenuSlot() {
        return InventoryClickHelper.OFFHAND_MENU_SLOT;
    }
}
