package com.soulfiremc.sfcore.api.command;

import java.util.Objects;
import java.util.Optional;

/**
 * 不可变的命令参数类型。参数以 Java 25 sealed record 表示，供命令实现通过
 * switch pattern matching 区分位置参数与命名选项。
 *
 * <p>解析规则：普通 token 是 {@link Positional}；以 {@code --} 开头的 token 是
 * {@link Option}，可使用 {@code --key} 或 {@code --key=value} 写法。该类型及其记录实现
 * 不可变且线程安全。</p>
 */
public sealed interface CommandArgument permits CommandArgument.Positional, CommandArgument.Option {
    /**
     * 获取原始 token。
     *
     * @return 输入中未经修改的参数文本
     */
    String raw();

    /**
     * 将聊天命令中的一个空白分隔 token 解析成参数类型。
     *
     * @param token 非 null 的参数 token
     * @return 位置参数或命名选项记录
     * @throws NullPointerException 若 token 为 null
     */
    static CommandArgument parse(String token) {
        Objects.requireNonNull(token, "token must not be null");
        if (!token.startsWith("--") || token.length() == 2) {
            return new Positional(token);
        }

        var equalsIndex = token.indexOf('=', 2);
        if (equalsIndex == 2) {
            // A nameless --=value token is not a valid option; preserve it verbatim as positional text.
            return new Positional(token);
        }
        if (equalsIndex < 0) {
            return new Option(token.substring(2), Optional.empty(), token);
        }
        return new Option(
            token.substring(2, equalsIndex),
            Optional.of(token.substring(equalsIndex + 1)),
            token);
    }

    /** 普通位置参数，如 {@code Steve}。 */
    record Positional(String value) implements CommandArgument {
        /**
         * 创建位置参数。
         *
         * @param value 参数文本，不能为 null
         */
        public Positional {
            Objects.requireNonNull(value, "value must not be null");
        }

        @Override
        public String raw() {
            return value;
        }
    }

    /** 命名选项，如 {@code --radius} 或 {@code --radius=8}。 */
    record Option(String name, Optional<String> value, String raw) implements CommandArgument {
        /**
         * 创建命名选项。
         *
         * @param name 选项名（不含 {@code --}），不能为空
         * @param value 显式提供的值；纯标志选项为空
         * @param raw 输入原文
         */
        public Option {
            Objects.requireNonNull(name, "name must not be null");
            Objects.requireNonNull(value, "value must not be null");
            Objects.requireNonNull(raw, "raw must not be null");
            if (name.isBlank() || name.chars().anyMatch(Character::isWhitespace)) {
                throw new IllegalArgumentException("option name must not be blank or contain whitespace");
            }
            var expectedRaw = value.map(optionValue -> "--" + name + "=" + optionValue).orElse("--" + name);
            if (!raw.equals(expectedRaw)) {
                throw new IllegalArgumentException("raw token does not match the option name/value");
            }
        }
    }
}
