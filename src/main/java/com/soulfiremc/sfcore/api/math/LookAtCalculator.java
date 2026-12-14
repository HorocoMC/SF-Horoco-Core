package com.soulfiremc.sfcore.api.math;

/**
 * 视角朝向（Yaw/Pitch）安全数学工具。
 *
 * <p>纯函数、无状态、线程安全，可在任意线程调用。
 * 公式与 SoulFire 自身的 {@code BotRotationController.calculateLookAtRotation}
 * 保持一致（Minecraft 视角约定）：</p>
 * <ul>
 *   <li>水平角（Yaw）：{@code yaw = toDegrees(atan2(dz, dx)) - 90}，规范化到 {@code [-180, 180]}；</li>
 *   <li>俯仰角（Pitch）：{@code pitch = -toDegrees(atan2(dy, horizontalDistance))}，
 *       钳制到 {@code [-90, 90]}（负值看上、正值看下，与 Minecraft 约定一致）。</li>
 * </ul>
 *
 * <p>其中 {@code dx/dy/dz} 为目标点相对起始点的坐标差，
 * {@code horizontalDistance = hypot(dx, dz)} 为水平面距离（与平方根公式等价且更不易溢出）。
 * 若坐标不是有限值或坐标差溢出，则返回安全默认角度（Yaw 和 Pitch 均为 0）。</p>
 */
public final class LookAtCalculator {
    /** 工具类，禁止实例化。 */
    private LookAtCalculator() {
    }

    /**
     * 计算从起始点（眼部位置）看向目标点（眼部位置）所需的视角角度。
     *
     * @param fromX    起始点 X 坐标
     * @param fromEyeY 起始点眼部 Y 坐标
     * @param fromZ    起始点 Z 坐标
     * @param toX      目标点 X 坐标
     * @param toEyeY   目标点眼部 Y 坐标
     * @param toZ      目标点 Z 坐标
     * @return 长度为 2 的数组：索引 0 为 yaw（规范化到 {@code [-180, 180]}），
     *         索引 1 为 pitch（钳制到 {@code [-90, 90]}）
     */
    public static float[] getLookAtAngles(
        double fromX, double fromEyeY, double fromZ,
        double toX, double toEyeY, double toZ
    ) {
        if (!Double.isFinite(fromX) || !Double.isFinite(fromEyeY) || !Double.isFinite(fromZ)
            || !Double.isFinite(toX) || !Double.isFinite(toEyeY) || !Double.isFinite(toZ)) {
            return new float[]{0.0F, 0.0F};
        }

        var dx = toX - fromX;
        var dy = toEyeY - fromEyeY;
        var dz = toZ - fromZ;

        if (!Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(dz)) {
            return new float[]{0.0F, 0.0F};
        }
        var horizontalDistance = Math.hypot(dx, dz);

        // 水平角：atan2 的参数顺序为 (dz, dx)，再减 90 度校准到 Minecraft 的 Yaw 约定。
        var yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0F;
        // 俯仰角：注意取负 —— dy 为正（目标更高）时 pitch 为负（抬头看）。
        var pitch = (float) -Math.toDegrees(Math.atan2(dy, horizontalDistance));

        return new float[]{normalizeYaw(yaw), clampPitch(pitch)};
    }

    /**
     * 将 Yaw 规范化到 {@code [-180, 180]}。
     *
     * @param yaw 原始 Yaw（任意范围）
     * @return 规范化后的 Yaw
     */
    public static float normalizeYaw(float yaw) {
        if (!Float.isFinite(yaw)) {
            return 0.0F;
        }
        // 先取模再平移，避免负数取模的符号问题；对任意有限值均成立。
        var wrapped = (yaw + 180.0F) % 360.0F;
        if (wrapped < 0.0F) {
            wrapped += 360.0F;
        }
        return wrapped - 180.0F;
    }

    /**
     * 将 Pitch 钳制到 {@code [-90, 90]}。
     *
     * @param pitch 原始 Pitch（任意范围）
     * @return 钳制后的 Pitch
     */
    public static float clampPitch(float pitch) {
        if (Float.isNaN(pitch)) {
            return 0.0F;
        }
        return Math.max(-90.0F, Math.min(90.0F, pitch));
    }
}
