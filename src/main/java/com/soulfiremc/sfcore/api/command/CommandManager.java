package com.soulfiremc.sfcore.api.command;

import com.soulfiremc.server.bot.BotConnection;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotContextManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 聊天子命令注册与分发总线。
 *
 * <p>默认以 {@code #} 开头，将聊天文本解析为命令名和不可变参数记录，再分发给
 * {@link ISubCommand} 或结构化参数子接口 {@link TypedSubCommand}。后者通过 Java 25
 * type-pattern switch 获得 {@link CommandInvocation}，可用 record pattern / guarded switch
 * 匹配位置参数与命名选项。</p>
 *
 * <p><strong>Thread-safe：</strong>注册表使用 {@link ConcurrentHashMap}，前缀为 volatile；
 * 插件可以在运行时并发注册/注销命令，多个 Bot 的聊天消息可并发分发。命令实现自身仍需
 * 保护共享可变状态。每个命令执行中的 {@link Throwable} 都会被隔离和记录。</p>
 *
 * <p>内置 {@code #ping} 命令通过 SoulFire 2.10.10 的 {@code sendChatMessage} 回复
 * {@code Pong! sf-core is active.}。</p>
 */
public final class CommandManager {
    private static final Logger LOGGER = LoggerFactory.getLogger(CommandManager.class);
    public static final String DEFAULT_PREFIX = "#";
    private static final CommandManager INSTANCE = new CommandManager();

    /** 命令规范化名称（小写）到实现的并发映射。 */
    private final ConcurrentMap<String, ISubCommand> commands = new ConcurrentHashMap<>();

    /** 多字符前缀可运行时更新；单次解析会读取一次一致快照。 */
    private volatile String prefix = DEFAULT_PREFIX;

    private CommandManager() {
        registerCommand(new PingCommand());
    }

    /**
     * 获取单例命令管理器。
     *
     * @return 全局唯一命令管理器
     */
    public static CommandManager getInstance() {
        return INSTANCE;
    }

    /**
     * 读取当前命令前缀。
     *
     * @return 当前非空前缀
     */
    public String prefix() {
        return prefix;
    }

    /**
     * 设置命令前缀。
     *
     * <p><strong>Thread-safe：</strong>更新通过 volatile 发布；并发解析使用单次读取到的完整前缀。</p>
     *
     * @param prefix 新前缀；不能为空或包含空白字符
     * @throws NullPointerException     若参数为 null
     * @throws IllegalArgumentException 若前缀为空白或包含空白字符
     */
    public void setPrefix(String prefix) {
        Objects.requireNonNull(prefix, "prefix must not be null");
        if (prefix.isBlank() || prefix.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("prefix must not be blank or contain whitespace");
        }
        this.prefix = prefix;
    }

    /**
     * 注册或替换同名子命令（命令名匹配不区分大小写）。
     *
     * <p><strong>Thread-safe：</strong>可与命令分发及其他注册/注销操作并发执行。</p>
     *
     * @param command 子命令实现，不能为 null
     * @throws NullPointerException     若命令为 null
     * @throws IllegalArgumentException 若名称为空白或含空白字符
     */
    public void registerCommand(ISubCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        var name = normalize(command.getName());
        if (name.isEmpty() || name.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("command name must not be blank or contain whitespace");
        }
        commands.put(name, command);
        LOGGER.debug("Registered sf-core subcommand: {}{}", prefix, name);
    }

    /**
     * 按名称注销子命令。
     *
     * <p><strong>Thread-safe：</strong>在途调用使用已取得的命令引用完成；后续查找看不到该项。</p>
     *
     * @param name 命令名（不区分大小写），不能为 null
     * @return 被移除的命令；无此命令时为空
     */
    public Optional<ISubCommand> unregisterCommand(String name) {
        Objects.requireNonNull(name, "name must not be null");
        return Optional.ofNullable(commands.remove(normalize(name)));
    }

    /**
     * 按名称查询命令（不区分大小写）。
     *
     * @param name 命令名，不能为 null
     * @return 命令实例或空
     */
    public Optional<ISubCommand> getCommand(String name) {
        Objects.requireNonNull(name, "name must not be null");
        return Optional.ofNullable(commands.get(normalize(name)));
    }

    /**
     * 返回已注册命令的不可变快照。
     *
     * @return 当前注册表值的不可变快照
     */
    public List<ISubCommand> allCommands() {
        return List.copyOf(commands.values());
    }

    /**
     * 判断消息是否以当前命令前缀开头。
     *
     * @param rawMessage 原始聊天消息，可为 null
     * @return 匹配前缀时为 true
     */
    public boolean isCommand(String rawMessage) {
        var currentPrefix = prefix;
        return rawMessage != null && rawMessage.startsWith(currentPrefix);
    }

    /**
     * 处理原始聊天输入：前缀识别、参数解析、命令查找及故障隔离执行。
     *
     * <p><strong>Thread-safe：</strong>支持多个 Bot 并发进入。本方法只在命令消息时创建解析记录；
     * 它不用于每 Tick 热路径。Bot 正在断线时返回 false，并确保 Context 被清理。</p>
     *
     * @param bot        收到消息的 Bot；null 安全忽略
     * @param rawMessage 原始聊天文本；null 安全忽略
     * @return 消息属于 sf-core 命令（无论名称是否注册）时为 true；否则为 false
     */
    public boolean handleInput(BotConnection bot, String rawMessage) {
        if (bot == null || rawMessage == null) {
            return false;
        }
        if (bot.isDisconnecting()) {
            BotContextManager.getInstance().remove(bot);
            return false;
        }

        var parsed = parseInput(rawMessage);
        if (parsed.isEmpty()) {
            return false;
        }
        var invocation = parsed.orElseThrow();
        var command = commands.get(invocation.name());
        if (command == null) {
            LOGGER.debug("Unknown sf-core subcommand '{}' from bot {}", invocation.name(), bot.accountName());
            return true;
        }

        try {
            var context = BotContextManager.getInstance().getOrCreate(bot);
            // Java 25 type-pattern switch dispatches typed invocation arguments without
            // forcing existing raw String[] commands to change their public contract.
            switch (command) {
                case TypedSubCommand typed -> typed.execute(context, invocation);
                case ISubCommand legacy -> legacy.execute(context, invocation.rawArguments());
            }
        } catch (Throwable throwable) {
            LOGGER.error("sf-core subcommand '{}{}' failed for bot {}",
                invocation.prefix(), invocation.name(), bot.accountName(), throwable);
        }
        return true;
    }

    /**
     * 将以当前前缀开头的消息解析成不可变 invocation。包级可见以便单元测试验证词法切分。
     *
     * @param rawMessage 原始聊天文本，可为 null
     * @return 有效命令解析；非命令或仅有前缀时为空
     */
    Optional<CommandInvocation> parseInput(String rawMessage) {
        if (rawMessage == null) {
            return Optional.empty();
        }
        var currentPrefix = prefix;
        if (!rawMessage.startsWith(currentPrefix)) {
            return Optional.empty();
        }

        var body = rawMessage.substring(currentPrefix.length()).trim();
        if (body.isEmpty()) {
            return Optional.empty();
        }

        var tokens = body.split("\\s+");
        var parsedArguments = new ArrayList<CommandArgument>(Math.max(0, tokens.length - 1));
        for (var index = 1; index < tokens.length; index++) {
            var argument = CommandArgument.parse(tokens[index]);
            // Match the sealed record variants at parse time; this makes all accepted argument
            // forms explicit and exhaustively checked by javac.
            switch (argument) {
                case CommandArgument.Positional positional -> parsedArguments.add(positional);
                case CommandArgument.Option option -> parsedArguments.add(option);
            }
        }
        return Optional.of(new CommandInvocation(currentPrefix, normalize(tokens[0]), parsedArguments));
    }

    private static String normalize(String name) {
        return name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
    }

    /** 内置连通性测试命令：{@code #ping}。 */
    public static final class PingCommand implements ISubCommand {
        @Override
        public String getName() {
            return "ping";
        }

        @Override
        public String getDescription() {
            return "Test command: replies with Pong! to verify sf-core is active.";
        }

        @Override
        public void execute(BotContext context, String[] args) {
            Objects.requireNonNull(context, "context must not be null");
            // SoulFire's sendChatMessage is already null-safe when the Bot has not joined yet.
            context.connection().sendChatMessage("Pong! sf-core is active.");
        }
    }
}
