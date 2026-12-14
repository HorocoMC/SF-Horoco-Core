package com.soulfiremc.sfcore.api.command;

import com.soulfiremc.sfcore.api.context.BotContext;

/**
 * sf-core 聊天子命令接口。
 *
 * <p>后续插件（Behavior、AI、集群编队等）只需实现本接口并通过
 * {@code CoreAPI.registerCommand(...)} 注册，即可响应以命令前缀（默认 {@code #}）
 * 开头的聊天消息。例如实现一个名为 {@code follow} 的子命令后，
 * 在游戏内发送 {@code #follow Steve} 即可触发。</p>
 *
 * <p>实现要求：</p>
 * <ul>
 *   <li>{@link #getName()} 必须返回不含前缀、空白的唯一命令名（不区分大小写匹配）；</li>
 *   <li>{@link #execute(BotContext, String[])} 可能在任意假人的 Tick/聊天线程中被调用，
 *       实现必须线程安全，且不应长时间阻塞；</li>
 *   <li>实现内部应自行处理 Minecraft 原生对象（如 {@code level()}、{@code player}）的
 *       null 情况；未捕获的异常会被 {@link CommandManager} 捕获并记录日志，
 *       不会导致假人 Tick 中断。</li>
 * </ul>
 */
public interface ISubCommand {
    /**
     * 子命令名（不含前缀，例如 {@code "ping"} 对应输入 {@code #ping}）。
     *
     * @return 命令名，不能为 null 或空白
     */
    String getName();

    /**
     * 子命令的简短描述（用于帮助输出与日志）。
     *
     * @return 描述文本，不能为 null
     */
    String getDescription();

    /**
     * 执行子命令。
     *
     * @param ctx  触发命令的假人上下文（已由 {@link CommandManager} 解析好），永不为 null
     * @param args 命令参数（已按空白切分，不含命令名本身），永不为 null
     */
    void execute(BotContext ctx, String[] args);
}
