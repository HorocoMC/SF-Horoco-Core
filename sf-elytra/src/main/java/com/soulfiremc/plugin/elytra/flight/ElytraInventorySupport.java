package com.soulfiremc.plugin.elytra.flight;

import com.soulfiremc.sfcore.api.context.ActionPriority;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotResourceLock;
import com.soulfiremc.sfcore.api.context.PlayerInventoryTransaction;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.function.Consumer;
import java.util.function.Predicate;

/** Elytra inventory queue adapters; every click is paced by the shared BotContext limiter. */
final class ElytraInventorySupport {
    private ElytraInventorySupport() {
    }

    static boolean exchangeStacks(
        BotContext context,
        int sourceMenuSlot,
        int destinationMenuSlot,
        ItemStack expectedSource,
        ItemStack expectedDestination,
        String ownerId,
        ActionPriority priority,
        BotResourceLock.ResourceType resource,
        Consumer<Boolean> completion,
        Predicate<BotContext> precondition,
        Runnable beforeInventoryOpen
    ) {
        if (context == null || context.isClosed()) {
            return false;
        }
        var transaction = PlayerInventoryTransaction.exchangeStack(
            sourceMenuSlot,
            destinationMenuSlot,
            expectedSource,
            expectedDestination,
            ownerId,
            priority,
            resource);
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

    static boolean swapWithHotbar(
        BotContext context,
        int sourceMenuSlot,
        int hotbarIndex,
        Item expectedSourceItem,
        ItemStack expectedSourceStack,
        Item expectedHotbarItem,
        String ownerId,
        ActionPriority priority,
        Consumer<Boolean> completion,
        Predicate<BotContext> precondition,
        Runnable beforeInventoryOpen
    ) {
        if (context == null || context.isClosed()) {
            return false;
        }
        var transaction = PlayerInventoryTransaction.swapWithHotbar(
            sourceMenuSlot,
            hotbarIndex,
            expectedSourceItem,
            expectedSourceStack,
            expectedHotbarItem,
            ownerId,
            priority);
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
