package com.soulfiremc.sfcore.api.math;

import java.util.Objects;

/**
 * 视角朝向（Yaw/Pitch）安全数学工具。
 *
 * <p>纯函数、无状态、线程安全。公式与 SoulFire 的
 * {@code BotRotationController.calculateLookAtRotation} 保持一致：</p>
 * <ul>
 *   <li>Yaw：{@code degrees(atan2(dz, dx)) - 90}，水平分量为零时使用中性值 0，并规范化到 {@code [-180, 180]}；</li>
 *   <li>Pitch：{@code -degrees(atan2(dy, horizontalDistance))}，钳制到 {@code [-90, 90]}。</li>
 * </ul>
 *
 * <p>普通调用返回不可变 {@link RotationAngles}。每 Tick 高频调用应使用带
 * {@link RotationAngles.Mutable} 输出参数的重载并复用同一容器，从而避免数组、记录或
 * 临时对象分配。距离阈值使用平方距离比较，只有实际计算 pitch 时才计算水平距离。</p>
 */
public final class LookAtCalculator {
    /** 平方距离小于等于该值时视为重合（单位为方块平方）。 */
    private static final double MIN_DISTANCE_SQUARED = 1.0E-12D;
    /** Finite calculations never produce this NaN payload; it marks an invalid/degenerate result. */
    private static final long INVALID_RESULT = pack(Float.NaN, Float.NaN);

    /** 工具类，禁止实例化。 */
    private LookAtCalculator() {
    }

    /**
     * 计算从起始点（眼部位置）看向目标点所需角度，返回不可变结果。
     *
     * <p>此便捷方法每次会创建一个 {@link RotationAngles}。用于高频 Tick 的调用方应改用
     * 带可复用 {@link RotationAngles.Mutable} 输出容器的重载。</p>
     *
     * @param fromX    起始点 X 坐标
     * @param fromEyeY 起始点眼部 Y 坐标
     * @param fromZ    起始点 Z 坐标
     * @param toX      目标点 X 坐标
     * @param toEyeY   目标点眼部 Y 坐标
     * @param toZ      目标点 Z 坐标
     * @return 规范化后的视角结果；输入无效或两点近似重合时返回 {@link RotationAngles#ZERO}
     */
    public static RotationAngles getLookAtAngles(
        double fromX, double fromEyeY, double fromZ,
        double toX, double toEyeY, double toZ
    ) {
        var packed = calculatePacked(fromX, fromEyeY, fromZ, toX, toEyeY, toZ);
        if (packed == INVALID_RESULT) {
            return RotationAngles.ZERO;
        }
        return new RotationAngles(unpackYaw(packed), unpackPitch(packed));
    }

    /**
     * 计算看向目标点所需角度，并将结果写入调用方提供的可复用容器。
     *
     * <p>正常执行路径不创建数组、记录或临时对象，适用于每 Bot 每 Tick 的高频调用。
     * {@code output} 必须由调用方独占；不要跨 Bot 或跨线程并发复用同一个容器。</p>
     *
     * @param fromX    起始点 X 坐标
     * @param fromEyeY 起始点眼部 Y 坐标
     * @param fromZ    起始点 Z 坐标
     * @param toX      目标点 X 坐标
     * @param toEyeY   目标点眼部 Y 坐标
     * @param toZ      目标点 Z 坐标
     * @param output   调用方拥有并复用的输出容器，不能为 null
     * @return 同一个 {@code output} 实例
     * @throws NullPointerException 若 {@code output} 为 null
     */
    public static RotationAngles.Mutable getLookAtAngles(
        double fromX, double fromEyeY, double fromZ,
        double toX, double toEyeY, double toZ,
        RotationAngles.Mutable output
    ) {
        Objects.requireNonNull(output, "output must not be null");
        var packed = calculatePacked(fromX, fromEyeY, fromZ, toX, toEyeY, toZ);
        if (packed == INVALID_RESULT) {
            output.set(0.0F, 0.0F);
        } else {
            output.set(unpackYaw(packed), unpackPitch(packed));
        }
        return output;
    }

    /**
     * 以一个 long 携带两个 float 原始位模式，供不可变/可变 API 共用计算核心。
     * 使用原语返回值避免为了复用数学实现而在热路径创建临时容器。
     */
    private static long calculatePacked(
        double fromX, double fromEyeY, double fromZ,
        double toX, double toEyeY, double toZ
    ) {
        if (!Double.isFinite(fromX) || !Double.isFinite(fromEyeY) || !Double.isFinite(fromZ)
            || !Double.isFinite(toX) || !Double.isFinite(toEyeY) || !Double.isFinite(toZ)) {
            return INVALID_RESULT;
        }

        var dx = toX - fromX;
        var dy = toEyeY - fromEyeY;
        var dz = toZ - fromZ;
        if (!Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(dz)) {
            // 两个有限坐标相减溢出时，不向 Minecraft 控制器传递 NaN/无穷角度。
            return INVALID_RESULT;
        }

        // 先以平方距离做近零阈值判断。这里不执行 sqrt；极近目标的方向没有稳定意义。
        // 对极大坐标平方溢出为 +Infinity 是安全的：后续 atan2 仍可正常处理。
        var distanceSquared = Math.fma(dx, dx, Math.fma(dy, dy, dz * dz));
        if (distanceSquared <= MIN_DISTANCE_SQUARED) {
            return INVALID_RESULT;
        }

        var horizontalDistance = Math.hypot(dx, dz);
        // Yaw has no geometric meaning for a purely vertical direction; choose a stable neutral value.
        var yaw = dx == 0.0D && dz == 0.0D
            ? 0.0F
            : (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0F;
        var pitch = (float) -Math.toDegrees(Math.atan2(dy, horizontalDistance));
        return pack(normalizeYaw(yaw), clampPitch(pitch));
    }

    /** 将两个 float 的位模式无分配地装入 long。 */
    private static long pack(float yaw, float pitch) {
        return ((long) Float.floatToRawIntBits(yaw) << 32)
            | (Float.floatToRawIntBits(pitch) & 0xFFFF_FFFFL);
    }

    /** 从打包值中取出 yaw。 */
    private static float unpackYaw(long packed) {
        return Float.intBitsToFloat((int) (packed >>> 32));
    }

    /** 从打包值中取出 pitch。 */
    private static float unpackPitch(long packed) {
        return Float.intBitsToFloat((int) packed);
    }

    /**
     * 将 Yaw 规范化到 {@code [-180, 180]}。
     *
     * @param yaw 原始 Yaw（非有限输入返回 0）
     * @return 规范化后的 Yaw
     */
    public static float normalizeYaw(float yaw) {
        if (!Float.isFinite(yaw)) {
            return 0.0F;
        }
        var wrapped = (yaw + 180.0F) % 360.0F;
        if (wrapped < 0.0F) {
            wrapped += 360.0F;
        }
        return wrapped - 180.0F;
    }

    /**
     * 将 Pitch 钳制到 {@code [-90, 90]}。
     *
     * @param pitch 原始 Pitch（NaN 返回 0；正负无穷按边界钳制）
     * @return 钳制后的 Pitch
     */
    public static float clampPitch(float pitch) {
        if (Float.isNaN(pitch)) {
            return 0.0F;
        }
        return Math.max(-90.0F, Math.min(90.0F, pitch));
    }
}
