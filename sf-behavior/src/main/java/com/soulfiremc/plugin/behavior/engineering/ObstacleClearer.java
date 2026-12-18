package com.soulfiremc.plugin.behavior.engineering;

import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.plugin.behavior.state.EngineeringState;
import com.soulfiremc.plugin.behavior.survival.EquipmentDurability;
import com.soulfiremc.sfcore.api.context.ActionPriority;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotResourceLock;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Explicit, short-range 1x2 path clearing. Only common natural blocks on a four-block corridor
 * whitelist can be broken; block entities, fluids, gravity blocks, and special blocks are rejected.
 * Minecraft does not retain block-placement provenance, so invoke this only in an authorized area:
 * a player-built wall made from a whitelisted natural material is indistinguishable from terrain.
 */
public final class ObstacleClearer {
    private static final Logger LOGGER = LoggerFactory.getLogger(ObstacleClearer.class);
    private static final String OWNER_ID = "sf-behavior:engineering:clear";
    private static final int MAX_ESTIMATED_MINING_TICKS = 600;
    private static final int MINING_TICK_GRACE = 40;
    private static final double MAX_WORLD_HORIZONTAL_COORDINATE = 30_000_000.0D;

    private ObstacleClearer() {
    }

    /**
     * Runs one tick of an explicitly requested clear operation. Returns true while clearing owns
     * the behavior tick so navigation cannot issue movement over the same Bot inputs.
     */
    public static boolean tick(BotContext context, BehaviorState state, LocalPlayer player) {
        if (context == null || context.isClosed() || state == null) {
            return false;
        }
        var engineering = state.engineeringState();
        if (!engineering.clearActive()) {
            if (engineering.miningActive()) {
                stopMining(context, engineering, player, true);
            }
            return false;
        }
        if (player == null || player.isRemoved() || player.isFallFlying() || player.isPassenger()
            || !player.onGround() || player.hasContainerOpen()
            || !player.inventoryMenu.getCarried().isEmpty()
            || !Double.isFinite(player.getX()) || !Double.isFinite(player.getY()) || !Double.isFinite(player.getZ())
            || Math.abs(player.getX()) > MAX_WORLD_HORIZONTAL_COORDINATE
            || Math.abs(player.getZ()) > MAX_WORLD_HORIZONTAL_COORDINATE
            || player.getY() < -2_048.0D || player.getY() > 30_000.0D) {
            cancel(context, state, player, "[sf-behavior] Clear cancelled: player, movement, or inventory state is unsafe.");
            return true;
        }

        var minecraft = context.connection().minecraft();
        MultiPlayerGameMode gameMode = minecraft == null ? null : minecraft.gameMode;
        Level level = player.level();
        if (gameMode == null || level == null) {
            cancel(context, state, player, "[sf-behavior] Clear cancelled: game mode is unavailable.");
            return true;
        }
        if (!acquireMovement(context)) {
            pauseMining(context, engineering, player, gameMode);
            return true;
        }
        if (!acquireMainHand(context)) {
            pauseMining(context, engineering, player, gameMode);
            holdPosition(context);
            return true;
        }
        holdPosition(context);

        try {
            if (engineering.miningActive()) {
                return continueCurrentBlock(context, state, engineering, player, level, gameMode);
            }
            return findAndStartNextBlock(context, state, engineering, player, level, gameMode);
        } catch (RuntimeException failure) {
            LOGGER.debug("Safe obstacle clearing failed for bot {}", context.getBotName(), failure);
            cancel(context, state, player);
            return true;
        }
    }

    /** Stops any active destroy action and restores the previous hotbar selection if still owned. */
    public static void cancel(BotContext context, BehaviorState state, LocalPlayer player) {
        if (state == null) {
            return;
        }
        var engineering = state.engineeringState();
        engineering.stopClear();
        if (engineering.miningActive()) {
            stopMining(context, engineering, player, true);
        } else if (context != null && !context.isClosed()) {
            releaseActionResources(context);
        }
    }

    private static void cancel(
        BotContext context,
        BehaviorState state,
        LocalPlayer player,
        String message
    ) {
        cancel(context, state, player);
        if (context != null && !context.isClosed()) {
            context.connection().sendChatMessage(message);
        }
    }

    private static boolean findAndStartNextBlock(
        BotContext context,
        BehaviorState state,
        EngineeringState engineering,
        LocalPlayer player,
        Level level,
        MultiPlayerGameMode gameMode
    ) {
        Direction direction = player.getDirection();
        if (direction == null) {
            finishWithMessage(context, state, player, "[sf-behavior] Clear stopped: player direction is unavailable.");
            return true;
        }
        var originX = floor(player.getX());
        var originY = floor(player.getY());
        var originZ = floor(player.getZ());
        var worldKey = level.dimension();
        var nowNanos = System.nanoTime();
        BlockPos.MutableBlockPos position = engineering.positionScratch();
        for (var distance = 1; distance <= engineering.clearDistance(); distance++) {
            var blockX = originX + direction.getStepX() * distance;
            var blockZ = originZ + direction.getStepZ() * distance;
            for (var height = 0; height < 2; height++) {
                position.set(blockX, originY + height, blockZ);
                if (!level.hasChunkAt(position)) {
                    finishWithMessage(context, state, player,
                        "[sf-behavior] Clear stopped: the corridor leaves loaded chunks.");
                    return true;
                }
                BlockState blockState = level.getBlockState(position);
                if (!blockState.getFluidState().isEmpty()) {
                    finishWithMessage(context, state, player,
                        "[sf-behavior] Clear stopped: a fluid occupies the corridor at "
                            + blockX + " " + (originY + height) + " " + blockZ + ".");
                    return true;
                }
                if (!SafeBlockPolicy.hasSolidCollision(blockState, level, position)) {
                    continue;
                }
                if (engineering.isMiningTargetBlacklisted(position, worldKey, nowNanos)) {
                    finishWithMessage(context, state, player,
                        "[sf-behavior] Clear stopped: a block at " + blockX + " " + (originY + height) + " "
                            + blockZ + " was unbreakable and is blacklisted for 60 seconds; route around it.");
                    return true;
                }
                if (!SafeBlockPolicy.isSafeNaturalObstacle(blockState)) {
                    finishWithMessage(context, state, player,
                        "[sf-behavior] Clear stopped: protected or non-whitelisted block at "
                            + blockX + " " + (originY + height) + " " + blockZ + ".");
                    return true;
                }
                if (!startMining(engineering, player, level, gameMode, blockState,
                    blockX, originY + height, blockZ, direction.getOpposite())) {
                    finishWithMessage(context, state, player, "[sf-behavior] Clear stopped: could not start mining safely.");
                    return true;
                }
                return true;
            }
        }

        engineering.stopClear();
        releaseActionResources(context);
        context.connection().sendChatMessage("[sf-behavior] Safe corridor clear.");
        return false;
    }

    private static boolean startMining(
        EngineeringState engineering,
        LocalPlayer player,
        Level level,
        MultiPlayerGameMode gameMode,
        BlockState blockState,
        int x,
        int y,
        int z,
        Direction face
    ) {
        Inventory inventory = player.getInventory();
        var previousSlot = inventory.getSelectedSlot();
        var toolSlot = bestHotbarTool(inventory, blockState, previousSlot);
        if (toolSlot < 0) {
            return false;
        }
        if (toolSlot != previousSlot) {
            inventory.setSelectedSlot(toolSlot);
        }
        BlockPos target = new BlockPos(x, y, z);
        var expectedTicks = estimateMiningTicks(player, level, target, blockState);
        if (expectedTicks < 1) {
            engineering.blacklistMiningTarget(target, level.dimension(), System.nanoTime());
            restoreHotbarSlot(inventory, toolSlot, previousSlot);
            return false;
        }
        try {
            // START is sent once for this target. Later ticks advance the same game-mode action.
            if (!gameMode.startDestroyBlock(target, face)) {
                restoreHotbarSlot(inventory, toolSlot, previousSlot);
                return false;
            }
            player.swing(
                InteractionHand.MAIN_HAND,
                player.getItemInHand(InteractionHand.MAIN_HAND).getAttackAnimation(),
                false);
            engineering.setMiningTarget(target, face, previousSlot, toolSlot, expectedTicks);
            return true;
        } catch (RuntimeException failure) {
            try {
                gameMode.stopDestroyBlock();
            } catch (RuntimeException stopFailure) {
                failure.addSuppressed(stopFailure);
            }
            restoreHotbarSlot(inventory, toolSlot, previousSlot);
            throw failure;
        }
    }

    private static boolean continueCurrentBlock(
        BotContext context,
        BehaviorState state,
        EngineeringState engineering,
        LocalPlayer player,
        Level level,
        MultiPlayerGameMode gameMode
    ) {
        if (engineering.miningPhase() == EngineeringState.MiningPhase.DESTROYED) {
            engineering.clearMiningTarget();
            context.resourceLock().release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
            return true;
        }
        BlockPos target = engineering.miningPosition();
        if (target == null) {
            engineering.clearMiningTarget();
            return true;
        }
        if (!level.hasChunkAt(target)) {
            finishWithMessage(context, state, player, "[sf-behavior] Clear stopped: target chunk unloaded.");
            return true;
        }
        BlockState blockState = level.getBlockState(target);
        if (blockState.isAir()) {
            // Another update removed the target; abort our outstanding destroy action once.
            stopGameModeDestroy(gameMode, context);
            engineering.markMiningDestroyed();
            restoreTool(engineering, player);
            return true;
        }
        if (!SafeBlockPolicy.isSafeNaturalObstacle(blockState)) {
            finishWithMessage(context, state, player,
                "[sf-behavior] Clear stopped: target changed to a protected block.");
            return true;
        }
        if (engineering.miningTicksElapsed()
            > engineering.expectedMiningTicks() + MINING_TICK_GRACE) {
            engineering.blacklistMiningTarget(target, level.dimension(), System.nanoTime());
            finishWithMessage(context, state, player,
                "[sf-behavior] Clear stopped: mining exceeded its safe time limit; the coordinate is blacklisted "
                    + "for 60 seconds so navigation can route around it.");
            return true;
        }

        // continueDestroyBlock advances the existing action and sends STOP when the block breaks.
        var destroyed = gameMode.continueDestroyBlock(target, engineering.miningFace());
        engineering.advanceMiningTick();
        player.swing(
            InteractionHand.MAIN_HAND,
            player.getItemInHand(InteractionHand.MAIN_HAND).getAttackAnimation(),
            false);
        var targetStillLoaded = level.hasChunkAt(target);
        if (destroyed || (targetStillLoaded && level.getBlockState(target).isAir())) {
            engineering.markMiningDestroyed();
            restoreTool(engineering, player);
        }
        return true;
    }

    /** Estimates game-mode break time from hardness, the selected tool, and harvest eligibility. */
    private static int estimateMiningTicks(LocalPlayer player, Level level, BlockPos target, BlockState state) {
        var hardness = state.getDestroySpeed(level, target);
        if (!Float.isFinite(hardness) || hardness < 0.0F) {
            return -1;
        }
        if (hardness == 0.0F) {
            return 1;
        }
        var destroySpeed = player.getDestroySpeed(state);
        if (!Float.isFinite(destroySpeed) || destroySpeed <= 0.0F) {
            return -1;
        }
        var divisor = player.hasCorrectToolForDrops(state) ? 30.0D : 100.0D;
        var progressPerTick = destroySpeed / hardness / divisor;
        if (!Double.isFinite(progressPerTick) || progressPerTick <= 0.0D) {
            return -1;
        }
        var ticks = Math.ceil(1.0D / progressPerTick);
        if (!Double.isFinite(ticks) || ticks > MAX_ESTIMATED_MINING_TICKS) {
            return MAX_ESTIMATED_MINING_TICKS;
        }
        return Math.max(1, (int) ticks);
    }

    private static int bestHotbarTool(Inventory inventory, BlockState blockState, int selectedSlot) {
        var safeSelectedSlot = Math.max(0, Math.min(8, selectedSlot));
        var bestSlot = -1;
        var bestSpeed = Float.NEGATIVE_INFINITY;
        for (var slot = 0; slot < 9; slot++) {
            var candidate = inventory.getItem(slot);
            if (candidate.isEmpty()
                || !EquipmentDurability.meetsMinimum(
                    candidate, EquipmentDurability.MIN_TOOL_REMAINING_DURABILITY)) {
                continue;
            }
            var speed = candidate.getDestroySpeed(blockState);
            if (!Float.isFinite(speed)) {
                continue;
            }
            if (speed > bestSpeed || (speed == bestSpeed && slot == safeSelectedSlot)) {
                bestSpeed = speed;
                bestSlot = slot;
            }
        }
        return bestSlot;
    }

    private static boolean acquireMovement(BotContext context) {
        return context.resourceLock().tryAcquire(
            BotResourceLock.ResourceType.MOVEMENT, OWNER_ID, ActionPriority.SWARM_FORMATION);
    }

    private static boolean acquireMainHand(BotContext context) {
        return context.resourceLock().tryAcquire(
            BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID, ActionPriority.SWARM_FORMATION);
    }

    /** Pauses and restores a multi-tick destroy action while preserving the Bot's movement hold. */
    private static void pauseMining(
        BotContext context,
        EngineeringState engineering,
        LocalPlayer player,
        MultiPlayerGameMode gameMode
    ) {
        if (!engineering.miningActive()) {
            return;
        }
        if (isDestroyActionActive(engineering)) {
            stopGameModeDestroy(gameMode, context);
        }
        restoreTool(engineering, player);
        engineering.clearMiningTarget();
        context.resourceLock().release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
    }

    private static void holdPosition(BotContext context) {
        var control = context.connection().controlState();
        control.up(false);
        control.down(false);
        control.left(false);
        control.right(false);
        control.jump(false);
        control.shift(false);
        control.sprint(false);
    }

    private static void finishWithMessage(
        BotContext context,
        BehaviorState state,
        LocalPlayer player,
        String message
    ) {
        cancel(context, state, player, message);
    }

    private static void stopMining(
        BotContext context,
        EngineeringState engineering,
        LocalPlayer player,
        boolean restoreTool
    ) {
        if (context != null && !context.isClosed() && isDestroyActionActive(engineering)) {
            var minecraft = context.connection().minecraft();
            MultiPlayerGameMode gameMode = minecraft == null ? null : minecraft.gameMode;
            stopGameModeDestroy(gameMode, context);
        }
        if (restoreTool) {
            restoreTool(engineering, player);
        }
        engineering.clearMiningTarget();
        if (context != null && !context.isClosed()) {
            releaseActionResources(context);
        }
    }

    private static boolean isDestroyActionActive(EngineeringState engineering) {
        return engineering.miningPhase() == EngineeringState.MiningPhase.STARTING
            || engineering.miningPhase() == EngineeringState.MiningPhase.DIGGING;
    }

    private static void stopGameModeDestroy(MultiPlayerGameMode gameMode, BotContext context) {
        if (gameMode == null) {
            return;
        }
        try {
            gameMode.stopDestroyBlock();
        } catch (RuntimeException failure) {
            if (context != null) {
                LOGGER.debug("Could not stop obstacle mining for bot {}", context.getBotName(), failure);
            }
        }
    }

    private static void releaseActionResources(BotContext context) {
        context.resourceLock().release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
        context.resourceLock().release(BotResourceLock.ResourceType.MOVEMENT, OWNER_ID);
    }

    private static void restoreTool(EngineeringState engineering, LocalPlayer player) {
        if (player == null || player.isRemoved()) {
            return;
        }
        Inventory inventory = player.getInventory();
        var toolSlot = engineering.toolHotbarSlot();
        var previousSlot = engineering.previousHotbarSlot();
        restoreHotbarSlot(inventory, toolSlot, previousSlot);
    }

    private static void restoreHotbarSlot(Inventory inventory, int toolSlot, int previousSlot) {
        if (toolSlot >= 0 && toolSlot <= 8 && previousSlot >= 0 && previousSlot <= 8
            && inventory.getSelectedSlot() == toolSlot) {
            inventory.setSelectedSlot(previousSlot);
        }
    }

    private static int floor(double value) {
        return (int) Math.floor(value);
    }
}
