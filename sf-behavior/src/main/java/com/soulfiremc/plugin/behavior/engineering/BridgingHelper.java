package com.soulfiremc.plugin.behavior.engineering;

import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.plugin.behavior.state.EngineeringState;
import com.soulfiremc.sfcore.api.context.ActionPriority;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotResourceLock;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Opt-in one-block gap bridge. It enters sneak before placement and keeps the Bot at the edge until
 * the client world confirms a solid, non-fluid target. A temporary hotbar selection is restored on
 * confirmation, rejection, timeout, mode changes, and plugin shutdown.
 */
public final class BridgingHelper {
    private static final Logger LOGGER = LoggerFactory.getLogger(BridgingHelper.class);
    private static final String OWNER_ID = "sf-behavior:engineering:bridge";
    private static final int MAX_SAFE_GAP = 1;
    private static final int CONFIRMATION_TIMEOUT_TICKS = 8;
    private static final int RETRY_COOLDOWN_TICKS = 10;
    private static final double MAX_HORIZONTAL_COORDINATE = 30_000_000.0D;

    private BridgingHelper() {
    }

    /**
     * Handles a forward-only bridge attempt. Returns true while the helper owns movement this tick;
     * false means normal movement and hazard checks may proceed.
     */
    public static boolean handle(
        BotContext context,
        BehaviorState state,
        LocalPlayer player,
        boolean forward,
        boolean backward,
        boolean left,
        boolean right
    ) {
        if (context == null || context.isClosed() || state == null) {
            return false;
        }
        var engineering = state.engineeringState();
        if (!engineering.bridgeEnabled()) {
            return cancelPendingAndHoldAtEdge(context, engineering, player);
        }
        if (player == null || !forward || backward || left || right || !player.onGround() || player.isFallFlying()) {
            var wasPending = cancelPendingAndHoldAtEdge(context, engineering, player);
            engineering.resetBridgeWarnings();
            return wasPending;
        }

        var level = player.level();
        var direction = player.getDirection();
        var playerX = player.getX();
        var playerY = player.getY();
        var playerZ = player.getZ();
        if (level == null || direction == null
            || !Double.isFinite(playerX) || !Double.isFinite(playerY) || !Double.isFinite(playerZ)
            || Math.abs(playerX) > MAX_HORIZONTAL_COORDINATE || Math.abs(playerZ) > MAX_HORIZONTAL_COORDINATE) {
            return cancelPendingAndHoldAtEdge(context, engineering, player);
        }

        var floorX = floor(playerX);
        var floorY = floor(playerY);
        var floorZ = floor(playerZ);
        var support = engineering.supportScratch().set(floorX, floorY - 1, floorZ);
        if (!level.hasChunkAt(support)) {
            cancel(context, engineering, player);
            holdAtEdge(context);
            warnOnce(context, engineering, "Bridge paused: the support chunk is not loaded; waiting before probing the edge.");
            return true;
        }
        if (!SafeBlockPolicy.hasSolidCollision(level.getBlockState(support), level, support)) {
            cancel(context, engineering, player);
            holdAtEdge(context);
            warnOnce(context, engineering, "Bridge paused: the block underfoot is not safe support.");
            return true;
        }

        var targetX = floorX + direction.getStepX();
        var targetY = floorY - 1;
        var targetZ = floorZ + direction.getStepZ();
        var target = engineering.positionScratch().set(targetX, targetY, targetZ);
        var currentTick = context.resourceLock().currentTick();

        if (engineering.bridgePlacementPending()) {
            return continueConfirmation(
                context, engineering, player, level, target, targetX, targetY, targetZ, currentTick);
        }
        if (!level.hasChunkAt(target)) {
            holdAtEdge(context);
            warnOnce(context, engineering, "Bridge paused: the target chunk is not loaded; waiting before placement.");
            return true;
        }

        BlockState targetState = level.getBlockState(target);
        if (SafeBlockPolicy.hasSolidCollision(targetState, level, target)) {
            engineering.resetBridgeWarnings();
            return false;
        }

        // Do not replace plants, utility blocks, or fluids: this helper places into air only.
        if (!targetState.isAir() || !targetState.getFluidState().isEmpty()) {
            holdAtEdge(context);
            warnOnce(context, engineering, "Bridge paused: the gap target is not safe air.");
            return true;
        }

        var landing = engineering.probeScratch().set(
            targetX + direction.getStepX() * MAX_SAFE_GAP,
            targetY,
            targetZ + direction.getStepZ() * MAX_SAFE_GAP);
        if (!level.hasChunkAt(landing)) {
            holdAtEdge(context);
            warnOnce(context, engineering, "Bridge paused: landing area is not loaded.");
            return true;
        }
        var landingState = level.getBlockState(landing);
        if (!SafeBlockPolicy.hasSolidCollision(landingState, level, landing)
            || landingState.getFluidState().is(FluidTags.LAVA)) {
            holdAtEdge(context);
            warnOnce(context, engineering, "Bridge paused: safe landing is beyond the one-block limit.");
            return true;
        }

        holdAtEdge(context);
        if (currentTick < engineering.nextBridgeAttemptTick()) {
            return true;
        }

        var minecraft = context.connection().minecraft();
        MultiPlayerGameMode gameMode = minecraft == null ? null : minecraft.gameMode;
        if (gameMode == null) {
            return true;
        }
        var inventory = player.getInventory();
        var previousSlot = inventory.getSelectedSlot();
        var usedSlot = previousSlot;
        var hand = selectBuildingHand(player);
        if (hand == null) {
            usedSlot = findBuildingHotbarSlot(player);
            if (usedSlot >= 0) {
                hand = InteractionHand.MAIN_HAND;
            }
        }
        if (hand == null) {
            warnMaterialOnce(context, engineering,
                "Bridge paused: hold an allowlisted building block in either hand or hotbar.");
            engineering.setNextBridgeAttemptTick(saturatingAdd(currentTick, RETRY_COOLDOWN_TICKS));
            return true;
        }

        if (!context.resourceLock().tryAcquire(
            BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID, ActionPriority.SWARM_FORMATION)) {
            return true;
        }
        try {
            if (usedSlot != previousSlot) {
                inventory.setSelectedSlot(usedSlot);
            }
            var hit = new BlockHitResult(
                new Vec3(
                    support.getX() + 0.5D + direction.getStepX() * 0.5D,
                    support.getY() + 0.75D,
                    support.getZ() + 0.5D + direction.getStepZ() * 0.5D),
                direction,
                support,
                false);
            var swingAnimation = player.getItemInHand(hand).getInteractAnimation();
            var result = gameMode.useItemOn(player, hand, hit);
            if (result instanceof InteractionResult.Success success
                && success.swingSource() == InteractionResult.SwingSource.PREDICTED) {
                player.swing(hand, swingAnimation, false);
            }
            if (result instanceof InteractionResult.Success) {
                var deadline = saturatingAdd(currentTick, CONFIRMATION_TIMEOUT_TICKS);
                if (!engineering.beginBridgePlacement(
                    targetX, targetY, targetZ, previousSlot, usedSlot, deadline)) {
                    restoreHotbarSlot(inventory, usedSlot, previousSlot);
                    engineering.setNextBridgeAttemptTick(saturatingAdd(currentTick, RETRY_COOLDOWN_TICKS));
                    return true;
                }
                engineering.setNextBridgeAttemptTick(saturatingAdd(currentTick, 2L));
                engineering.resetBridgeWarnings();
            } else {
                restoreHotbarSlot(inventory, usedSlot, previousSlot);
                engineering.setNextBridgeAttemptTick(saturatingAdd(currentTick, RETRY_COOLDOWN_TICKS));
                warnOnce(context, engineering, "Bridge paused: the server did not accept the block placement.");
            }
        } catch (RuntimeException failure) {
            restoreHotbarSlot(inventory, usedSlot, previousSlot);
            LOGGER.debug("Safe bridge placement failed for bot {}", context.getBotName(), failure);
            engineering.setNextBridgeAttemptTick(saturatingAdd(currentTick, RETRY_COOLDOWN_TICKS));
        } finally {
            context.resourceLock().release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
        }
        return true;
    }

    /**
     * Cancels a pending placement on the Bot tick and holds the Bot at the edge for this tick, so a
     * mode switch cannot turn the cancellation tick into an unguarded step into the same gap.
     */
    public static boolean cancelForTick(BotContext context, BehaviorState state, LocalPlayer player) {
        if (context == null || context.isClosed() || state == null) {
            return false;
        }
        var engineering = state.engineeringState();
        var wasPending = engineering.bridgePlacementPending();
        cancel(context, engineering, player);
        if (wasPending) {
            holdAtEdgeForCancellationTick(context);
        }
        return wasPending;
    }

    /** Restores a pending bridge selection and clears its confirmation state. */
    public static void cancel(BotContext context, BehaviorState state, LocalPlayer player) {
        if (state == null) {
            return;
        }
        cancel(context, state.engineeringState(), player);
    }

    private static boolean continueConfirmation(
        BotContext context,
        EngineeringState engineering,
        LocalPlayer player,
        net.minecraft.world.level.Level level,
        net.minecraft.core.BlockPos.MutableBlockPos target,
        int targetX,
        int targetY,
        int targetZ,
        long currentTick
    ) {
        if (engineering.bridgeTargetX() != targetX
            || engineering.bridgeTargetY() != targetY
            || engineering.bridgeTargetZ() != targetZ) {
            cancel(context, engineering, player);
            holdAtEdgeForCancellationTick(context);
            warnOnce(context, engineering, "Bridge paused: movement changed before placement was confirmed.");
            return true;
        }
        if (!level.hasChunkAt(target)) {
            cancel(context, engineering, player);
            holdAtEdgeForCancellationTick(context);
            warnOnce(context, engineering, "Bridge paused: the placement target chunk unloaded.");
            return true;
        }
        var targetState = level.getBlockState(target);
        if (SafeBlockPolicy.hasSolidCollision(targetState, level, target)
            && !targetState.getFluidState().is(FluidTags.LAVA)) {
            restoreBridgeSelection(engineering, player);
            engineering.clearBridgePlacement();
            engineering.resetBridgeWarnings();
            return false;
        }
        if (currentTick > engineering.bridgeConfirmationDeadlineTick()) {
            cancel(context, engineering, player);
            holdAtEdgeForCancellationTick(context);
            engineering.setNextBridgeAttemptTick(saturatingAdd(currentTick, RETRY_COOLDOWN_TICKS));
            warnOnce(context, engineering, "Bridge paused: placement was not confirmed; staying at the edge.");
            return true;
        }
        if (!targetState.isAir() || !targetState.getFluidState().isEmpty()) {
            cancel(context, engineering, player);
            holdAtEdgeForCancellationTick(context);
            engineering.setNextBridgeAttemptTick(saturatingAdd(currentTick, RETRY_COOLDOWN_TICKS));
            warnOnce(context, engineering, "Bridge paused: the target changed to a protected block or fluid.");
            return true;
        }
        holdAtEdge(context);
        return true;
    }

    static InteractionHand selectBuildingHand(LocalPlayer player) {
        if (player == null) {
            return null;
        }
        ItemStack mainHand = player.getMainHandItem();
        if (SafeBlockPolicy.isSafeBuildingStack(mainHand)) {
            return InteractionHand.MAIN_HAND;
        }
        ItemStack offhand = player.getOffhandItem();
        return SafeBlockPolicy.isSafeBuildingStack(offhand) ? InteractionHand.OFF_HAND : null;
    }

    private static int findBuildingHotbarSlot(LocalPlayer player) {
        var inventory = player.getInventory();
        for (var slot = 0; slot < 9; slot++) {
            if (SafeBlockPolicy.isSafeBuildingStack(inventory.getItem(slot))) {
                return slot;
            }
        }
        return -1;
    }

    /** Cancels and claims the movement tick whenever placement confirmation was still pending. */
    private static boolean cancelPendingAndHoldAtEdge(
        BotContext context,
        EngineeringState engineering,
        LocalPlayer player
    ) {
        var wasPending = engineering.bridgePlacementPending();
        cancel(context, engineering, player);
        if (wasPending) {
            holdAtEdgeForCancellationTick(context);
        }
        return wasPending;
    }

    private static void holdAtEdgeForCancellationTick(BotContext context) {
        holdAtEdge(context);
    }

    private static void cancel(BotContext context, EngineeringState engineering, LocalPlayer player) {
        if (!engineering.bridgePlacementPending()) {
            return;
        }
        restoreBridgeSelection(engineering, player);
        engineering.clearBridgePlacement();
        if (context != null && !context.isClosed()) {
            context.resourceLock().release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
        }
    }

    private static void restoreBridgeSelection(EngineeringState engineering, LocalPlayer player) {
        if (player == null || player.isRemoved()) {
            return;
        }
        restoreHotbarSlot(
            player.getInventory(), engineering.bridgeUsedHotbarSlot(), engineering.bridgePreviousHotbarSlot());
    }

    private static void restoreHotbarSlot(
        net.minecraft.world.entity.player.Inventory inventory,
        int usedSlot,
        int previousSlot
    ) {
        if (usedSlot >= 0 && usedSlot <= 8 && previousSlot >= 0 && previousSlot <= 8
            && inventory.getSelectedSlot() == usedSlot) {
            inventory.setSelectedSlot(previousSlot);
        }
    }

    private static void holdAtEdge(BotContext context) {
        // Protect the edge hold from later listeners in this same Tick.
        context.resourceLock().tryAcquireForCurrentTick(
            BotResourceLock.ResourceType.MOVEMENT, OWNER_ID, ActionPriority.BRIDGE_CANCEL_HOLD);
        var control = context.connection().controlState();
        control.up(false);
        control.down(false);
        control.left(false);
        control.right(false);
        control.jump(false);
        control.sprint(false);
        control.shift(true);
    }

    private static void warnMaterialOnce(BotContext context, EngineeringState engineering, String message) {
        if (engineering.markBridgeMaterialWarning()) {
            context.connection().sendChatMessage("[sf-behavior] " + message);
        }
    }

    private static void warnOnce(BotContext context, EngineeringState engineering, String message) {
        if (engineering.markBridgeSafetyWarning()) {
            context.connection().sendChatMessage("[sf-behavior] " + message);
        }
    }

    private static int floor(double value) {
        return (int) Math.floor(value);
    }

    private static long saturatingAdd(long value, long increment) {
        return value > Long.MAX_VALUE - increment ? Long.MAX_VALUE : value + increment;
    }
}
