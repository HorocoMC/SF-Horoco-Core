package com.soulfiremc.plugin.behavior.engineering;

import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.plugin.behavior.state.EngineeringState;
import com.soulfiremc.sfcore.api.context.ActionPriority;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotResourceLock;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Opt-in, bounded one-block scaffold steps for two- or three-block walls. It places only directly
 * beneath the Bot while airborne with clearance, stops after three steps, and never replaces blocks.
 */
public final class ScaffoldingHelper {
    private static final Logger LOGGER = LoggerFactory.getLogger(ScaffoldingHelper.class);
    private static final String OWNER_ID = "sf-behavior:engineering:scaffold";
    private static final int PLACE_COOLDOWN_TICKS = 12;
    private static final double MIN_FEET_CLEARANCE = 0.05D;
    private static final double NEAR_APEX_UPWARD_VELOCITY = 0.12D;
    private static final double NEAR_APEX_DOWNWARD_VELOCITY = -0.08D;

    private ScaffoldingHelper() {
    }

    /**
     * Consumes forward movement only while an enabled, supported scaffold step is active.
     * Returning false leaves ordinary movement and the standard gap brake in control.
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
        if (context == null || context.isClosed() || state == null || player == null) {
            return false;
        }
        var engineering = state.engineeringState();
        if (!engineering.scaffoldEnabled()) {
            return false;
        }
        if (!forward || backward || left || right || player.isFallFlying()) {
            engineering.resetScaffoldProgress();
            return false;
        }

        Level level = player.level();
        if (level == null) {
            return false;
        }
        var playerX = player.getX();
        var playerY = player.getY();
        var playerZ = player.getZ();
        if (!Double.isFinite(playerX) || !Double.isFinite(playerY) || !Double.isFinite(playerZ)) {
            return false;
        }
        var direction = player.getDirection();
        if (direction == null) {
            return false;
        }
        var floorX = floor(playerX);
        var floorY = floor(playerY);
        var floorZ = floor(playerZ);
        BlockPos.MutableBlockPos front = engineering.probeScratch().set(
            floorX + direction.getStepX(), floorY, floorZ + direction.getStepZ());
        if (!level.hasChunkAt(front)) {
            hold(context, false, false);
            return true;
        }
        BlockState feetBlock = level.getBlockState(front);
        var wallAtFeet = SafeBlockPolicy.hasSolidCollision(feetBlock, level, front);
        front.set(floorX + direction.getStepX(), floorY + 1, floorZ + direction.getStepZ());
        if (!level.hasChunkAt(front)) {
            hold(context, false, false);
            return true;
        }
        BlockState headBlock = level.getBlockState(front);
        var wallAtHead = SafeBlockPolicy.hasSolidCollision(headBlock, level, front);
        if (!wallAtFeet || !wallAtHead) {
            engineering.resetScaffoldProgress();
            return false;
        }

        if (player.onGround()) {
            engineering.setScaffoldPlacedThisJump(false);
        }
        engineering.tickScaffoldCooldown();
        if (engineering.scaffoldSteps() >= EngineeringState.MAX_SCAFFOLD_STEPS) {
            hold(context, false, false);
            if (engineering.markScaffoldWarning()) {
                context.connection().sendChatMessage("[sf-behavior] Scaffold paused after three steps; clear the route or disable it.");
            }
            return true;
        }

        if (player.onGround()) {
            if (engineering.scaffoldCooldownTicks() > 0) {
                hold(context, false, false);
                return true;
            }
            hold(context, true, true);
            return true;
        }

        hold(context, true, false);
        if (engineering.scaffoldPlacedThisJump()) {
            return true;
        }
        var velocity = player.getDeltaMovement();
        if (velocity == null) {
            return true;
        }
        var verticalVelocity = velocity.y;
        if (verticalVelocity > NEAR_APEX_UPWARD_VELOCITY
            || verticalVelocity < NEAR_APEX_DOWNWARD_VELOCITY
            || player.fallDistance > 0.1F) {
            return true;
        }

        var targetX = floor(playerX);
        var targetY = floor(playerY) - 1;
        var targetZ = floor(playerZ);
        if (playerY - (targetY + 1.0D) < MIN_FEET_CLEARANCE) {
            return true;
        }
        BlockPos.MutableBlockPos target = engineering.positionScratch().set(targetX, targetY, targetZ);
        if (!level.hasChunkAt(target)) {
            hold(context, false, false);
            return true;
        }
        if (!level.getBlockState(target).isAir()) {
            return true;
        }
        BlockPos.MutableBlockPos support = engineering.supportScratch().set(targetX, targetY - 1, targetZ);
        if (!level.hasChunkAt(support)) {
            hold(context, false, false);
            return true;
        }
        BlockState supportState = level.getBlockState(support);
        if (!SafeBlockPolicy.hasSolidCollision(supportState, level, support)) {
            return true;
        }

        var minecraft = context.connection().minecraft();
        MultiPlayerGameMode gameMode = minecraft == null ? null : minecraft.gameMode;
        var hand = BridgingHelper.selectBuildingHand(player);
        if (gameMode == null || hand == null) {
            if (engineering.markScaffoldWarning()) {
                context.connection().sendChatMessage("[sf-behavior] Scaffold paused: hold an allowlisted building block in either hand.");
            }
            return true;
        }
        if (!context.resourceLock().tryAcquire(
            BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID, ActionPriority.SWARM_FORMATION)) {
            return true;
        }
        try {
            var hit = new BlockHitResult(
                new Vec3(support.getX() + 0.5D, support.getY() + 1.0D, support.getZ() + 0.5D),
                Direction.UP,
                support,
                false);
            var swingAnimation = player.getItemInHand(hand).getInteractAnimation();
            var placementResult = gameMode.useItemOn(player, hand, hit);
            if (placementResult instanceof InteractionResult.Success success
                && success.swingSource() == InteractionResult.SwingSource.PREDICTED) {
                player.swing(hand, swingAnimation, false);
            }
            if (placementResult instanceof InteractionResult.Success) {
                engineering.setScaffoldPlacedThisJump(true);
                engineering.incrementScaffoldSteps();
                engineering.resetScaffoldWarning();
            }
            engineering.setScaffoldCooldownTicks(PLACE_COOLDOWN_TICKS);
        } catch (RuntimeException failure) {
            LOGGER.debug("Safe scaffold placement failed for bot {}", context.getBotName(), failure);
            engineering.setScaffoldCooldownTicks(PLACE_COOLDOWN_TICKS);
        } finally {
            context.resourceLock().release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
        }
        return true;
    }

    private static void hold(BotContext context, boolean forward, boolean jump) {
        var control = context.connection().controlState();
        control.up(forward);
        control.down(false);
        control.left(false);
        control.right(false);
        control.jump(jump);
        control.shift(false);
        control.sprint(false);
    }

    private static int floor(double value) {
        return (int) Math.floor(value);
    }
}
