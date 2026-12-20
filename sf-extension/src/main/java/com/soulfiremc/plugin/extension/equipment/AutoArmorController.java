package com.soulfiremc.plugin.extension.equipment;

import com.soulfiremc.plugin.extension.state.ExtensionState;
import com.soulfiremc.sfcore.api.context.ActionPriority;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotResourceLock;
import com.soulfiremc.sfcore.api.context.PlayerInventoryTransaction;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Equips better armor through sf-core's paced inventory transaction queue. Every click is
 * throttled by {@code GlobalInventoryLimiter} and guarded by the inventory menu state id.
 */
public final class AutoArmorController {
    private static final String OWNER_ID = "sf-extension:auto-armor";
    private static final int EQUIP_COOLDOWN_TICKS = 4;
    private static final int INVENTORY_SIZE = 36;
    private static final int HOTBAR_SIZE = 9;
    private static final int MENU_SLOT_OFFSET = 36;
    private static final EquipmentSlot[] ARMOR_SLOTS = {
        EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };
    private static final int[] ARMOR_MENU_SLOTS = {5, 6, 7, 8};

    private AutoArmorController() {
    }

    /** Runs from the owning Bot's serialized tick callback. */
    public static void tick(BotContext context, ExtensionState state, LocalPlayer player) {
        if (context == null || state == null || player == null || context.isClosed()
            || !state.autoArmorEnabled() || state.armorCooldownTicks() > 0 || state.armorSwapPending()
            || player.hasContainerOpen() || !player.inventoryMenu.getCarried().isEmpty()) {
            return;
        }
        for (var index = 0; index < ARMOR_SLOTS.length; index++) {
            var slot = ARMOR_SLOTS[index];
            var current = player.getItemBySlot(slot);
            if (slot == EquipmentSlot.CHEST && current.is(Items.ELYTRA)) {
                // The Elytra plugin owns the chest slot while a glider is worn.
                continue;
            }
            var sourceInventorySlot = findBestArmor(player, slot, ArmorScoring.score(current, slot));
            if (sourceInventorySlot < 0) {
                continue;
            }
            if (queueEquip(context, state, player, slot, ARMOR_MENU_SLOTS[index], sourceInventorySlot)) {
                return;
            }
        }
    }

    private static int findBestArmor(LocalPlayer player, EquipmentSlot slot, double currentScore) {
        var inventory = player.getInventory();
        var bestSlot = -1;
        var bestScore = currentScore;
        for (var index = 0; index < INVENTORY_SIZE; index++) {
            var stack = inventory.getItem(index);
            if (slot != ArmorScoring.equippableSlot(stack)) {
                continue;
            }
            if (slot == EquipmentSlot.CHEST && stack.is(Items.ELYTRA)) {
                continue;
            }
            var score = ArmorScoring.score(stack, slot);
            if (score > bestScore) {
                bestScore = score;
                bestSlot = index;
            }
        }
        return bestSlot;
    }

    private static boolean queueEquip(
        BotContext context,
        ExtensionState state,
        LocalPlayer player,
        EquipmentSlot slot,
        int destinationMenuSlot,
        int sourceInventorySlot
    ) {
        var sourceMenuSlot = sourceInventorySlot < HOTBAR_SIZE
            ? sourceInventorySlot + MENU_SLOT_OFFSET
            : sourceInventorySlot;
        if (!player.inventoryMenu.getSlot(sourceMenuSlot).mayPickup(player)
            || !player.inventoryMenu.getSlot(destinationMenuSlot).mayPickup(player)) {
            return false;
        }
        var expectedSource = player.inventoryMenu.getSlot(sourceMenuSlot).getItem().copy();
        var expectedDestination = player.inventoryMenu.getSlot(destinationMenuSlot).getItem().copy();
        var expectedStateId = player.inventoryMenu.getStateId();
        if (!state.markArmorSwapPending()) {
            return false;
        }
        var transaction = PlayerInventoryTransaction.exchangeStack(
            sourceMenuSlot,
            destinationMenuSlot,
            expectedSource,
            expectedDestination,
            OWNER_ID,
            ActionPriority.COMBAT_FOLLOW,
            slot == EquipmentSlot.CHEST ? BotResourceLock.ResourceType.CHEST_SLOT : null);
        transaction.onlyIf(tickContext -> {
            if (state.isDisposed() || !state.armorSwapPending()) {
                return false;
            }
            var tickPlayer = playerFor(tickContext);
            return tickPlayer != null
                && tickPlayer.inventoryMenu.getStateId() == expectedStateId
                && !tickPlayer.hasContainerOpen()
                && tickPlayer.inventoryMenu.getCarried().isEmpty()
                && ItemStack.matches(tickPlayer.inventoryMenu.getSlot(sourceMenuSlot).getItem(), expectedSource)
                && ItemStack.matches(tickPlayer.inventoryMenu.getSlot(destinationMenuSlot).getItem(), expectedDestination);
        });
        transaction.onComplete(success -> {
            state.setArmorSwapPending(false);
            if (success && !context.isClosed() && !state.isDisposed()) {
                state.setArmorCooldownTicks(EQUIP_COOLDOWN_TICKS);
            }
        });
        if (!context.inventoryLimiter().enqueue(transaction)) {
            state.setArmorSwapPending(false);
            return false;
        }
        return true;
    }

    private static LocalPlayer playerFor(BotContext context) {
        var minecraft = context.connection().minecraft();
        return minecraft == null ? null : minecraft.player;
    }
}