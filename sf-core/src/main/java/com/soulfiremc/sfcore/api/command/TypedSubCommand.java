package com.soulfiremc.sfcore.api.command;

import com.soulfiremc.sfcore.api.context.BotContext;

/**
 * 使用结构化参数的现代子命令接口。
 *
 * <p>CommandManager 使用 Java 25 类型模式 switch 区分本接口与旧式
 * {@link ISubCommand}，并将不可变 {@link CommandInvocation} 传给本接口。
 * 参数可以直接通过 {@code switch (argument)} 匹配：</p>
 *
 * <pre>{@code
 * for (var argument : invocation.arguments()) {
 *     switch (argument) {
 *         case CommandArgument.Positional positional -> useTarget(positional.value());
 *         case CommandArgument.Option option when option.name().equals("radius") ->
 *             option.value().ifPresent(this::setRadius);
 *         case CommandArgument.Option ignored -> { }
 *     }
 * }
 * }</pre>
 *
 * <p>实现必须线程安全；同一个命令可能同时被多个 Bot 的聊天事件调用。</p>
 */
public interface TypedSubCommand extends ISubCommand {
    /**
     * 执行结构化命令调用。
     *
     * @param ctx 触发命令的 Bot Context
     * @param invocation 不可变的解析结果
     */
    void execute(BotContext ctx, CommandInvocation invocation);

    /**
     * Typed command 必须由 CommandManager 连同完整 invocation 调用，单独的原始参数数组
     * 不携带选项解析所需的命令前缀和结构信息。
     *
     * @throws UnsupportedOperationException 总是抛出；应由命令分发器调用 typed overload
     */
    @Override
    default void execute(BotContext ctx, String[] args) {
        throw new UnsupportedOperationException("TypedSubCommand requires a CommandInvocation");
    }
}
