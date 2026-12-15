package com.soulfiremc.sfcore.api.context;

import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * A paced player-inventory operation. Each call to {@link #tick(BotContext)} emits zero or one
 * {@code handleContainerInput} packet, and every packet consumes the BotContext's global limiter.
 */
public final class PlayerInventoryTransaction implements GlobalInventoryLimiter.InventoryClickOperation {
    private final Mode mode;
    private final String ownerId;
    private final ActionPriority priority;
    private final BotResourceLock.ResourceType equipmentResource;
    private final int sourceMenuSlot;
    private final int destinationMenuSlot;
    private final int hotbarIndex;
    private final Item expectedSourceItem;
    private final Item expectedDestinationItem;
    private final ItemStack expectedSourceStack;
    private final ItemStack expectedDestinationStack;
    private final Item expectedHotbarItem;

    private Phase phase = Phase.OPEN_INVENTORY;
    private Consumer<Boolean> completionHandler;
    private Predicate<BotContext> precondition;
    private Runnable beforeInventoryOpen;
    private boolean beforeInventoryOpenRun;
    private boolean inventoryOpened;
    private boolean mainHandAcquired;
    private boolean equipmentResourceAcquired;
    private boolean failureRecovery;
    private boolean complete;
    private boolean succeeded;
    private boolean completionNotified;

    private PlayerInventoryTransaction(
        Mode mode,
        String ownerId,
        ActionPriority priority,
        BotResourceLock.ResourceType equipmentResource,
        int sourceMenuSlot,
        int destinationMenuSlot,
        int hotbarIndex,
        Item expectedSourceItem,
        Item expectedDestinationItem,
        ItemStack expectedSourceStack,
        ItemStack expectedDestinationStack,
        Item expectedHotbarItem
    ) {
        this.mode = Objects.requireNonNull(mode, "mode must not be null");
        this.ownerId = Objects.requireNonNull(ownerId, "ownerId must not be null");
        this.priority = Objects.requireNonNull(priority, "priority must not be null");
        if (ownerId.isBlank()) {
            throw new IllegalArgumentException("ownerId must not be blank");
        }
        this.equipmentResource = equipmentResource;
        this.sourceMenuSlot = sourceMenuSlot;
        this.destinationMenuSlot = destinationMenuSlot;
        this.hotbarIndex = hotbarIndex;
        this.expectedSourceItem = expectedSourceItem;
        this.expectedDestinationItem = expectedDestinationItem;
        this.expectedSourceStack = copy(expectedSourceStack);
        this.expectedDestinationStack = copy(expectedDestinationStack);
        this.expectedHotbarItem = expectedHotbarItem;
        validateSlots();
    }

    /** One quick-swap packet; source uses inventory-menu indices and hotbarIndex is 0..8. */
    public static PlayerInventoryTransaction swapWithHotbar(
        int sourceMenuSlot,
        int hotbarIndex,
        Item expectedHotbarItem,
        String ownerId,
        ActionPriority priority
    ) {
        return swapWithHotbar(sourceMenuSlot, hotbarIndex, null, null,
            expectedHotbarItem, ownerId, priority);
    }

    /** Quick-swap while protecting the selected source slot against intervening inventory changes. */
    public static PlayerInventoryTransaction swapWithHotbar(
        int sourceMenuSlot,
        int hotbarIndex,
        Item expectedSourceItem,
        ItemStack expectedSourceStack,
        Item expectedHotbarItem,
        String ownerId,
        ActionPriority priority
    ) {
        return new PlayerInventoryTransaction(
            Mode.HOTBAR_SWAP,
            ownerId,
            priority,
            null,
            sourceMenuSlot,
            -1,
            hotbarIndex,
            expectedSourceItem,
            null,
            expectedSourceStack,
            null,
            expectedHotbarItem);
    }

    /** Two or three paced pickup clicks to exchange slots and verify the item at the destination. */
    public static PlayerInventoryTransaction exchangeItem(
        int sourceMenuSlot,
        int destinationMenuSlot,
        Item expectedItem,
        String ownerId,
        ActionPriority priority,
        BotResourceLock.ResourceType equipmentResource
    ) {
        Objects.requireNonNull(expectedItem, "expectedItem must not be null");
        return new PlayerInventoryTransaction(
            Mode.EXCHANGE,
            ownerId,
            priority,
            equipmentResource,
            sourceMenuSlot,
            destinationMenuSlot,
            -1,
            expectedItem,
            expectedItem,
            null,
            null,
            null);
    }

    /** Exchanges two slots while checking source and destination stack identity/components. */
    public static PlayerInventoryTransaction exchangeStack(
        int sourceMenuSlot,
        int destinationMenuSlot,
        ItemStack expectedSource,
        ItemStack expectedDestination,
        String ownerId,
        ActionPriority priority,
        BotResourceLock.ResourceType equipmentResource
    ) {
        Objects.requireNonNull(expectedSource, "expectedSource must not be null");
        Objects.requireNonNull(expectedDestination, "expectedDestination must not be null");
        return new PlayerInventoryTransaction(
            Mode.EXCHANGE,
            ownerId,
            priority,
            equipmentResource,
            sourceMenuSlot,
            destinationMenuSlot,
            -1,
            null,
            null,
            expectedSource,
            expectedDestination,
            null);
    }

    public PlayerInventoryTransaction onComplete(Consumer<Boolean> handler) {
        if (complete) {
            throw new IllegalStateException("Cannot set a completion handler after completion");
        }
        completionHandler = Objects.requireNonNull(handler, "handler must not be null");
        return this;
    }

    /** Adds a tick-thread check evaluated before the operation opens the player inventory. */
    public PlayerInventoryTransaction onlyIf(Predicate<BotContext> condition) {
        if (complete || phase != Phase.OPEN_INVENTORY) {
            throw new IllegalStateException("Cannot set a precondition after an inventory operation has started");
        }
        precondition = Objects.requireNonNull(condition, "condition must not be null");
        return this;
    }

    /** Runs once on the Bot tick thread after the action locks are acquired and before opening inventory. */
    public PlayerInventoryTransaction beforeInventoryOpen(Runnable action) {
        if (complete || phase != Phase.OPEN_INVENTORY) {
            throw new IllegalStateException("Cannot set an inventory-open action after the operation has started");
        }
        beforeInventoryOpen = Objects.requireNonNull(action, "action must not be null");
        return this;
    }

    public boolean isComplete() {
        return complete;
    }

    public boolean succeeded() {
        return complete && succeeded;
    }

    @Override
    public boolean tick(BotContext context) {
        if (complete) {
            return true;
        }
        if (context == null || context.isClosed()) {
            finish(context, false);
            return true;
        }
        var connection = context.connection();
        var minecraft = connection.minecraft();
        var player = minecraft == null ? null : minecraft.player;
        var gameMode = minecraft == null ? null : minecraft.gameMode;
        if (player == null || gameMode == null) {
            return false;
        }
        if (phase == Phase.OPEN_INVENTORY && precondition != null && !precondition.test(context)) {
            finish(context, false);
            return true;
        }
        if (!acquireActionResources(context)) {
            return false;
        }

        if (phase == Phase.OPEN_INVENTORY) {
            if (player.hasContainerOpen() || !player.inventoryMenu.getCarried().isEmpty()) {
                finish(context, false);
                return true;
            }
            if (!validateMenuSlots(player)) {
                finish(context, false);
                return true;
            }
            if (!beforeInventoryOpenRun && beforeInventoryOpen != null) {
                beforeInventoryOpen.run();
                beforeInventoryOpenRun = true;
            }
            player.sendOpenInventory();
            inventoryOpened = true;
            phase = mode == Mode.HOTBAR_SWAP ? Phase.HOTBAR_SWAP : Phase.PICKUP_SOURCE;
            return false;
        }

        // If another screen opens during a multi-click exchange, wait rather than redirecting
        // the pending cursor stack into the wrong menu.
        if (player.hasContainerOpen()) {
            return false;
        }

        return switch (phase) {
            case HOTBAR_SWAP -> swapWithHotbar(context, player, gameMode);
            case PICKUP_SOURCE -> clickPickup(context, player, gameMode, sourceMenuSlot, Phase.PICKUP_DESTINATION);
            case PICKUP_DESTINATION -> pickupDestination(context, player, gameMode);
            case RECOVER_CURSOR -> recoverCursor(context, player, gameMode);
            case OPEN_INVENTORY -> false;
            case COMPLETE -> true;
        };
    }

    @Override
    public boolean onFailure(BotContext context, Throwable failure) {
        if (complete || context == null || context.isClosed() || !inventoryOpened) {
            finish(context, false);
            return false;
        }
        var player = playerFor(context);
        if (player != null && !player.inventoryMenu.getCarried().isEmpty()) {
            failureRecovery = true;
            phase = Phase.RECOVER_CURSOR;
            return true;
        }
        finish(context, false);
        return false;
    }

    @Override
    public String description() {
        return mode == Mode.HOTBAR_SWAP ? "hotbar inventory swap" : "player inventory slot exchange";
    }

    private boolean swapWithHotbar(BotContext context, LocalPlayer player, MultiPlayerGameMode gameMode) {
        if (!validateMenuSlots(player)) {
            finish(context, false);
            return true;
        }
        if (!context.canPerformInventoryClick()) {
            return false;
        }
        gameMode.handleContainerInput(
            player.inventoryMenu.containerId,
            sourceMenuSlot,
            hotbarIndex,
            ContainerInput.SWAP,
            player);
        var hotbarMenuSlot = 36 + hotbarIndex;
        var matches = expectedHotbarItem == null
            || player.inventoryMenu.getSlot(hotbarMenuSlot).getItem().is(expectedHotbarItem);
        finish(context, matches);
        return true;
    }

    private boolean clickPickup(
        BotContext context,
        LocalPlayer player,
        MultiPlayerGameMode gameMode,
        int menuSlot,
        Phase nextPhase
    ) {
        if (!context.canPerformInventoryClick()) {
            return false;
        }
        gameMode.handleContainerInput(
            player.inventoryMenu.containerId,
            menuSlot,
            0,
            ContainerInput.PICKUP,
            player);
        phase = nextPhase;
        return false;
    }

    private boolean pickupDestination(BotContext context, LocalPlayer player, MultiPlayerGameMode gameMode) {
        if (!context.canPerformInventoryClick()) {
            return false;
        }
        gameMode.handleContainerInput(
            player.inventoryMenu.containerId,
            destinationMenuSlot,
            0,
            ContainerInput.PICKUP,
            player);
        if (!player.inventoryMenu.getCarried().isEmpty()) {
            phase = Phase.RECOVER_CURSOR;
            return false;
        }
        finish(context, destinationMatches(player));
        return true;
    }

    private boolean recoverCursor(BotContext context, LocalPlayer player, MultiPlayerGameMode gameMode) {
        if (player.inventoryMenu.getCarried().isEmpty()) {
            finish(context, destinationMatches(player));
            return true;
        }
        if (!context.canPerformInventoryClick()) {
            return false;
        }
        gameMode.handleContainerInput(
            player.inventoryMenu.containerId,
            sourceMenuSlot,
            0,
            ContainerInput.PICKUP,
            player);
        var cursorEmpty = player.inventoryMenu.getCarried().isEmpty();
        finish(context, cursorEmpty && !failureRecovery && destinationMatches(player));
        return true;
    }

    private boolean acquireActionResources(BotContext context) {
        var lock = context.resourceLock();
        if (!lock.tryAcquire(BotResourceLock.ResourceType.MAIN_HAND_ACTION, ownerId, priority)) {
            return false;
        }
        mainHandAcquired = true;
        if (equipmentResource == null) {
            return true;
        }
        if (lock.tryAcquire(equipmentResource, ownerId, priority)) {
            equipmentResourceAcquired = true;
            return true;
        }
        lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, ownerId);
        mainHandAcquired = false;
        return false;
    }

    private boolean validateMenuSlots(LocalPlayer player) {
        var source = player.inventoryMenu.getSlot(sourceMenuSlot);
        if (!source.mayPickup(player)) {
            return false;
        }
        var sourceStack = source.getItem();
        if (mode == Mode.HOTBAR_SWAP) {
            return (expectedSourceItem == null || sourceStack.is(expectedSourceItem))
                && (expectedSourceStack == null || ItemStack.matches(sourceStack, expectedSourceStack));
        }
        var destination = player.inventoryMenu.getSlot(destinationMenuSlot);
        if (!destination.mayPickup(player) || !destination.mayPlace(source.getItem())) {
            return false;
        }
        var destinationStack = destination.getItem();
        if (!source.mayPlace(destinationStack)) {
            return false;
        }
        if (expectedSourceItem != null && !sourceStack.is(expectedSourceItem)) {
            return false;
        }
        if (expectedSourceStack != null && !ItemStack.matches(sourceStack, expectedSourceStack)) {
            return false;
        }
        if (expectedDestinationStack != null
            && !ItemStack.matches(destinationStack, expectedDestinationStack)) {
            return false;
        }
        return true;
    }

    private boolean destinationMatches(LocalPlayer player) {
        var source = player.inventoryMenu.getSlot(sourceMenuSlot).getItem();
        var destination = player.inventoryMenu.getSlot(destinationMenuSlot).getItem();
        if (expectedDestinationItem != null && !destination.is(expectedDestinationItem)) {
            return false;
        }
        if (expectedSourceItem != null && !destination.is(expectedSourceItem)) {
            return false;
        }
        if (expectedSourceStack != null && !ItemStack.matches(destination, expectedSourceStack)) {
            return false;
        }
        return expectedDestinationStack == null || ItemStack.matches(source, expectedDestinationStack);
    }

    private void finish(BotContext context, boolean success) {
        if (complete) {
            return;
        }
        complete = true;
        succeeded = success;
        phase = Phase.COMPLETE;
        LocalPlayer player = null;
        if (context != null && !context.isClosed()) {
            try {
                player = playerFor(context);
            } catch (IllegalStateException closedDuringFinish) {
                succeeded = false;
            }
        }
        Throwable closeFailure = null;
        try {
            if (inventoryOpened && player != null) {
                inventoryOpened = false;
                player.closeContainer();
            }
        } catch (Throwable failure) {
            closeFailure = failure;
            succeeded = false;
        } finally {
            if (context != null && !context.isClosed()) {
                var lock = context.resourceLock();
                if (equipmentResourceAcquired) {
                    lock.release(equipmentResource, ownerId);
                    equipmentResourceAcquired = false;
                }
                if (mainHandAcquired) {
                    lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, ownerId);
                    mainHandAcquired = false;
                }
            }
        }
        if (!completionNotified && completionHandler != null) {
            completionNotified = true;
            completionHandler.accept(succeeded);
        }
        if (closeFailure instanceof RuntimeException runtimeFailure) {
            throw runtimeFailure;
        }
        if (closeFailure instanceof Error errorFailure) {
            throw errorFailure;
        }
        if (closeFailure != null) {
            throw new IllegalStateException("Failed to close the player inventory after a paced transaction", closeFailure);
        }
    }

    private static LocalPlayer playerFor(BotContext context) {
        var minecraft = context.connection().minecraft();
        return minecraft == null ? null : minecraft.player;
    }

    private void validateSlots() {
        if (sourceMenuSlot < 0 || sourceMenuSlot > 44) {
            throw new IllegalArgumentException("sourceMenuSlot must be between 0 and 44");
        }
        if (mode == Mode.HOTBAR_SWAP) {
            if (hotbarIndex < 0 || hotbarIndex > 8) {
                throw new IllegalArgumentException("hotbarIndex must be between 0 and 8");
            }
            return;
        }
        if (destinationMenuSlot < 0 || destinationMenuSlot > 45 || sourceMenuSlot == destinationMenuSlot) {
            throw new IllegalArgumentException("destinationMenuSlot must be between 0 and 45 and differ from source");
        }
    }

    private static ItemStack copy(ItemStack stack) {
        return stack == null ? null : stack.copy();
    }

    private enum Mode {
        HOTBAR_SWAP,
        EXCHANGE
    }

    private enum Phase {
        OPEN_INVENTORY,
        HOTBAR_SWAP,
        PICKUP_SOURCE,
        PICKUP_DESTINATION,
        RECOVER_CURSOR,
        COMPLETE
    }
}
