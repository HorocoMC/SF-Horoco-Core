package com.soulfiremc.plugin.elytra.flight;

import com.soulfiremc.plugin.elytra.state.ElytraState;
import com.soulfiremc.sfcore.api.context.ActionPriority;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotResourceLock;
import com.soulfiremc.sfcore.api.math.EntityFinder;
import com.soulfiremc.sfcore.api.math.LookAtCalculator;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Per-Bot Elytra equipment, takeoff, steering, rocket, restoration, and emergency rescue logic. */
public final class ElytraController {
    private static final String FLIGHT_OWNER = "sf-elytra:flight";
    private static final String RESCUE_OWNER = "sf-elytra:critical-rescue";
    private static final int INVENTORY_SIZE = 36;
    private static final int HOTBAR_SIZE = 9;
    private static final int CHEST_MENU_SLOT = 6;
    private static final int MAX_TARGET_LOST_TICKS = 200;
    private static final int TAKEOFF_RETRY_TICKS = 8;
    private static final double ARRIVAL_EPSILON_SQUARED = 1.0D;
    private static final double MIN_ROCKET_DISTANCE_SQUARED = 32.0D * 32.0D;
    private static final double ROCKET_SPEED_TRIGGER_SQUARED = 49.0D;

    private ElytraController() {
    }

    /** Drives one Bot tick. No streams or collection copies are used in the tick path. */
    public static void tick(BotContext context, ElytraState state, LocalPlayer player) {
        if (context == null || context.isClosed() || state == null || state.isDisposed() || player == null) {
            return;
        }
        state.tickCooldowns();
        state.consumeInputResetRequest();
        restoreRocketIfPending(context, state, player);

        if (!state.rescueActive() && shouldStartRescue(state, player)) {
            state.setRescueActive(true);
        }
        if (state.rescueActive()) {
            tickCriticalRescue(context, state, player);
            return;
        }

        if (state.mode() == ElytraState.FlightMode.STOPPED) {
            clearOwnedFlightControls(context);
            if (player.onGround()) {
                restoreElytraIfPending(context, state, player, ActionPriority.ELYTRA_FLIGHT, FLIGHT_OWNER);
            }
            return;
        }

        final double targetX;
        final double targetY;
        final double targetZ;
        if (state.mode() == ElytraState.FlightMode.FOLLOW) {
            Player target = EntityFinder.findOnlinePlayerOrNull(player, state.targetName());
            if (target == null || target == player) {
                clearOwnedFlightControls(context);
                if (state.incrementTargetLostTicks() >= MAX_TARGET_LOST_TICKS) {
                    state.requestStop();
                    context.connection().sendChatMessage("[sf-elytra] Follow target lost; flight navigation stopped.");
                }
                return;
            }
            state.resetTargetLostTicks();
            targetX = target.getX();
            targetY = target.getY() + 3.0D;
            targetZ = target.getZ();
        } else {
            targetX = state.targetX();
            targetY = state.targetY();
            targetZ = state.targetZ();
        }

        var dx = targetX - player.getX();
        var dy = targetY - player.getY();
        var dz = targetZ - player.getZ();
        var distanceSquared = dx * dx + dy * dy + dz * dz;
        var stopDistance = state.stopDistance();
        if (distanceSquared <= Math.max(ARRIVAL_EPSILON_SQUARED, stopDistance * stopDistance)) {
            state.requestStop();
            clearOwnedFlightControls(context);
            context.connection().sendChatMessage("[sf-elytra] Destination reached; restoring chest equipment after landing.");
            if (player.onGround()) {
                restoreElytraIfPending(context, state, player, ActionPriority.ELYTRA_FLIGHT, FLIGHT_OWNER);
            }
            return;
        }

        if (!ensureElytraEquipped(context, state, player, ActionPriority.ELYTRA_FLIGHT, FLIGHT_OWNER, false)) {
            clearOwnedFlightControls(context);
            if (state.markNoElytraWarningShown()) {
                context.connection().sendChatMessage("[sf-elytra] No sufficiently durable Elytra is available in the inventory.");
            }
            return;
        }
        state.clearNoElytraWarning();

        applyFlightControls(
            context,
            state,
            player,
            targetX,
            targetY,
            targetZ,
            ActionPriority.ELYTRA_FLIGHT,
            FLIGHT_OWNER,
            player.onGround());

        if (player.isPassenger()) {
            return;
        }
        if (!player.isFallFlying() && !player.onGround()) {
            tryStartFallFlying(context, state, player, ActionPriority.ELYTRA_FLIGHT, FLIGHT_OWNER);
            return;
        }
        if (player.isFallFlying() && state.autoRockets() && shouldBoost(state, player, distanceSquared)) {
            useRocket(context, state, player, ActionPriority.ELYTRA_FLIGHT, FLIGHT_OWNER);
        }
    }

    /** Stops flight steering and restores saved equipment immediately only when grounded. */
    public static boolean shutdown(BotContext context, ElytraState state, LocalPlayer player) {
        if (state == null) {
            return true;
        }
        state.requestStop();
        if (context != null && !context.isClosed()) {
            clearOwnedControls(context, FLIGHT_OWNER, ActionPriority.ELYTRA_FLIGHT);
            clearOwnedControls(context, RESCUE_OWNER, ActionPriority.CRITICAL_SURVIVAL);
            if (player != null) {
                restoreRocketIfPending(context, state, player);
                if (player.onGround()) {
                    restoreElytraIfPending(context, state, player, ActionPriority.ELYTRA_FLIGHT, FLIGHT_OWNER);
                }
            }
        }
        return !state.elytraRestorePending() && !state.rocketRestorePending();
    }

    private static boolean shouldStartRescue(ElytraState state, LocalPlayer player) {
        if (player.onGround() || player.getY() < state.rescueAltitude()) {
            return false;
        }
        var verticalVelocity = player.getDeltaMovement().y;
        return player.fallDistance >= state.rescueFallDistance() || verticalVelocity <= -1.25D;
    }

    private static void tickCriticalRescue(BotContext context, ElytraState state, LocalPlayer player) {
        if (player.onGround() || player.isInWater()
            || (player.isFallFlying() && player.getDeltaMovement().y > -0.45D)) {
            state.setRescueActive(false);
            clearOwnedControls(context, RESCUE_OWNER, ActionPriority.CRITICAL_SURVIVAL);
            if (player.onGround() && state.mode() == ElytraState.FlightMode.STOPPED) {
                restoreElytraIfPending(context, state, player, ActionPriority.CRITICAL_SURVIVAL, RESCUE_OWNER);
            }
            return;
        }

        if (!ensureElytraEquipped(
            context, state, player, ActionPriority.CRITICAL_SURVIVAL, RESCUE_OWNER, true)) {
            if (state.markNoElytraWarningShown()) {
                context.connection().sendChatMessage("[sf-elytra] Critical fall detected, but no usable Elytra is available.");
            }
            state.setRescueActive(false);
            clearOwnedControls(context, RESCUE_OWNER, ActionPriority.CRITICAL_SURVIVAL);
            return;
        }
        state.clearNoElytraWarning();

        var movement = acquire(context, BotResourceLock.ResourceType.MOVEMENT,
            RESCUE_OWNER, ActionPriority.CRITICAL_SURVIVAL);
        if (!movement) {
            return;
        }
        var velocity = player.getDeltaMovement();
        var aimX = player.getX() + velocity.x * 8.0D;
        var aimY = player.getY() + Math.max(12.0D, Math.abs(velocity.y) * 8.0D);
        var aimZ = player.getZ() + velocity.z * 8.0D;
        faceToward(context, state, player, aimX, aimY, aimZ,
            ActionPriority.CRITICAL_SURVIVAL, RESCUE_OWNER);
        setFlightInputs(context, false);

        if (player.isPassenger()) {
            return;
        }
        if (!player.isFallFlying()) {
            if (!player.onGround()) {
                tryStartFallFlying(context, state, player, ActionPriority.CRITICAL_SURVIVAL, RESCUE_OWNER);
            }
            return;
        }
        if (state.rocketCooldownRemaining() == 0) {
            useRocket(context, state, player, ActionPriority.CRITICAL_SURVIVAL, RESCUE_OWNER);
        }
    }

    private static boolean ensureElytraEquipped(
        BotContext context,
        ElytraState state,
        LocalPlayer player,
        ActionPriority priority,
        String ownerId,
        boolean emergency
    ) {
        var chest = player.getItemBySlot(EquipmentSlot.CHEST);
        var chestDurability = remainingDurability(chest);
        if (chest.is(Items.ELYTRA)
            && (chestDurability >= state.minimumElytraDurability() || (emergency && chestDurability > 1))) {
            state.clearNoElytraWarning();
            return true;
        }
        if (state.elytraRestorePending() || player.hasContainerOpen()
            || !player.inventoryMenu.getCarried().isEmpty()) {
            return false;
        }

        var sourceInventoryIndex = findBestElytra(player, state.minimumElytraDurability());
        if (sourceInventoryIndex < 0 && emergency) {
            sourceInventoryIndex = findBestElytra(player, 2);
        }
        if (sourceInventoryIndex < 0) {
            return false;
        }

        var sourceMenuSlot = sourceInventoryIndex < HOTBAR_SIZE
            ? sourceInventoryIndex + 36
            : sourceInventoryIndex;
        var gameMode = gameMode(context);
        if (gameMode == null
            || !player.inventoryMenu.getSlot(CHEST_MENU_SLOT).mayPickup(player)
            || !player.inventoryMenu.getSlot(sourceMenuSlot).mayPickup(player)) {
            return false;
        }

        var lock = context.resourceLock();
        if (foodActionOwnsMainHand(context)) {
            // Let sf-behavior end and restore its in-progress food swap before replacing chest gear.
            if (emergency && player.isUsingItem()) {
                gameMode.releaseUsingItem(player);
            }
            return false;
        }
        if (!lock.tryAcquire(BotResourceLock.ResourceType.CHEST_SLOT, ownerId, priority)) {
            return false;
        }
        if (!lock.tryAcquire(BotResourceLock.ResourceType.MAIN_HAND_ACTION, ownerId, priority)) {
            lock.release(BotResourceLock.ResourceType.CHEST_SLOT, ownerId);
            return false;
        }

        try {
            if (player.isUsingItem()) {
                gameMode.releaseUsingItem(player);
            }
            var originalChest = player.inventoryMenu.getSlot(CHEST_MENU_SLOT).getItem().copy();
            var expectedElytra = player.inventoryMenu.getSlot(sourceMenuSlot).getItem().copy();
            if (!expectedElytra.is(Items.ELYTRA)
                || remainingDurability(expectedElytra) < (emergency ? 2 : state.minimumElytraDurability())) {
                return false;
            }
            if (!ElytraInventorySupport.exchangeMenuSlots(
                gameMode, player, sourceMenuSlot, CHEST_MENU_SLOT, expectedElytra)) {
                return false;
            }
            state.markElytraEquipped(sourceMenuSlot, originalChest);
            return true;
        } finally {
            lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, ownerId);
            lock.release(BotResourceLock.ResourceType.CHEST_SLOT, ownerId);
        }
    }

    private static int findBestElytra(LocalPlayer player, int minimumRemainingDurability) {
        Inventory inventory = player.getInventory();
        var bestIndex = -1;
        var bestRemaining = minimumRemainingDurability - 1;
        for (var index = 0; index < INVENTORY_SIZE; index++) {
            var stack = inventory.getItem(index);
            if (!stack.is(Items.ELYTRA)) {
                continue;
            }
            var remaining = remainingDurability(stack);
            if (remaining >= minimumRemainingDurability && remaining > bestRemaining) {
                bestRemaining = remaining;
                bestIndex = index;
            }
        }
        return bestIndex;
    }

    private static int remainingDurability(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !stack.isDamageableItem()) {
            return 0;
        }
        return Math.max(0, stack.getMaxDamage() - stack.getDamageValue());
    }

    private static void applyFlightControls(
        BotContext context,
        ElytraState state,
        LocalPlayer player,
        double targetX,
        double targetY,
        double targetZ,
        ActionPriority priority,
        String ownerId,
        boolean jump
    ) {
        if (!acquire(context, BotResourceLock.ResourceType.MOVEMENT, ownerId, priority)) {
            return;
        }
        faceToward(context, state, player, targetX, targetY, targetZ, priority, ownerId);
        setFlightInputs(context, jump);
    }

    private static void faceToward(
        BotContext context,
        ElytraState state,
        LocalPlayer player,
        double x,
        double y,
        double z,
        ActionPriority priority,
        String ownerId
    ) {
        if (context == null || context.isClosed()
            || !context.resourceLock().tryAcquire(BotResourceLock.ResourceType.ROTATION, ownerId, priority)) {
            return;
        }
        LookAtCalculator.getLookAtAngles(
            player.getX(), player.getEyeY(), player.getZ(),
            x, y, z,
            state.rotationScratch());
        var scratch = state.rotationScratch();
        var yawDelta = wrapDegrees(scratch.yaw() - player.getYRot());
        var pitchDelta = scratch.pitch() - player.getXRot();
        var deltaSquared = yawDelta * yawDelta + pitchDelta * pitchDelta;
        var maximumSquared = 45.0F * 45.0F;
        if (deltaSquared > maximumSquared) {
            var scale = 45.0F / (float) Math.sqrt(deltaSquared);
            yawDelta *= scale;
            pitchDelta *= scale;
        }
        var yaw = player.getYRot() + yawDelta;
        player.setYRot(yaw);
        player.setXRot(player.getXRot() + pitchDelta);
        player.setYHeadRot(yaw);
    }

    private static void setFlightInputs(BotContext context, boolean jump) {
        var control = context.connection().controlState();
        control.up(true);
        control.down(false);
        control.left(false);
        control.right(false);
        control.jump(jump);
        control.shift(false);
        control.sprint(false);
    }

    private static void tryStartFallFlying(
        BotContext context,
        ElytraState state,
        LocalPlayer player,
        ActionPriority priority,
        String ownerId
    ) {
        if (state.takeoffRetryTicks() > 0 || player.onGround() || player.isPassenger()
            || !player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {
            return;
        }
        var lock = context.resourceLock();
        if (!lock.tryAcquire(BotResourceLock.ResourceType.MAIN_HAND_ACTION, ownerId, priority)) {
            return;
        }
        try {
            player.connection.send(new ServerboundPlayerCommandPacket(
                player,
                ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
            state.setTakeoffRetryTicks(TAKEOFF_RETRY_TICKS);
        } finally {
            lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, ownerId);
        }
    }

    private static boolean shouldBoost(ElytraState state, LocalPlayer player, double distanceSquared) {
        if (state.rocketCooldownRemaining() > 0 || distanceSquared <= MIN_ROCKET_DISTANCE_SQUARED) {
            return false;
        }
        return player.getDeltaMovement().lengthSqr() < ROCKET_SPEED_TRIGGER_SQUARED;
    }

    private static boolean useRocket(
        BotContext context,
        ElytraState state,
        LocalPlayer player,
        ActionPriority priority,
        String ownerId
    ) {
        if (state.rocketRestorePending() || state.rocketCooldownRemaining() > 0) {
            return false;
        }
        var inventory = player.getInventory();
        var rocketInventoryIndex = findFireworkRocket(player);
        if (rocketInventoryIndex < 0) {
            return false;
        }
        var gameMode = gameMode(context);
        if (gameMode == null || player.hasContainerOpen() || !player.inventoryMenu.getCarried().isEmpty()) {
            return false;
        }
        var lock = context.resourceLock();
        if ((priority != ActionPriority.CRITICAL_SURVIVAL && foodActionOwnsMainHand(context))
            || !lock.tryAcquire(BotResourceLock.ResourceType.MAIN_HAND_ACTION, ownerId, priority)) {
            return false;
        }

        var previousHotbarSlot = inventory.getSelectedSlot();
        var usedHotbarSlot = rocketInventoryIndex < HOTBAR_SIZE ? rocketInventoryIndex : previousHotbarSlot;
        var sourceMenuSlot = rocketInventoryIndex >= HOTBAR_SIZE ? rocketInventoryIndex : -1;
        var wasSwapped = rocketInventoryIndex >= HOTBAR_SIZE;
        try {
            if (player.isUsingItem()) {
                gameMode.releaseUsingItem(player);
            }
            if (wasSwapped && !ElytraInventorySupport.swapWithHotbar(
                gameMode, player, sourceMenuSlot, usedHotbarSlot)) {
                return false;
            }
            inventory.setSelectedSlot(usedHotbarSlot);
            var used = false;
            try {
                used = gameMode.useItem(player, InteractionHand.MAIN_HAND) instanceof InteractionResult.Success;
            } finally {
                state.beginRocketRestore(previousHotbarSlot, usedHotbarSlot, sourceMenuSlot, wasSwapped);
                if (used) {
                    state.setRocketCooldownRemaining(state.rocketCooldownTicks());
                }
            }
            // Restore the hotbar/source swap in the same tick so it cannot overlap AutoEat's
            // delayed slot restoration on a later behavior tick.
            restoreRocketIfPending(context, state, player);
            return used;
        } finally {
            lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, ownerId);
        }
    }

    private static int findFireworkRocket(LocalPlayer player) {
        Inventory inventory = player.getInventory();
        for (var index = 0; index < INVENTORY_SIZE; index++) {
            if (inventory.getItem(index).is(Items.FIREWORK_ROCKET)) {
                return index;
            }
        }
        return -1;
    }

    private static boolean restoreRocketIfPending(BotContext context, ElytraState state, LocalPlayer player) {
        if (!state.rocketRestorePending()) {
            return true;
        }
        if (player.hasContainerOpen() || !player.inventoryMenu.getCarried().isEmpty()) {
            return false;
        }
        var priority = state.rescueActive() ? ActionPriority.CRITICAL_SURVIVAL : ActionPriority.ELYTRA_FLIGHT;
        var ownerId = state.rescueActive() ? RESCUE_OWNER : FLIGHT_OWNER;
        if (foodActionOwnsMainHand(context)) {
            return false;
        }
        var gameMode = gameMode(context);
        if (gameMode == null) {
            return false;
        }
        var lock = context.resourceLock();
        if (!lock.tryAcquire(BotResourceLock.ResourceType.MAIN_HAND_ACTION, ownerId, priority)) {
            return false;
        }
        try {
            var inventory = player.getInventory();
            if (state.rocketWasSwapped()) {
                if (player.isUsingItem()) {
                    gameMode.releaseUsingItem(player);
                }
                if (state.rocketSourceMenuSlot() < 9 || state.rocketSourceMenuSlot() > 35
                    || !ElytraInventorySupport.swapWithHotbar(
                        gameMode, player, state.rocketSourceMenuSlot(), state.rocketUsedHotbarSlot())) {
                    return false;
                }
            }
            if (state.rocketPreviousHotbarSlot() >= 0 && state.rocketPreviousHotbarSlot() < HOTBAR_SIZE) {
                inventory.setSelectedSlot(state.rocketPreviousHotbarSlot());
            }
            state.finishRocketRestore();
            return true;
        } finally {
            lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, ownerId);
        }
    }

    private static boolean restoreElytraIfPending(
        BotContext context,
        ElytraState state,
        LocalPlayer player,
        ActionPriority priority,
        String ownerId
    ) {
        if (!state.elytraRestorePending()) {
            return true;
        }
        if (!player.onGround() || player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)
            == false || player.hasContainerOpen() || !player.inventoryMenu.getCarried().isEmpty()) {
            return false;
        }
        var sourceMenuSlot = state.elytraSourceMenuSlot();
        if (foodActionOwnsMainHand(context)
            || sourceMenuSlot < 0 || sourceMenuSlot > 44
            || !player.inventoryMenu.getSlot(CHEST_MENU_SLOT).mayPickup(player)
            || !player.inventoryMenu.getSlot(sourceMenuSlot).mayPickup(player)) {
            return false;
        }
        var originalChest = state.originalChestStackCopy();
        var sourceStack = player.inventoryMenu.getSlot(sourceMenuSlot).getItem();
        if (!ItemStack.matches(sourceStack, originalChest)) {
            return false;
        }
        var gameMode = gameMode(context);
        if (gameMode == null) {
            return false;
        }
        var lock = context.resourceLock();
        if (!lock.tryAcquire(BotResourceLock.ResourceType.CHEST_SLOT, ownerId, priority)) {
            return false;
        }
        if (!lock.tryAcquire(BotResourceLock.ResourceType.MAIN_HAND_ACTION, ownerId, priority)) {
            lock.release(BotResourceLock.ResourceType.CHEST_SLOT, ownerId);
            return false;
        }
        try {
            if (player.isUsingItem()) {
                gameMode.releaseUsingItem(player);
            }
            if (!ElytraInventorySupport.exchangeMenuSlots(
                gameMode, player, sourceMenuSlot, CHEST_MENU_SLOT, originalChest)) {
                return false;
            }
            state.finishElytraRestore();
            return true;
        } finally {
            lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, ownerId);
            lock.release(BotResourceLock.ResourceType.CHEST_SLOT, ownerId);
        }
    }

    private static void clearOwnedFlightControls(BotContext context) {
        clearOwnedControls(context, FLIGHT_OWNER, ActionPriority.ELYTRA_FLIGHT);
        clearOwnedControls(context, RESCUE_OWNER, ActionPriority.CRITICAL_SURVIVAL);
    }

    private static void clearOwnedControls(BotContext context, String ownerId, ActionPriority priority) {
        if (context == null || context.isClosed()) {
            return;
        }
        var lock = context.resourceLock();
        if (lock.isOwnedBy(BotResourceLock.ResourceType.MOVEMENT, ownerId)
            && lock.tryAcquire(BotResourceLock.ResourceType.MOVEMENT, ownerId, priority)) {
            context.connection().controlState().resetAll();
            lock.release(BotResourceLock.ResourceType.MOVEMENT, ownerId);
        }
        lock.release(BotResourceLock.ResourceType.ROTATION, ownerId);
    }

    private static boolean acquire(
        BotContext context,
        BotResourceLock.ResourceType resource,
        String ownerId,
        ActionPriority priority
    ) {
        return context != null && !context.isClosed()
            && context.resourceLock().tryAcquire(resource, ownerId, priority);
    }

    private static float wrapDegrees(float angle) {
        var wrapped = angle % 360.0F;
        if (wrapped >= 180.0F) {
            wrapped -= 360.0F;
        }
        if (wrapped < -180.0F) {
            wrapped += 360.0F;
        }
        return wrapped;
    }

    private static boolean foodActionOwnsMainHand(BotContext context) {
        return context != null && !context.isClosed()
            && context.resourceLock().priorityOf(BotResourceLock.ResourceType.MAIN_HAND_ACTION)
            == ActionPriority.EAT_FOOD.value();
    }

    private static MultiPlayerGameMode gameMode(BotContext context) {
        if (context == null || context.isClosed()) {
            return null;
        }
        var minecraft = context.connection().minecraft();
        return minecraft == null ? null : minecraft.gameMode;
    }
}
