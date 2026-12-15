package com.soulfiremc.plugin.behavior.survival;

import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.server.bot.BotConnection;
import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.context.ActionPriority;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotResourceLock;
import com.soulfiremc.sfcore.api.context.PlayerInventoryTransaction;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.item.DataComponents;
import net.minecraft.world.item.consume_effects.ApplyStatusEffectsConsumeEffect;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Food use with tick-thread inventory swaps and strict exclusion against shield use. */
public final class AutoEatController {
    private static final int INVENTORY_SIZE = 36;
    private static final int HOTBAR_SIZE = 9;
    private static final int HUNGER_THRESHOLD = 16;
    private static final float HEALTH_THRESHOLD = 12.0F;
    private static final String OWNER_ID = "sf-behavior:auto-eat";

    private AutoEatController() {
    }

    /** Compatibility overload; all work is queued onto the Bot's tick thread. */
    @Deprecated(forRemoval = false)
    public static void tick(BotConnection bot, BehaviorState state, LocalPlayer player) {
        if (bot == null || state == null) {
            return;
        }
        var context = CoreAPI.getBotContext(bot);
        context.enqueueTask(tickContext -> {
            var minecraft = tickContext.connection().minecraft();
            tick(tickContext, state, minecraft == null ? null : minecraft.player);
        });
    }

    /** Runs only from the owning Bot's serialized tick callback. */
    public static void tick(BotContext context, BehaviorState state, LocalPlayer player) {
        if (context == null || context.isClosed() || state == null || state.isDisposed() || player == null) {
            return;
        }
        if (state.isEatingSwapPending() || state.isEatingRestorePending() || state.isOffhandSwapPending()) {
            return;
        }

        var bot = context.connection();
        var lock = context.resourceLock();
        var minecraft = bot.minecraft();
        var options = minecraft == null ? null : minecraft.options;
        var useKey = options == null ? null : options.keyUse;
        if (useKey == null || minecraft.gameMode == null) {
            if (state.isEatingNow()) {
                stopOnTick(context, state, player);
            }
            return;
        }

        if (state.isEatingNow()) {
            if (!lock.tryAcquire(
                BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID, ActionPriority.EAT_FOOD)) {
                return;
            }
            if (!state.autoEat() || !needsFood(player) || !player.isUsingItem()) {
                stopOnTick(context, state, player);
                return;
            }
            var foodSlot = state.eatingFoodSlot();
            var inventory = player.getInventory();
            var hungerAllowsNormalFood = player.getFoodData().getFoodLevel() <= HUNGER_THRESHOLD;
            if (foodSlot >= 0 && foodSlot < HOTBAR_SIZE
                && isSafeFood(inventory.getItem(foodSlot), hungerAllowsNormalFood)) {
                inventory.setSelectedSlot(foodSlot);
                useKey.setDown(true);
                return;
            }
            stopOnTick(context, state, player);
            return;
        }

        if (!state.autoEat() || !needsFood(player)
            || player.isUsingItem() || useKey.isDown()
            || player.hasContainerOpen() || !player.inventoryMenu.getCarried().isEmpty()
            || !lock.tryAcquire(
                BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID, ActionPriority.EAT_FOOD)) {
            lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
            return;
        }

        // Blocking is released before a food session starts. AutoShieldController also checks
        // both the live and queued eating states, so it cannot re-enter during an inventory swap.
        AutoShieldController.stopBlocking(context, state, player);
        var inventory = player.getInventory();
        var hungerAllowsNormalFood = player.getFoodData().getFoodLevel() <= HUNGER_THRESHOLD;
        var inventorySlot = findSafeFood(inventory, hungerAllowsNormalFood);
        if (inventorySlot < 0) {
            lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
            return;
        }

        var previousHotbarSlot = inventory.getSelectedSlot();
        var foodHotbarSlot = inventorySlot < HOTBAR_SIZE ? inventorySlot : previousHotbarSlot;
        var sourceMenuSlot = inventorySlot < HOTBAR_SIZE ? -1 : inventorySlot;
        var foodWasSwapped = inventorySlot >= HOTBAR_SIZE;
        var wasUseKeyDown = useKey.isDown();
        if (!foodWasSwapped) {
            beginFoodUse(context, state, player, useKey, previousHotbarSlot,
                foodHotbarSlot, -1, false, wasUseKeyDown);
            return;
        }

        if (!state.markEatingSwapPending()) {
            lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
            return;
        }
        var expectedFoodStack = inventory.getItem(inventorySlot).copy();
        var expectedFood = expectedFoodStack.getItem();
        var transaction = PlayerInventoryTransaction.swapWithHotbar(
            sourceMenuSlot,
            foodHotbarSlot,
            expectedFood,
            expectedFoodStack,
            expectedFood,
            OWNER_ID,
            ActionPriority.EAT_FOOD);
        transaction.onlyIf(tickContext -> !state.isDisposed()
            && state.isEatingSwapPending()
            && state.autoEat()
            && needsFood(player)
            && !player.isUsingItem()
            && !player.hasContainerOpen()
            && player.inventoryMenu.getCarried().isEmpty());
        transaction.onComplete(success -> {
            state.setEatingSwapPending(false);
            if (context.isClosed() || state.isDisposed()) {
                return;
            }
            if (success) {
                var currentMinecraft = context.connection().minecraft();
                var currentPlayer = currentMinecraft == null ? null : currentMinecraft.player;
                var currentOptions = currentMinecraft == null ? null : currentMinecraft.options;
                var currentUseKey = currentOptions == null ? null : currentOptions.keyUse;
                if (currentPlayer != null && currentUseKey != null && currentMinecraft.gameMode != null
                    && state.autoEat() && needsFood(currentPlayer)) {
                    if (context.resourceLock().tryAcquire(
                        BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID, ActionPriority.EAT_FOOD)) {
                        beginFoodUse(context, state, currentPlayer, currentUseKey,
                            previousHotbarSlot, foodHotbarSlot, sourceMenuSlot, true, wasUseKeyDown);
                        if (state.isEatingNow()) {
                            return;
                        }
                    }
                }

                // The item was swapped into the hotbar but no longer needs to be eaten. Create a
                // short restoration session so the same paced global limiter returns it safely.
                var currentMinecraft = context.connection().minecraft();
                var currentPlayer = currentMinecraft == null ? null : currentMinecraft.player;
                if (currentPlayer != null
                    && state.beginEating(previousHotbarSlot, foodHotbarSlot, sourceMenuSlot, true, wasUseKeyDown)) {
                    stopOnTick(context, state, currentPlayer);
                }
            }
        });
        if (!context.inventoryLimiter().enqueue(transaction)) {
            state.setEatingSwapPending(false);
            lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
        }
    }

    /** Compatibility overload; stop and restoration are serialized on the Bot tick thread. */
    @Deprecated(forRemoval = false)
    public static void stop(BotConnection bot, BehaviorState state, LocalPlayer player) {
        if (bot == null || state == null) {
            return;
        }
        var context = CoreAPI.getBotContext(bot);
        context.enqueueTask(tickContext -> {
            var minecraft = tickContext.connection().minecraft();
            stopOnTick(tickContext, state, minecraft == null ? null : minecraft.player);
        });
    }

    /** Stops food use; any inventory restoration remains paced through BotContext.inventoryLimiter(). */
    public static void stop(BotContext context, BehaviorState state, LocalPlayer player) {
        stopOnTick(context, state, player);
    }

    private static void stopOnTick(BotContext context, BehaviorState state, LocalPlayer player) {
        var lock = context == null ? null : context.resourceLock();
        if (state == null || !state.isEatingNow()) {
            if (lock != null) {
                lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
            }
            return;
        }
        if (state.isEatingRestorePending()) {
            return;
        }

        var bot = context == null || context.isClosed() ? null : context.connection();
        var foodSlot = state.eatingFoodSlot();
        var sourceMenuSlot = state.eatingSourceMenuSlot();
        var foodWasSwapped = state.eatingFoodWasSwapped();
        var wasUseKeyDown = state.previousUseKeyDown();
        var restoreSlot = state.previousHotbarSlot();

        var minecraft = bot == null ? null : bot.minecraft();
        var options = minecraft == null ? null : minecraft.options;
        if (options != null && options.keyUse != null) {
            options.keyUse.setDown(wasUseKeyDown);
        }
        if (player == null) {
            state.finishEating();
            if (lock != null) {
                lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
            }
            return;
        }

        var gameMode = minecraft == null ? null : minecraft.gameMode;
        if (!wasUseKeyDown && gameMode != null && player.isUsingItem()
            && player.getUsedItemHand() == InteractionHand.MAIN_HAND) {
            gameMode.releaseUsingItem(player);
        }

        var inventory = player.getInventory();
        if (foodSlot >= 0 && foodSlot < HOTBAR_SIZE) {
            inventory.setSelectedSlot(foodSlot);
        }
        if (foodWasSwapped) {
            if (sourceMenuSlot < 0 || sourceMenuSlot > 35 || gameMode == null
                || !state.markEatingRestorePending()) {
                if (restoreSlot >= 0 && restoreSlot < HOTBAR_SIZE) {
                    inventory.setSelectedSlot(restoreSlot);
                }
                if (lock != null) {
                    lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
                }
                return; // Keep metadata and retry after the blocking condition clears.
            }

            var displacedHotbarStack = player.inventoryMenu.getSlot(sourceMenuSlot).getItem().copy();
            var displacedHotbarItem = displacedHotbarStack.isEmpty() ? null : displacedHotbarStack.getItem();
            var transaction = PlayerInventoryTransaction.swapWithHotbar(
                sourceMenuSlot,
                foodSlot,
                displacedHotbarItem,
                displacedHotbarStack,
                displacedHotbarItem,
                OWNER_ID,
                ActionPriority.EAT_FOOD);
            transaction.onlyIf(tickContext -> !state.isDisposed()
                && state.isEatingNow()
                && state.isEatingRestorePending()
                && !player.hasContainerOpen()
                && player.inventoryMenu.getCarried().isEmpty());
            transaction.onComplete(success -> {
                state.setEatingRestorePending(false);
                if (context == null || context.isClosed() || state.isDisposed()) {
                    return;
                }
                if (!success) {
                    return;
                }
                var currentMinecraft = context.connection().minecraft();
                var currentPlayer = currentMinecraft == null ? null : currentMinecraft.player;
                if (currentPlayer != null && restoreSlot >= 0 && restoreSlot < HOTBAR_SIZE) {
                    currentPlayer.getInventory().setSelectedSlot(restoreSlot);
                }
                state.finishEating();
                context.resourceLock().release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
            });
            if (!context.inventoryLimiter().enqueue(transaction)) {
                state.setEatingRestorePending(false);
            }
            if (lock != null) {
                lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
            }
            return;
        }

        if (restoreSlot >= 0 && restoreSlot < HOTBAR_SIZE) {
            inventory.setSelectedSlot(restoreSlot);
        }
        state.finishEating();
        if (lock != null) {
            lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
        }
    }

    private static void beginFoodUse(
        BotContext context,
        BehaviorState state,
        LocalPlayer player,
        net.minecraft.client.KeyMapping useKey,
        int previousHotbarSlot,
        int foodHotbarSlot,
        int sourceMenuSlot,
        boolean foodWasSwapped,
        boolean wasUseKeyDown
    ) {
        if (!state.beginEating(previousHotbarSlot, foodHotbarSlot,
            sourceMenuSlot, foodWasSwapped, wasUseKeyDown)) {
            if (foodWasSwapped) {
                state.beginEating(previousHotbarSlot, foodHotbarSlot,
                    sourceMenuSlot, true, wasUseKeyDown);
                stopOnTick(context, state, player);
            }
            return;
        }
        player.getInventory().setSelectedSlot(foodHotbarSlot);
        useKey.setDown(true);
        var minecraft = context.connection().minecraft();
        if (minecraft == null || minecraft.gameMode == null) {
            stopOnTick(context, state, player);
            return;
        }
        try {
            if (!(minecraft.gameMode.useItem(player, InteractionHand.MAIN_HAND) instanceof InteractionResult.Success)) {
                stopOnTick(context, state, player);
            }
        } catch (RuntimeException | Error failure) {
            stopOnTick(context, state, player);
            throw failure;
        }
    }

    /** Food is detected with the modern FOOD/CONSUMABLE data components; unsafe items are excluded. */
    static boolean isSafeFood(ItemStack stack, boolean hungerAllowsNormalFood) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        var food = stack.get(DataComponents.FOOD);
        if (food == null || (!hungerAllowsNormalFood && !food.canAlwaysEat())) {
            return false;
        }
        var consumable = stack.get(DataComponents.CONSUMABLE);
        if (consumable == null
            || stack.is(Items.ROTTEN_FLESH)
            || stack.is(Items.POISONOUS_POTATO)
            || stack.is(Items.SPIDER_EYE)
            || stack.is(Items.PUFFERFISH)
            || stack.is(Items.SUSPICIOUS_STEW)) {
            return false;
        }

        var effects = consumable.onConsumeEffects();
        for (var effectIndex = 0; effectIndex < effects.size(); effectIndex++) {
            if (!(effects.get(effectIndex) instanceof ApplyStatusEffectsConsumeEffect applyEffects)) {
                continue;
            }
            var statusEffects = applyEffects.effects();
            for (var statusIndex = 0; statusIndex < statusEffects.size(); statusIndex++) {
                if (statusEffects.get(statusIndex).getEffect().value().getCategory() == MobEffectCategory.HARMFUL) {
                    return false;
                }
            }
        }
        return true;
    }

    private static int findSafeFood(
        net.minecraft.world.entity.player.Inventory inventory,
        boolean hungerAllowsNormalFood
    ) {
        for (var slot = 0; slot < INVENTORY_SIZE; slot++) {
            if (isSafeFood(inventory.getItem(slot), hungerAllowsNormalFood)) {
                return slot;
            }
        }
        return -1;
    }

    private static boolean needsFood(LocalPlayer player) {
        return player.getFoodData().getFoodLevel() <= HUNGER_THRESHOLD
            || player.getHealth() <= HEALTH_THRESHOLD;
    }
}
