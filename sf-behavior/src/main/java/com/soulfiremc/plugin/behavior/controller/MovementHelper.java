package com.soulfiremc.plugin.behavior.controller;

import com.soulfiremc.server.bot.BotConnection;
import com.soulfiremc.sfcore.api.math.LookAtCalculator;
import com.soulfiremc.sfcore.api.math.RotationAngles;
import net.minecraft.client.player.LocalPlayer;

/**
 * Movement and rotation helpers. Movement flags are written through SoulFire's ControlState;
 * SoulFire's input mixin converts them into Minecraft's immutable per-tick input.
 * Combined yaw/pitch rotation is clamped to 45 degrees per tick to avoid abrupt aim changes.
 */
public final class MovementHelper {
    public static final float MAX_ROTATION_DEGREES_PER_TICK = 45.0F;

    private MovementHelper() {
    }

    /** Sets this tick's movement flags in the bot's shared control state. */
    public static void setInput(
        BotConnection bot,
        boolean forward,
        boolean backward,
        boolean left,
        boolean right,
        boolean jump,
        boolean shift,
        boolean sprint
    ) {
        if (bot == null) {
            return;
        }
        var control = bot.controlState();
        control.up(forward);
        control.down(backward);
        control.left(left);
        control.right(right);
        control.jump(jump);
        control.shift(shift);
        control.sprint(sprint);
    }

    /** Resets movement flags so the next client tick produces neutral input. */
    public static void clearInput(BotConnection bot) {
        if (bot != null) {
            bot.controlState().resetAll();
        }
    }

    /** Turns toward a point at the configured angular speed and returns remaining error squared. */
    public static float faceToward(
        LocalPlayer player,
        double targetX,
        double targetEyeY,
        double targetZ,
        RotationAngles.Mutable scratch
    ) {
        if (player == null || scratch == null) {
            return Float.POSITIVE_INFINITY;
        }
        LookAtCalculator.getLookAtAngles(
            player.getX(), player.getEyeY(), player.getZ(),
            targetX, targetEyeY, targetZ,
            scratch);

        var currentYaw = player.getYRot();
        var currentPitch = player.getXRot();
        var yawDelta = wrapDegrees(scratch.yaw() - currentYaw);
        var pitchDelta = scratch.pitch() - currentPitch;
        var deltaSquared = yawDelta * yawDelta + pitchDelta * pitchDelta;
        var maxDeltaSquared = MAX_ROTATION_DEGREES_PER_TICK * MAX_ROTATION_DEGREES_PER_TICK;
        if (deltaSquared > maxDeltaSquared) {
            var scale = MAX_ROTATION_DEGREES_PER_TICK / (float) Math.sqrt(deltaSquared);
            yawDelta *= scale;
            pitchDelta *= scale;
        }
        var newYaw = currentYaw + yawDelta;
        var newPitch = currentPitch + pitchDelta;
        player.setYRot(newYaw);
        player.setXRot(newPitch);
        player.setYHeadRot(newYaw);

        var remainingYaw = wrapDegrees(scratch.yaw() - newYaw);
        var remainingPitch = scratch.pitch() - newPitch;
        return remainingYaw * remainingYaw + remainingPitch * remainingPitch;
    }

    /** Moves forward and jumps only when the player's horizontal collision flag is set. */
    public static void moveForward(BotConnection bot, LocalPlayer player, boolean sprint, boolean jump) {
        if (player == null) {
            return;
        }
        setInput(bot, true, false, false, false, jump, false, sprint);
    }

    /**
     * Moves straight toward a destination, applying the shared turn-rate limit and obstacle jump.
     * The caller handles arrival/braking based on squared distance.
     */
    public static void moveToward(
        BotConnection bot,
        LocalPlayer player,
        double targetX,
        double targetEyeY,
        double targetZ,
        boolean sprint,
        RotationAngles.Mutable scratch
    ) {
        if (player == null) {
            return;
        }
        faceToward(player, targetX, targetEyeY, targetZ, scratch);
        moveForward(bot, player, sprint, player.horizontalCollision);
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
}
