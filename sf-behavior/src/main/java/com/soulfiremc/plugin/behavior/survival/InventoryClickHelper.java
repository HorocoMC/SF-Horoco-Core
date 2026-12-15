package com.soulfiremc.plugin.behavior.survival;

import com.soulfiremc.sfcore.api.context.ActionPriority;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotResourceLock;
import com.soulfiremc.sfcore.api.context.PlayerInventoryTransaction;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Submits player-inventory work to the per-Bot paced transaction queue. */
public final class InventoryClickHelper {
    public static final int OFFHAND_MENU_SLOT = 45;

    private InventoryClickHelper() {
    }

    /** Queues a single SWAP input with the Bot's globally shared click limiter. */
    public static boolean swapWithHotbar(
        BotContext context,
        int sourceMenuSlot,
        int hotbarIndex,
        Item expectedHotbarItem,
        String ownerId,
        ActionPriority priority,
        Consumer<Boolean> completion,
        Predicate<BotContext> precondition
    ) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.isClosed()) {
            return false;
        }
        var transaction = PlayerInventoryTransaction.swapWithHotbar(
            sourceMenuSlot, hotbarIndex, expectedHotbarItem, ownerId, priority);
        if (completion != null) {
            transaction.onComplete(completion);
        }
        if (precondition != null) {
            transaction.onlyIf(precondition);
        }
        return context.inventoryLimiter().enqueue(transaction);
    }

    /** Queues an exchange and checks the expected item at the destination when it completes. */
    public static boolean exchangeMenuSlots(
        BotContext context,
        int sourceMenuSlot,
        int destinationMenuSlot,
        Item expectedItem,
        String ownerId,
        ActionPriority priority,
        BotResourceLock.ResourceType equipmentResource,
        Consumer<Boolean> completion,
        Predicate<BotContext> precondition
    ) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.isClosed() || expectedItem == null) {
            return false;
        }
        var transaction = PlayerInventoryTransaction.exchangeItem(
            sourceMenuSlot, destinationMenuSlot, expectedItem, ownerId, priority, equipmentResource);
        if (completion != null) {
            transaction.onComplete(completion);
        }
        if (precondition != null) {
            transaction.onlyIf(precondition);
        }
        return context.inventoryLimiter().enqueue(transaction);
    }

    /** Queues an exchange guarded by both pre-operation stack snapshots. */
    public static boolean exchangeStacks(
        BotContext context,
        int sourceMenuSlot,
        int destinationMenuSlot,
        ItemStack expectedSource,
        ItemStack expectedDestination,
        String ownerId,
        ActionPriority priority,
        BotResourceLock.ResourceType equipmentResource,
        Consumer<Boolean> completion,
        Predicate<BotContext> precondition,
        Runnable beforeInventoryOpen
    ) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(expectedSource, "expectedSource must not be null");
        Objects.requireNonNull(expectedDestination, "expectedDestination must not be null");
        if (context.isClosed()) {
            return false;
        }
        var transaction = PlayerInventoryTransaction.exchangeStack(
            sourceMenuSlot,
            destinationMenuSlot,
            expectedSource,
            expectedDestination,
            ownerId,
            priority,
            equipmentResource);
        if (completion != null) {
            transaction.onComplete(completion);
        }
        if (precondition != null) {
            transaction.onlyIf(precondition);
        }
        if (beforeInventoryOpen != null) {
            transaction.beforeInventoryOpen(beforeInventoryOpen);
        }
        return context.inventoryLimiter().enqueue(transaction);
    }
}
