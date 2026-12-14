package com.soulfiremc.sfcore.api.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * 不可变的已解析命令调用。
 *
 * <p>由 {@link CommandManager} 创建并传递给 {@link TypedSubCommand}。参数列表使用
 * {@link List#copyOf(java.util.Collection)} 防止外部修改；本类、参数记录和列表均可安全共享。</p>
 */
public record CommandInvocation(String prefix, String name, List<CommandArgument> arguments) {
    /**
     * 创建解析后的命令调用快照。
     *
     * @param prefix 命令前缀
     * @param name 规范化后的小写命令名
     * @param arguments 有序的不可变参数记录列表
     */
    public CommandInvocation {
        Objects.requireNonNull(prefix, "prefix must not be null");
        if (prefix.isBlank() || prefix.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("prefix must not be blank or contain whitespace");
        }
        Objects.requireNonNull(name, "name must not be null");
        name = name.trim().toLowerCase(Locale.ROOT);
        if (name.isEmpty() || name.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("command name must not be blank or contain whitespace");
        }
        arguments = List.copyOf(Objects.requireNonNull(arguments, "arguments must not be null"));
    }

    /**
     * 获取传统 ISubCommand API 使用的原始参数数组。
     *
     * <p>每次调用返回新数组；不要在每 Tick 热路径使用命令解析 API。</p>
     *
     * @return 原始参数文本副本（不含命令名）
     */
    public String[] rawArguments() {
        var result = new String[arguments.size()];
        for (var index = 0; index < arguments.size(); index++) {
            var argument = arguments.get(index);
            // sealed argument type allows the compiler to verify all variants are covered.
            result[index] = switch (argument) {
                case CommandArgument.Positional positional -> positional.value();
                case CommandArgument.Option option -> option.raw();
            };
        }
        return result;
    }

    /**
     * 获取所有位置参数，忽略 {@code --key} 形式的命名选项。
     *
     * @return 不可变的位置参数快照
     */
    public List<String> positionalArguments() {
        var result = new ArrayList<String>(arguments.size());
        for (var argument : arguments) {
            switch (argument) {
                case CommandArgument.Positional positional -> result.add(positional.value());
                case CommandArgument.Option ignored -> {
                    // 命名选项不是位置参数。
                }
            }
        }
        return List.copyOf(result);
    }

    /**
     * 查找指定选项（区分大小写）。
     *
     * @param name 选项名，不含 {@code --}
     * @return 首个匹配的选项记录；不存在时为空
     */
    public Optional<CommandArgument.Option> option(String name) {
        Objects.requireNonNull(name, "name must not be null");
        for (var argument : arguments) {
            switch (argument) {
                case CommandArgument.Option option when option.name().equals(name) -> {
                    return Optional.of(option);
                }
                case CommandArgument.Option ignored -> {
                    // 继续查找名称不同的选项。
                }
                case CommandArgument.Positional ignored -> {
                    // 位置参数不参与选项匹配。
                }
            }
        }
        return Optional.empty();
    }
}
