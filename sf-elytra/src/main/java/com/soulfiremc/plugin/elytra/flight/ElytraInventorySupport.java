package com.soulfiremc.plugin.elytra.flight;

import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;

/** Paced player-inventory operations using the host's MC 26.3 handleContainerInput API. */
final class ElytraInventorySupport {
    private ElytraInventorySupport() {
    }

    static boolean exchangeMenuSlots(
        MultiPlayerGameMode gameMode,
        LocalPlayer player,
        int sourceMenuSlot,
        int destinationMenuSlot,
        ItemStack expectedDestination
    ) {
        if (gameMode == null || player == null || expectedDestination == null
            || sourceMenuSlot < 0 || sourceMenuSlot > 44
            || destinationMenuSlot < 0 || destinationMenuSlot > 45
            || sourceMenuSlot == destinationMenuSlot || !canOpenPlayerInventory(player)) {
            return false;
        }

        player.sendOpenInventory();
        try {
            click(gameMode, player, sourceMenuSlot);
            click(gameMode, player, destinationMenuSlot);
            if (!player.inventoryMenu.getCarried().isEmpty()) {
                click(gameMode, player, sourceMenuSlot);
            }
            return player.inventoryMenu.getCarried().isEmpty()
                && ItemStack.matches(player.inventoryMenu.getSlot(destinationMenuSlot).getItem(), expectedDestination);
        } finally {
            player.closeContainer();
        }
    }

    static boolean swapWithHotbar(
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

    private static void click(MultiPlayerGameMode gameMode, LocalPlayer player, int slot) {
        gameMode.handleContainerInput(
            player.inventoryMenu.containerId,
            slot,
            0,
            ContainerInput.PICKUP,
            player);
    }

    private static boolean canOpenPlayerInventory(LocalPlayer player) {
        return !player.hasContainerOpen() && player.inventoryMenu.getCarried().isEmpty();
    }
}
