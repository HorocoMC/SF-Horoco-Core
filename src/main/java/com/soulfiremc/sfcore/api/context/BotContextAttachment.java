package com.soulfiremc.sfcore.api.context;

/**
 * 生命周期感知的 Bot Context attachment。
 *
 * <p>Attachment 可以实现本接口，以便上下文被移除、清空或同类型数据被替换时
 * 释放持有的实体、世界、线程、订阅或其他外部资源。清理钩子在触发移除的线程上
 * 同步执行；实现应快速返回，并自行处理它拥有的并发状态。</p>
 *
 * <p>若同一 attachment 同时实现本接口与 {@link DisposableAttachment} 或 {@link AutoCloseable}，
 * 上下文仅调用 {@link #onDetach(BotContext)}；不要依赖其他钩子都会被调用。</p>
 */
@FunctionalInterface
public interface BotContextAttachment {
    /**
     * Attachment 从 Bot Context 脱离时调用。
     *
     * @param context 即将清理或仍处于活动状态的所属上下文，永不为 null
     * @throws Exception 清理失败；调用方会捕获并记录异常，继续清理其他 attachment
     */
    void onDetach(BotContext context) throws Exception;
}
