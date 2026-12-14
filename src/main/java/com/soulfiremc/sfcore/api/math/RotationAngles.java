package com.soulfiremc.sfcore.api.math;

/**
 * 不可变的 Minecraft 视角结果（Yaw/Pitch）。
 *
 * <p>Yaw 在构造时规范化到 {@code [-180, 180]}，Pitch 钳制到 {@code [-90, 90]}。
 * 记录本身不可变，可安全地在多个线程之间共享。对每 Tick 高频路径，
 * 请复用 {@link Mutable} 并调用 {@link LookAtCalculator} 的输出参数重载，避免创建记录对象。</p>
 */
public record RotationAngles(float yaw, float pitch) {
    /** 视角计算不可用或目标过近时使用的中性结果。 */
    public static final RotationAngles ZERO = new RotationAngles(0.0F, 0.0F);

    /**
     * 创建并规范化视角结果。
     *
     * @param yaw   原始 yaw；必须是有限数值
     * @param pitch 原始 pitch；必须是有限数值
     * @throws IllegalArgumentException 若任一角度为 NaN 或无穷大
     */
    public RotationAngles {
        if (!Float.isFinite(yaw) || !Float.isFinite(pitch)) {
            throw new IllegalArgumentException("yaw and pitch must be finite");
        }
        yaw = LookAtCalculator.normalizeYaw(yaw);
        pitch = LookAtCalculator.clampPitch(pitch);
    }

    /**
     * 可变、可复用的视角结果容器。
     *
     * <p>此类型刻意不做同步，适用于每个 Bot / 每个执行线程独占的 scratch buffer。
     * 不要在多个线程间共享同一个实例；共享或跨线程传递时请复制为不可变
     * {@link RotationAngles}。</p>
     */
    public static final class Mutable {
        private float yaw;
        private float pitch;

        /** 创建初始角度为零的可复用容器。 */
        public Mutable() {
            this(0.0F, 0.0F);
        }

        /**
         * 创建包含初始角度的可复用容器。
         *
         * @param yaw   初始 yaw，必须是有限数值
         * @param pitch 初始 pitch，必须是有限数值
         */
        public Mutable(float yaw, float pitch) {
            set(yaw, pitch);
        }

        /** @return 当前 yaw */
        public float yaw() {
            return yaw;
        }

        /** @return 当前 pitch */
        public float pitch() {
            return pitch;
        }

        /**
         * 更新并规范化当前角度。
         *
         * @param yaw   新 yaw，必须是有限数值
         * @param pitch 新 pitch，必须是有限数值
         * @return 本容器，便于链式使用
         * @throws IllegalArgumentException 若任一角度为 NaN 或无穷大
         */
        public Mutable set(float yaw, float pitch) {
            if (!Float.isFinite(yaw) || !Float.isFinite(pitch)) {
                throw new IllegalArgumentException("yaw and pitch must be finite");
            }
            this.yaw = LookAtCalculator.normalizeYaw(yaw);
            this.pitch = LookAtCalculator.clampPitch(pitch);
            return this;
        }

        /**
         * 创建当前结果的不可变快照。
         *
         * <p>本方法会分配一个 {@link RotationAngles}；不要在需要零分配的每 Tick 热路径调用。</p>
         *
         * @return 不可变角度快照
         */
        public RotationAngles toImmutable() {
            return new RotationAngles(yaw, pitch);
        }

        @Override
        public String toString() {
            return "RotationAngles.Mutable[yaw=" + yaw + ", pitch=" + pitch + "]";
        }
    }
}
