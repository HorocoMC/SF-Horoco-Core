package com.soulfiremc.plugin.behavior.survival;

import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Items;

/** Paced inventory clicks using the menu-input API exposed by SoulFire 2.10.10's MC 26.3 host. */
public final class InventoryClickHelper {
    public static final int OFFHAND_MENU_SLOT = 45;

    private InventoryClickHelper() {
    }

    /** Swaps a menu slot with one of the Bot's selected hotbar indices. */
    public static boolean swapWithHotbar(
        MultiPlayerGameMode gameMode,
        LocalPlayer player,
        int sourceMenuSlot,
        int hotbarIndex
    ) {
        if (gameMode == null || player == null || sourceMenuSlot < 0 || sourceMenuSlot > 44
            || hotbarIndex < 0 || hotbarIndex > 8 || !canOpenPlayerInventory(player)) {
            return false;
        }

        player.sendOpenInventory();
        try {
            gameMode.handleContainerInput(
                player.inventoryMenu.containerId,
                sourceMenuSlot,
                hotbarIndex,
                ContainerInput.SWAP,
                player);
            return true;
        } finally {
            player.closeContainer();
        }
    }

    /** Moves a totem to offhand menu slot 45 and returns any displaced offhand item to its source. */
    public static boolean moveToOffhand(
        MultiPlayerGameMode gameMode,
        LocalPlayer player,
        int sourceMenuSlot
    ) {
        if (gameMode == null || player == null || sourceMenuSlot < 0 || sourceMenuSlot > 44
            || !canOpenPlayerInventory(player)) {
            return false;
        }

        player.sendOpenInventory();
        try {
            click(gameMode, player, sourceMenuSlot);
            click(gameMode, player, OFFHAND_MENU_SLOT);
            if (!player.inventoryMenu.getCarried().isEmpty()) {
                click(gameMode, player, sourceMenuSlot);
            }
            return player.inventoryMenu.getCarried().isEmpty()
                && player.inventoryMenu.getSlot(OFFHAND_MENU_SLOT).getItem().is(Items.TOTEM_OF_UNDYING);
        } finally {
            player.closeContainer();
        }
    }

    /** Local name kept for call-site clarity; uses the host's modern handleContainerInput API. */
    public static void handleInventoryMouseClick(
        MultiPlayerGameMode gameMode,
        LocalPlayer player,
        int slot,
        int button,
        ContainerInput input
    ) {
        gameMode.handleContainerInput(player.inventoryMenu.containerId, slot, button, input, player);
    }

    private static void click(MultiPlayerGameMode gameMode, LocalPlayer player, int slot) {
        handleInventoryMouseClick(gameMode, player, slot, 0, ContainerInput.PICKUP);
    }

    private static boolean canOpenPlayerInventory(LocalPlayer player) {
        return !player.hasContainerOpen() && player.inventoryMenu.getCarried().isEmpty();
    }
}
