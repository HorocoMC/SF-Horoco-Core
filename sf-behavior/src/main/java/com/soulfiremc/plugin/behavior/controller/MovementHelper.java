package com.soulfiremc.plugin.behavior.controller;

import com.soulfiremc.server.bot.BotConnection;
import com.soulfiremc.sfcore.api.math.LookAtCalculator;
import com.soulfiremc.sfcore.api.math.RotationAngles;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;

/**
 * Input and rotation helpers for Minecraft's ClientInput / immutable Input model.
 *
 * <p>Input records and move vectors are precomputed once, so movement updates do not allocate per
 * tick. No legacy scalar impulse fields are used. Combined yaw/pitch rotation is clamped to 45
 * degrees per tick to avoid abrupt aim changes.</p>
 */
public final class MovementHelper {
    public static final float MAX_ROTATION_DEGREES_PER_TICK = 45.0F;

    private static final Input[] INPUTS = createInputs();
    private static final Vec2[] MOVE_VECTORS = createMoveVectors();

    private MovementHelper() {
    }

    /** Sets one immutable movement input and its corresponding ClientInput move vector. */
    public static void setInput(
        BotConnection bot,
        LocalPlayer player,
        boolean forward,
        boolean backward,
        boolean left,
        boolean right,
        boolean jump,
        boolean shift,
        boolean sprint
    ) {
        if (player == null) {
            return;
        }
        if (bot != null) {
            var control = bot.controlState();
            control.setUp(forward);
            control.setDown(backward);
            control.setLeft(left);
            control.setRight(right);
            control.setJump(jump);
            control.setShift(shift);
            control.setSprint(sprint);
        }
        var inputIndex = (forward ? 1 : 0)
            | (backward ? 1 << 1 : 0)
            | (left ? 1 << 2 : 0)
            | (right ? 1 << 3 : 0)
            | (jump ? 1 << 4 : 0)
            | (shift ? 1 << 5 : 0)
            | (sprint ? 1 << 6 : 0);
        player.input.keyPresses = INPUTS[inputIndex];

        var x = (left ? 1 : 0) - (right ? 1 : 0);
        var y = (forward ? 1 : 0) - (backward ? 1 : 0);
        player.input.moveVector = MOVE_VECTORS[(x + 1) * 3 + y + 1];
    }

    /** Installs a cached all-false Input and zero moveVector for a one-shot stop/reset. */
    public static void clearInput(BotConnection bot, LocalPlayer player) {
        if (bot != null) {
            bot.controlState().resetAll();
        }
        if (player == null) {
            return;
        }
        player.input.keyPresses = INPUTS[0];
        player.input.moveVector = Vec2.ZERO;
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
        setInput(bot, player, true, false, false, false, jump, false, sprint);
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
        faceToward(player, targetX, targetEyeY, targetZ, scratch);
        moveForward(bot, player, sprint, player.horizontalCollision);
    }

    private static Input[] createInputs() {
        var inputs = new Input[1 << 7];
        for (var mask = 0; mask < inputs.length; mask++) {
            inputs[mask] = new Input(
                (mask & 1) != 0,
                (mask & (1 << 1)) != 0,
                (mask & (1 << 2)) != 0,
                (mask & (1 << 3)) != 0,
                (mask & (1 << 4)) != 0,
                (mask & (1 << 5)) != 0,
                (mask & (1 << 6)) != 0);
        }
        return inputs;
    }

    private static Vec2[] createMoveVectors() {
        var vectors = new Vec2[9];
        for (var x = -1; x <= 1; x++) {
            for (var y = -1; y <= 1; y++) {
                var lengthSquared = x * x + y * y;
                if (lengthSquared == 0) {
                    vectors[(x + 1) * 3 + y + 1] = Vec2.ZERO;
                } else {
                    var scale = lengthSquared > 1 ? (float) (1.0D / Math.sqrt(lengthSquared)) : 1.0F;
                    vectors[(x + 1) * 3 + y + 1] = new Vec2(x * scale, y * scale);
                }
            }
        }
        return vectors;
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
