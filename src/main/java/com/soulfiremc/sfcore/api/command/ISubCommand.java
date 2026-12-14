package com.soulfiremc.sfcore.api.command;

import com.soulfiremc.sfcore.api.context.BotContext;

/**
 * 原始字符串参数兼容的 sf-core 聊天子命令接口。
 *
 * <p>通过 {@code CoreAPI.registerCommand(...)} 注册后，可响应 {@code #name args...}。
 * 若需要 Java 25 的结构化参数与 record-pattern switch，请实现
 * {@link TypedSubCommand}；两种命令均由 {@link CommandManager} 安全分发。</p>
 *
 * <p><strong>Thread-safe：</strong>同一命令实现可能由多个 Bot 的聊天事件并发调用，
 * 因此实现必须自行同步共享可变状态，并避免在回调中长时间阻塞。</p>
 */
public interface ISubCommand {
    /**
     * 子命令名，不含 {@code #} 等前缀；命令名不能包含空白。
     *
     * @return 命令名（匹配时忽略大小写）
     */
    String getName();

    /**
     * 子命令简短说明。
     *
     * @return 描述文本
     */
    String getDescription();

    /**
     * 执行原始字符串参数形式的子命令。
     *
     * <p>参数数组不含命令名；每次分发均创建独立数组，命令实现可安全修改该数组自身，
     * 但不得假设同一 Bot 的多条聊天命令会串行到达。</p>
     *
     * @param ctx 触发命令的 Bot Context
     * @param args 命令参数文本，不含命令名
     */
    void execute(BotContext ctx, String[] args);
}
