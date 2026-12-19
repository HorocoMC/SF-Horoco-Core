package com.soulfiremc.plugin.elytra.flight;

import com.soulfiremc.plugin.elytra.state.ElytraState;
import com.soulfiremc.sfcore.api.context.ActionPriority;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotResourceLock;
import com.soulfiremc.sfcore.api.math.EntityFinder;
import com.soulfiremc.sfcore.api.math.LookAtCalculator;
import net.minecraft.client.multiplayer.ClientLevel;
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
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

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
    private static final double LANDING_FLARE_DISTANCE_SQUARED = 15.0D * 15.0D;
    private static final double LANDING_FINAL_DISTANCE_SQUARED = 16.0D;
    private static final double FORWARD_RAYCAST_DISTANCE = 8.0D;
    private static final double OBSTACLE_DETECTION_DISTANCE_SQUARED = 49.0D;
    private static final double OBSTACLE_ESCAPE_DISTANCE = 6.0D;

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

        double targetX;
        double targetY;
        double targetZ;
        if (state.mode() == ElytraState.FlightMode.FOLLOW) {
            Player target = findFollowTarget(context, state, player);
            if (target == null || target == player || target.level() != player.level()
                || target.isRemoved() || !target.isAlive()) {
                state.clearRocketBoostRequest();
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
        var horizontalDistanceSquared = dx * dx + dz * dz;
        var stopDistance = state.stopDistance();
        var landingApproach = state.mode() == ElytraState.FlightMode.TO
            && (state.landingFlareActive() || distanceSquared <= LANDING_FLARE_DISTANCE_SQUARED);
        if (landingApproach && state.beginLandingFlare()) {
            context.connection().sendChatMessage(
                "[sf-elytra] Landing flare started within 15 blocks; rockets are disabled.");
        }
        if (landingApproach && player.onGround()
            && horizontalDistanceSquared <= Math.max(LANDING_FINAL_DISTANCE_SQUARED, stopDistance * stopDistance)) {
            state.requestStop();
            clearOwnedFlightControls(context);
            context.connection().sendChatMessage(
                "[sf-elytra] Landed near destination; restoring chest equipment.");
            restoreElytraIfPending(context, state, player, ActionPriority.ELYTRA_FLIGHT, FLIGHT_OWNER);
            return;
        }
        if (!landingApproach
            && distanceSquared <= Math.max(ARRIVAL_EPSILON_SQUARED, stopDistance * stopDistance)) {
            state.requestStop();
            clearOwnedFlightControls(context);
            context.connection().sendChatMessage("[sf-elytra] Destination reached; restoring chest equipment after landing.");
            if (player.onGround()) {
                restoreElytraIfPending(context, state, player, ActionPriority.ELYTRA_FLIGHT, FLIGHT_OWNER);
            }
            return;
        }
        if (landingApproach) {
            if (player.isFallFlying()) {
                var velocity = player.getDeltaMovement();
                var flareLift = ElytraFlightMath.landingFlareLift(
                    player.getX(), player.getZ(), targetX, targetZ, velocity.x, velocity.z);
                targetY = Math.max(targetY + 1.0D, player.getY() + flareLift);
            } else {
                targetY += 1.0D;
            }
        }

        if (!ensureElytraEquipped(context, state, player, ActionPriority.ELYTRA_FLIGHT, FLIGHT_OWNER, false)) {
            state.clearRocketBoostRequest();
            clearOwnedFlightControls(context);
            if (state.elytraInventoryOperationPending() || foodActionOwnsMainHand(context)) {
                return;
            }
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
            state.clearRocketBoostRequest();
            return;
        }
        if (!player.isFallFlying() && !player.onGround()) {
            state.clearRocketBoostRequest();
            tryStartFallFlying(context, state, player, ActionPriority.ELYTRA_FLIGHT, FLIGHT_OWNER);
            return;
        }
        var boostRequested = player.isFallFlying() && state.autoRockets() && !landingApproach
            && !state.landingFlareActive() && shouldBoost(state, player, distanceSquared);
        tickRocketBoost(context, state, player, ActionPriority.ELYTRA_FLIGHT, FLIGHT_OWNER, boostRequested);
    }

    /** Stops flight steering and restores saved equipment immediately only when grounded. */
    public static boolean shutdown(BotContext context, ElytraState state, LocalPlayer player) {
        if (state == null) {
            return true;
        }
        state.requestStop();
        state.setRescueActive(false);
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
        return !state.elytraRestorePending()
            && !state.elytraInventoryOperationPending()
            && !state.elytraRestoreOperationPending()
            && !state.rocketRestorePending()
            && !state.rocketInventoryOperationPending()
            && !state.rocketRestoreOperationPending();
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
            if (state.elytraInventoryOperationPending() || foodActionOwnsMainHand(context)) {
                clearOwnedControls(context, RESCUE_OWNER, ActionPriority.CRITICAL_SURVIVAL);
                return;
            }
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
        applyFlightControls(context, state, player, aimX, aimY, aimZ,
            ActionPriority.CRITICAL_SURVIVAL, RESCUE_OWNER, false);

        if (player.isPassenger()) {
            state.clearRocketBoostRequest();
            return;
        }
        if (!player.isFallFlying()) {
            state.clearRocketBoostRequest();
            if (!player.onGround()) {
                tryStartFallFlying(context, state, player, ActionPriority.CRITICAL_SURVIVAL, RESCUE_OWNER);
            }
            return;
        }
        tickRocketBoost(context, state, player, ActionPriority.CRITICAL_SURVIVAL, RESCUE_OWNER,
            state.rocketCooldownRemaining() == 0);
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
        if (hasSufficientElytraDurability(chest, state.minimumElytraDurability())) {
            state.clearNoElytraWarning();
            return true;
        }
        if (state.elytraRestorePending() || state.elytraInventoryOperationPending()
            || player.hasContainerOpen() || !player.inventoryMenu.getCarried().isEmpty()) {
            return false;
        }

        var sourceInventoryIndex = findBestElytra(player, state.minimumElytraDurability());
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
        if (foodActionOwnsMainHand(context)) {
            if (emergency && player.isUsingItem()) {
                gameMode.releaseUsingItem(player);
            }
            return false;
        }
        if (!state.markElytraInventoryOperationPending()) {
            return false;
        }

        var expectedElytra = player.inventoryMenu.getSlot(sourceMenuSlot).getItem().copy();
        var originalChest = player.inventoryMenu.getSlot(CHEST_MENU_SLOT).getItem().copy();
        if (!hasSufficientElytraDurability(expectedElytra, state.minimumElytraDurability())) {
            state.setElytraInventoryOperationPending(false);
            return false;
        }

        var queued = ElytraInventorySupport.exchangeStacks(
            context,
            sourceMenuSlot,
            CHEST_MENU_SLOT,
            expectedElytra,
            originalChest,
            ownerId,
            priority,
            BotResourceLock.ResourceType.CHEST_SLOT,
            success -> {
                state.setElytraInventoryOperationPending(false);
                if (success && !context.isClosed() && !state.isDisposed()) {
                    state.markElytraEquipped(sourceMenuSlot, originalChest);
                }
            },
            tickContext -> {
                var currentPlayer = playerFor(tickContext);
                return currentPlayer != null
                    && !state.isDisposed()
                    && state.elytraInventoryOperationPending()
                    && !state.elytraRestorePending()
                    && (emergency || state.mode() != ElytraState.FlightMode.STOPPED || state.rescueActive())
                    && !foodActionOwnsMainHand(tickContext)
                    && !currentPlayer.hasContainerOpen()
                    && currentPlayer.inventoryMenu.getCarried().isEmpty()
                    && ItemStack.matches(currentPlayer.inventoryMenu.getSlot(sourceMenuSlot).getItem(), expectedElytra)
                    && ItemStack.matches(currentPlayer.inventoryMenu.getSlot(CHEST_MENU_SLOT).getItem(), originalChest);
            },
            () -> {
                var currentPlayer = playerFor(context);
                var currentGameMode = gameMode(context);
                if (currentPlayer != null && currentGameMode != null && currentPlayer.isUsingItem()) {
                    currentGameMode.releaseUsingItem(currentPlayer);
                }
            });
        if (!queued) {
            state.setElytraInventoryOperationPending(false);
        }
        return false;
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

    static boolean hasSufficientElytraDurability(ItemStack stack, int minimumRemainingDurability) {
        return stack != null && stack.is(Items.ELYTRA)
            && minimumRemainingDurability >= 1
            && remainingDurability(stack) >= minimumRemainingDurability;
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
        var safeTargetX = targetX;
        var safeTargetY = targetY;
        var safeTargetZ = targetZ;
        if (player.isFallFlying() && state.shouldScanForwardObstacle() && forwardObstacleDetected(player)) {
            state.startObstacleAvoidance();
        }
        if (player.isFallFlying() && state.obstacleAvoidanceTicks() > 0) {
            var look = player.getLookAngle();
            var side = state.obstacleAvoidanceSide();
            safeTargetX = player.getX() + look.x * 3.0D - look.z * OBSTACLE_ESCAPE_DISTANCE * side;
            safeTargetY = player.getY() + Math.max(2.0D, look.y * 3.0D + 2.0D);
            safeTargetZ = player.getZ() + look.z * 3.0D + look.x * OBSTACLE_ESCAPE_DISTANCE * side;
        }
        faceToward(context, state, player, safeTargetX, safeTargetY, safeTargetZ, priority, ownerId);
        setFlightInputs(context, jump, state.landingFlareActive() && player.isFallFlying());
    }

    private static boolean forwardObstacleDetected(LocalPlayer player) {
        if (!(player.level() instanceof ClientLevel level)) {
            return false;
        }
        var startX = player.getX();
        var startY = player.getEyeY();
        var startZ = player.getZ();
        var yaw = Math.toRadians(player.getYRot());
        var pitch = Math.toRadians(player.getXRot());
        var cosPitch = Math.cos(pitch);
        var lookX = -Math.sin(yaw) * cosPitch;
        var lookY = -Math.sin(pitch);
        var lookZ = Math.cos(yaw) * cosPitch;
        var start = new Vec3(startX, startY, startZ);
        var end = new Vec3(
            startX + lookX * FORWARD_RAYCAST_DISTANCE,
            startY + lookY * FORWARD_RAYCAST_DISTANCE,
            startZ + lookZ * FORWARD_RAYCAST_DISTANCE);
        var hit = level.clip(new ClipContext(
            start,
            end,
            ClipContext.Block.COLLIDER,
            ClipContext.Fluid.NONE,
            player));
        return hit.getType() != HitResult.Type.MISS
            && hit.getLocation().distanceToSqr(start) <= OBSTACLE_DETECTION_DISTANCE_SQUARED;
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
        ElytraFlightMath.limitRotation(
            player.getYRot(),
            player.getXRot(),
            scratch.yaw(),
            scratch.pitch(),
            state.landingFlareActive() && player.isFallFlying(),
            foodActionOwnsMainHand(context),
            scratch);
        player.setYRot(scratch.yaw());
        player.setXRot(scratch.pitch());
        player.setYHeadRot(scratch.yaw());
    }

    private static void setFlightInputs(BotContext context, boolean jump, boolean landingFlare) {
        var control = context.connection().controlState();
        // Releasing forward acceleration during flare lets Elytra drag work with the nose-up bias.
        control.up(!landingFlare);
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
        var velocity = player.getDeltaMovement();
        return velocity != null && ElytraFlightMath.shouldBoost(
            state.rocketCooldownRemaining(), velocity.lengthSqr(), distanceSquared);
    }

    /** Defers propulsion by one tick so AutoEat can claim the shared main-hand action first. */
    private static void tickRocketBoost(
        BotContext context,
        ElytraState state,
        LocalPlayer player,
        ActionPriority priority,
        String ownerId,
        boolean boostRequested
    ) {
        if (!boostRequested || player == null || !player.isFallFlying() || foodActionOwnsMainHand(context)) {
            state.clearRocketBoostRequest();
            return;
        }
        if (!state.consumeRocketBoostRequest()) {
            state.requestRocketBoost();
            return;
        }
        useRocket(context, state, player, priority, ownerId);
    }

    private static boolean useRocket(
        BotContext context,
        ElytraState state,
        LocalPlayer player,
        ActionPriority priority,
        String ownerId
    ) {
        if (state.rocketRestorePending() || state.rocketInventoryOperationPending()
            || state.rocketCooldownRemaining() > 0 || player.hasContainerOpen()
            || !player.inventoryMenu.getCarried().isEmpty() || foodActionOwnsMainHand(context)) {
            return false;
        }
        var rocketInventoryIndex = findFireworkRocket(player);
        if (rocketInventoryIndex < 0) {
            return false;
        }
        var previousHotbarSlot = player.getInventory().getSelectedSlot();
        if (rocketInventoryIndex < HOTBAR_SIZE) {
            state.beginRocketRestore(previousHotbarSlot, rocketInventoryIndex, -1, false);
            return usePreparedRocket(context, state, player, priority, ownerId);
        }

        if (!state.markRocketInventoryOperationPending()) {
            return false;
        }
        var sourceMenuSlot = rocketInventoryIndex;
        var queued = ElytraInventorySupport.swapWithHotbar(
            context,
            sourceMenuSlot,
            previousHotbarSlot,
            Items.FIREWORK_ROCKET,
            player.inventoryMenu.getSlot(sourceMenuSlot).getItem().copy(),
            Items.FIREWORK_ROCKET,
            ownerId,
            priority,
            success -> {
                state.setRocketInventoryOperationPending(false);
                if (!success || context.isClosed() || state.isDisposed()) {
                    return;
                }
                state.beginRocketRestore(previousHotbarSlot, previousHotbarSlot, sourceMenuSlot, true);
                var currentPlayer = playerFor(context);
                if (currentPlayer != null && shouldUseRocketNow(context, state, currentPlayer)
                    && !foodActionOwnsMainHand(context)) {
                    usePreparedRocket(context, state, currentPlayer, priority, ownerId);
                } else if (currentPlayer != null) {
                    restoreRocketIfPending(context, state, currentPlayer);
                }
            },
            tickContext -> {
                var currentPlayer = playerFor(tickContext);
                return currentPlayer != null
                    && !state.isDisposed()
                    && state.rocketInventoryOperationPending()
                    && !state.landingFlareActive()
                    && !foodActionOwnsMainHand(tickContext)
                    && !currentPlayer.hasContainerOpen()
                    && currentPlayer.inventoryMenu.getCarried().isEmpty()
                    && shouldUseRocketNow(tickContext, state, currentPlayer);
            },
            () -> {
                var currentPlayer = playerFor(context);
                var currentGameMode = gameMode(context);
                if (currentPlayer != null && currentGameMode != null && currentPlayer.isUsingItem()) {
                    currentGameMode.releaseUsingItem(currentPlayer);
                }
            });
        if (!queued) {
            state.setRocketInventoryOperationPending(false);
        }
        return queued;
    }

    private static boolean usePreparedRocket(
        BotContext context,
        ElytraState state,
        LocalPlayer player,
        ActionPriority priority,
        String ownerId
    ) {
        var gameMode = gameMode(context);
        if (gameMode == null || foodActionOwnsMainHand(context)) {
            return false;
        }
        var lock = context.resourceLock();
        if (!lock.tryAcquire(BotResourceLock.ResourceType.MAIN_HAND_ACTION, ownerId, priority)) {
            restoreRocketIfPending(context, state, player);
            return false;
        }

        var used = false;
        try {
            var usedHotbarSlot = state.rocketUsedHotbarSlot();
            if (usedHotbarSlot < 0 || usedHotbarSlot >= HOTBAR_SIZE
                || !player.getInventory().getItem(usedHotbarSlot).is(Items.FIREWORK_ROCKET)) {
                return false;
            }
            player.getInventory().setSelectedSlot(usedHotbarSlot);
            if (player.isUsingItem()) {
                gameMode.releaseUsingItem(player);
            }
            used = gameMode.useItem(player, InteractionHand.MAIN_HAND) instanceof InteractionResult.Success;
            if (used) {
                state.setRocketCooldownRemaining(state.rocketCooldownTicks());
            }
            return used;
        } finally {
            lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, ownerId);
            if (!used && !state.rocketRestoreOperationPending()) {
                restoreRocketIfPending(context, state, player);
            } else if (used) {
                restoreRocketIfPending(context, state, player);
            }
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

    private static Player findFollowTarget(BotContext context, ElytraState state, LocalPlayer player) {
        var targetName = state.targetName();
        var cached = EntityFinder.findOnlinePlayerByUuid(player, targetName, state.targetPlayerUuid());
        if (cached != null) {
            return cached;
        }
        if (context == null || context.isClosed()
            || !state.shouldLookupTargetByName(context.tickScheduler().isStaggeredTick(3))) {
            return null;
        }
        var target = EntityFinder.findOnlinePlayerOrNull(player, targetName);
        state.setTargetPlayerUuid(target == null ? null : target.getUUID());
        return target;
    }

    private static boolean shouldUseRocketNow(BotContext context, ElytraState state, LocalPlayer player) {
        if (!player.isFallFlying() || state.rocketCooldownRemaining() > 0) {
            return false;
        }
        if (state.rescueActive()) {
            return true;
        }
        if (!state.autoRockets() || state.landingFlareActive()
            || state.mode() == ElytraState.FlightMode.STOPPED) {
            return false;
        }
        final double distanceSquared;
        if (state.mode() == ElytraState.FlightMode.TO) {
            distanceSquared = player.distanceToSqr(state.targetX(), state.targetY(), state.targetZ());
        } else {
            Player target = findFollowTarget(context, state, player);
            if (target == null || target == player || target.level() != player.level()
                || target.isRemoved() || !target.isAlive()) {
                return false;
            }
            var dx = target.getX() - player.getX();
            var dy = target.getY() + 3.0D - player.getY();
            var dz = target.getZ() - player.getZ();
            distanceSquared = dx * dx + dy * dy + dz * dz;
        }
        return shouldBoost(state, player, distanceSquared);
    }

    private static boolean restoreRocketIfPending(BotContext context, ElytraState state, LocalPlayer player) {
        if (!state.rocketRestorePending()) {
            return true;
        }
        if (state.rocketRestoreOperationPending() || player.hasContainerOpen()
            || !player.inventoryMenu.getCarried().isEmpty() || foodActionOwnsMainHand(context)) {
            return false;
        }
        var previousHotbarSlot = state.rocketPreviousHotbarSlot();
        if (previousHotbarSlot < 0 || previousHotbarSlot >= HOTBAR_SIZE) {
            return false;
        }
        if (!state.rocketWasSwapped()) {
            player.getInventory().setSelectedSlot(previousHotbarSlot);
            state.finishRocketRestore();
            return true;
        }

        var sourceMenuSlot = state.rocketSourceMenuSlot();
        var usedHotbarSlot = state.rocketUsedHotbarSlot();
        if (sourceMenuSlot < 9 || sourceMenuSlot > 35
            || usedHotbarSlot < 0 || usedHotbarSlot >= HOTBAR_SIZE
            || !state.rocketWasSwapped()) {
            return false;
        }
        var priority = state.rescueActive() ? ActionPriority.CRITICAL_SURVIVAL : ActionPriority.ELYTRA_FLIGHT;
        var ownerId = state.rescueActive() ? RESCUE_OWNER : FLIGHT_OWNER;
        var displacedHotbarStack = player.inventoryMenu.getSlot(sourceMenuSlot).getItem().copy();
        var displacedHotbarItem = displacedHotbarStack.isEmpty() ? null : displacedHotbarStack.getItem();
        state.setRocketRestoreOperationPending(true);
        var queued = ElytraInventorySupport.swapWithHotbar(
            context,
            sourceMenuSlot,
            usedHotbarSlot,
            displacedHotbarItem,
            displacedHotbarStack,
            displacedHotbarItem,
            ownerId,
            priority,
            success -> {
                state.setRocketRestoreOperationPending(false);
                if (!success || context.isClosed() || state.isDisposed()) {
                    return;
                }
                var currentPlayer = playerFor(context);
                if (currentPlayer == null) {
                    return;
                }
                currentPlayer.getInventory().setSelectedSlot(previousHotbarSlot);
                state.finishRocketRestore();
            },
            tickContext -> {
                var currentPlayer = playerFor(tickContext);
                return currentPlayer != null
                    && !state.isDisposed()
                    && state.rocketRestorePending()
                    && state.rocketRestoreOperationPending()
                    && state.rocketSourceMenuSlot() == sourceMenuSlot
                    && state.rocketUsedHotbarSlot() == usedHotbarSlot
                    && !foodActionOwnsMainHand(tickContext)
                    && !currentPlayer.hasContainerOpen()
                    && currentPlayer.inventoryMenu.getCarried().isEmpty();
            },
            () -> {
                var currentPlayer = playerFor(context);
                var currentGameMode = gameMode(context);
                if (currentPlayer != null && currentGameMode != null && currentPlayer.isUsingItem()) {
                    currentGameMode.releaseUsingItem(currentPlayer);
                }
            });
        if (!queued) {
            state.setRocketRestoreOperationPending(false);
        }
        return false;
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
        if (state.elytraRestoreOperationPending() || !player.onGround()
            || !player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)
            || player.hasContainerOpen() || !player.inventoryMenu.getCarried().isEmpty()
            || foodActionOwnsMainHand(context)) {
            return false;
        }
        var sourceMenuSlot = state.elytraSourceMenuSlot();
        if (sourceMenuSlot < 0 || sourceMenuSlot > 44
            || !player.inventoryMenu.getSlot(CHEST_MENU_SLOT).mayPickup(player)
            || !player.inventoryMenu.getSlot(sourceMenuSlot).mayPickup(player)) {
            return false;
        }
        var originalChest = state.originalChestStackCopy();
        var currentElytra = player.inventoryMenu.getSlot(CHEST_MENU_SLOT).getItem().copy();
        var displacedStack = player.inventoryMenu.getSlot(sourceMenuSlot).getItem();
        if (!ItemStack.matches(displacedStack, originalChest)) {
            return false;
        }

        state.setElytraRestoreOperationPending(true);
        var queued = ElytraInventorySupport.exchangeStacks(
            context,
            sourceMenuSlot,
            CHEST_MENU_SLOT,
            originalChest,
            currentElytra,
            ownerId,
            priority,
            BotResourceLock.ResourceType.CHEST_SLOT,
            success -> {
                state.setElytraRestoreOperationPending(false);
                if (success && !context.isClosed() && !state.isDisposed()) {
                    state.finishElytraRestore();
                }
            },
            tickContext -> {
                var currentPlayer = playerFor(tickContext);
                return currentPlayer != null
                    && !state.isDisposed()
                    && state.elytraRestorePending()
                    && state.elytraRestoreOperationPending()
                    && currentPlayer.onGround()
                    && currentPlayer.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)
                    && !foodActionOwnsMainHand(tickContext)
                    && !currentPlayer.hasContainerOpen()
                    && currentPlayer.inventoryMenu.getCarried().isEmpty()
                    && ItemStack.matches(
                        currentPlayer.inventoryMenu.getSlot(sourceMenuSlot).getItem(), originalChest)
                    && ItemStack.matches(
                        currentPlayer.inventoryMenu.getSlot(CHEST_MENU_SLOT).getItem(), currentElytra);
            },
            () -> {
                var currentPlayer = playerFor(context);
                var currentGameMode = gameMode(context);
                if (currentPlayer != null && currentGameMode != null && currentPlayer.isUsingItem()) {
                    currentGameMode.releaseUsingItem(currentPlayer);
                }
            });
        if (!queued) {
            state.setElytraRestoreOperationPending(false);
        }
        return false;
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

    private static boolean foodActionOwnsMainHand(BotContext context) {
        return context != null && !context.isClosed()
            && context.resourceLock().priorityOf(BotResourceLock.ResourceType.MAIN_HAND_ACTION)
            == ActionPriority.EAT_FOOD.value();
    }

    private static LocalPlayer playerFor(BotContext context) {
        if (context == null || context.isClosed()) {
            return null;
        }
        var minecraft = context.connection().minecraft();
        return minecraft == null ? null : minecraft.player;
    }

    private static MultiPlayerGameMode gameMode(BotContext context) {
        if (context == null || context.isClosed()) {
            return null;
        }
        var minecraft = context.connection().minecraft();
        return minecraft == null ? null : minecraft.gameMode;
    }
}
