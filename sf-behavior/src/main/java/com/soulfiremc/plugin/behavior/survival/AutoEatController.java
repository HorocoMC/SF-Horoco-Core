package com.soulfiremc.plugin.behavior.survival;

import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.server.bot.BotConnection;
import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.context.ActionPriority;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotResourceLock;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.consume_effects.ApplyStatusEffectsConsumeEffect;

/** Data-component based automatic eating with selected-slot and inventory-swap restoration. */
public final class AutoEatController {
    private static final int INVENTORY_SIZE = 36;
    private static final int HOTBAR_SIZE = 9;
    private static final int HUNGER_THRESHOLD = 16;
    private static final float HEALTH_THRESHOLD = 12.0F;
    private static final String OWNER_ID = "sf-behavior:auto-eat";

    private AutoEatController() {
    }

    /** Compatibility overload for integrations that still pass the raw Bot connection. */
    @Deprecated(forRemoval = false)
    public static void tick(BotConnection bot, BehaviorState state, LocalPlayer player) {
        tick(CoreAPI.getBotContext(bot), state, player);
    }

    public static void tick(BotContext context, BehaviorState state, LocalPlayer player) {
        if (context == null || context.isClosed() || state == null || player == null) {
            return;
        }
        var bot = context.connection();
        var lock = context.resourceLock();
        var minecraft = bot.minecraft();
        var options = minecraft == null ? null : minecraft.options;
        var useKey = options == null ? null : options.keyUse;
        if (useKey == null || minecraft.gameMode == null) {
            if (state.isEatingNow()) {
                stop(context, state, player);
            }
            return;
        }

        if (state.isEatingNow()) {
            if (!lock.tryAcquire(
                BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID, ActionPriority.EAT_FOOD)) {
                // A higher-priority action may have interrupted eating. Wait for its lease to end
                // before restoring hotbar/inventory state that the other action could be using.
                return;
            }
            if (!state.autoEat() || !needsFood(player) || !player.isUsingItem()) {
                stop(context, state, player);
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
            // The current stack changed while it was being used. End the session and restore it.
            stop(context, state, player);
            return;
        }

        if (!state.autoEat() || !needsFood(player)
            || player.hasContainerOpen() || !player.inventoryMenu.getCarried().isEmpty()) {
            lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
            return;
        }

        // A defensive shield yields to food when hunger requires it; the shared lock decides whether
        // another critical action may still preempt eating.
        AutoShieldController.stopBlocking(context, state, player);
        if (player.isUsingItem() || useKey.isDown()
            || !lock.tryAcquire(
                BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID, ActionPriority.EAT_FOOD)) {
            lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
            return;
        }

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

        if (foodWasSwapped && !InventoryClickHelper.swapWithHotbar(
            minecraft.gameMode, player, sourceMenuSlot, previousHotbarSlot)) {
            lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
            return;
        }

        if (!state.beginEating(
            previousHotbarSlot,
            foodHotbarSlot,
            sourceMenuSlot,
            foodWasSwapped,
            wasUseKeyDown)) {
            if (foodWasSwapped) {
                InventoryClickHelper.swapWithHotbar(
                    minecraft.gameMode, player, sourceMenuSlot, previousHotbarSlot);
            }
            lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
            return;
        }

        inventory.setSelectedSlot(foodHotbarSlot);
        useKey.setDown(true);
        try {
            if (!(minecraft.gameMode.useItem(player, InteractionHand.MAIN_HAND) instanceof InteractionResult.Success)) {
                stop(context, state, player);
            }
        } catch (RuntimeException | Error failure) {
            stop(context, state, player);
            throw failure;
        }
    }

    /** Compatibility overload for integrations that still pass the raw Bot connection. */
    @Deprecated(forRemoval = false)
    public static void stop(BotConnection bot, BehaviorState state, LocalPlayer player) {
        stop(CoreAPI.getBotContext(bot), state, player);
    }

    /** Stops using food and restores the prior hotbar selection and any swapped inventory item. */
    public static void stop(BotContext context, BehaviorState state, LocalPlayer player) {
        var lock = context == null ? null : context.resourceLock();
        if (state == null || !state.isEatingNow()) {
            if (lock != null) {
                lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
            }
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
            if (foodWasSwapped) {
                if (sourceMenuSlot < 0 || gameMode == null
                    || !InventoryClickHelper.swapWithHotbar(gameMode, player, sourceMenuSlot, foodSlot)) {
                    if (restoreSlot >= 0 && restoreSlot < HOTBAR_SIZE) {
                        inventory.setSelectedSlot(restoreSlot);
                    }
                    return; // Keep the session metadata so a later Bot tick can retry restoration.
                }
            }
        }
        if (restoreSlot >= 0 && restoreSlot < HOTBAR_SIZE) {
            inventory.setSelectedSlot(restoreSlot);
        }
        state.finishEating();
        if (lock != null) {
            lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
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
