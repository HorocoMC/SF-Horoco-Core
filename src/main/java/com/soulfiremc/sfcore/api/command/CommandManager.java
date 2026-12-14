package com.soulfiremc.sfcore.api.command;

import com.soulfiremc.server.bot.BotConnection;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotContextManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 聊天子命令注册与分发总线。
 *
 * <p>维护 {@code 命令名 -> ISubCommand} 注册表，并提供
 * {@link #handleInput(BotConnection, String)} 作为统一入口：
 * 接收假人收到的原始聊天文本，判定命令前缀（默认 {@code #}），
 * 切分参数、提取子命令名后分发给对应的 {@link ISubCommand#execute(BotContext, String[])}。</p>
 *
 * <p>线程安全：注册表使用 {@link ConcurrentHashMap}，命令名统一转小写存储，
 * 因此命令匹配不区分大小写。{@code handleInput} 可能在聊天事件线程中被调用，
 * 子命令执行异常会被捕获并记录日志，不会中断假人运行。</p>
 *
 * <p>内置命令：构造时自动注册 {@link PingCommand}（{@code #ping}），
 * 执行后通过 {@code bot.sendChatMessage("Pong! sf-core is active.")} 回复，
 * 用于验证 sf-core 已正确加载。</p>
 */
public final class CommandManager {
    private static final Logger LOGGER = LoggerFactory.getLogger(CommandManager.class);

    /** 默认命令前缀。 */
    public static final String DEFAULT_PREFIX = "#";

    /** 全局唯一实例（急切初始化）。 */
    private static final CommandManager INSTANCE = new CommandManager();

    /** 命令名（小写）-> 子命令实现。 */
    private final ConcurrentMap<String, ISubCommand> commands = new ConcurrentHashMap<>();

    /** 当前命令前缀，默认 {@link #DEFAULT_PREFIX}。 */
    private volatile String prefix = DEFAULT_PREFIX;

    /** 私有构造：注册内置命令。 */
    private CommandManager() {
        registerCommand(new PingCommand());
    }

    /**
     * 获取单例实例。
     *
     * @return 全局唯一的 {@code CommandManager}
     */
    public static CommandManager getInstance() {
        return INSTANCE;
    }

    /**
     * 获取当前命令前缀。
     *
     * @return 命令前缀，永不为 null
     */
    public String prefix() {
        return prefix;
    }

    /**
     * 设置命令前缀（例如改为 {@code "!"}）。空前缀不允许。
     *
     * @param prefix 新前缀，不能为 null 或空白
     * @throws NullPointerException     若 {@code prefix} 为 null
     * @throws IllegalArgumentException 若 {@code prefix} 为空白
     */
    public void setPrefix(String prefix) {
        Objects.requireNonNull(prefix, "prefix must not be null");
        if (prefix.isBlank()) {
            throw new IllegalArgumentException("prefix must not be blank");
        }
        this.prefix = prefix;
    }

    /**
     * 注册一个子命令。同名命令会被覆盖。
     *
     * @param cmd 子命令实现，不能为 null
     * @throws NullPointerException     若 {@code cmd} 为 null
     * @throws IllegalArgumentException 若命令名为空白或包含空白字符
     */
    public void registerCommand(ISubCommand cmd) {
        Objects.requireNonNull(cmd, "cmd must not be null");
        var name = normalize(cmd.getName());
        if (name.isEmpty() || name.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("command name must not be blank or contain whitespace");
        }
        commands.put(name, cmd);
        LOGGER.debug("Registered sf-core subcommand: {}{}", prefix, name);
    }

    /**
     * 注销指定名称的子命令。
     *
     * @param name 命令名（不区分大小写），不能为 null
     * @return 被注销的命令；若不存在返回 {@link Optional#empty()}
     * @throws NullPointerException 若 {@code name} 为 null
     */
    public Optional<ISubCommand> unregisterCommand(String name) {
        Objects.requireNonNull(name, "name must not be null");
        return Optional.ofNullable(commands.remove(normalize(name)));
    }

    /**
     * 按名称查询子命令（不区分大小写）。
     *
     * @param name 命令名，不能为 null
     * @return 子命令；若不存在返回 {@link Optional#empty()}
     * @throws NullPointerException 若 {@code name} 为 null
     */
    public Optional<ISubCommand> getCommand(String name) {
        Objects.requireNonNull(name, "name must not be null");
        return Optional.ofNullable(commands.get(normalize(name)));
    }

    /**
     * 返回当前已注册子命令的只读快照。
     *
     * @return 子命令集合的不可变快照
     */
    public Collection<ISubCommand> allCommands() {
        return Collections.unmodifiableCollection(new ArrayList<>(commands.values()));
    }

    /**
     * 判断一段原始消息是否为 sf-core 命令（以当前前缀开头）。
     *
     * @param rawMessage 原始消息，可为 null
     * @return 是命令返回 {@code true}，否则返回 {@code false}
     */
    public boolean isCommand(String rawMessage) {
        return rawMessage != null && rawMessage.startsWith(prefix);
    }

    /**
     * 处理假人收到的一段原始聊天消息。
     *
     * <p>处理流程：</p>
     * <ol>
     *   <li>防御性校验：{@code bot} / {@code rawMessage} 为 null 或消息为空白时直接返回 {@code false}；</li>
     *   <li>判定消息是否以命令前缀（默认 {@code #}）开头，不是命令返回 {@code false}；</li>
     *   <li>剥离前缀并按空白切分，第一个 token 为子命令名，其余为参数；</li>
     *   <li>从注册表匹配子命令（不区分大小写），命中后以该假人的
     *       {@link BotContext} 调用 {@link ISubCommand#execute(BotContext, String[])}；</li>
     *   <li>子命令执行抛出的异常会被捕获并记录日志，不向外传播。</li>
     * </ol>
     *
     * @param bot        收到消息的假人连接，不能为 null
     * @param rawMessage 原始聊天文本，可为 null
     * @return 若消息被识别为命令并成功分发（无论命令是否存在）返回 {@code true}；
     *         若不是命令（或参数非法）返回 {@code false}
     */
    public boolean handleInput(BotConnection bot, String rawMessage) {
        if (bot == null) {
            return false;
        }
        var parsedResult = parseInput(rawMessage);
        if (parsedResult.isEmpty()) {
            return false;
        }
        var parsed = parsedResult.orElseThrow();
        var commandName = parsed.name();
        var args = parsed.args();

        var command = commands.get(commandName);
        if (command == null) {
            LOGGER.debug("Unknown sf-core subcommand '{}' from bot {}", commandName, bot.accountName());
            return true; // 已识别为命令形态，但无对应实现。
        }

        var ctx = BotContextManager.getInstance().getOrCreate(bot);
        try {
            command.execute(ctx, args);
        } catch (Throwable t) {
            // 隔离故障：单个子命令的异常不能中断聊天事件分发或假人 Tick。
            LOGGER.error("sf-core subcommand '{}{}' failed for bot {}", parsed.prefix(), commandName, bot.accountName(), t);
        }
        return true;
    }

    /**
     * 解析原始聊天输入为命令名与参数，不执行命令也不依赖 Minecraft 实例。
     * package-private 便于同包单元测试验证切分行为。
     *
     * @param rawMessage 原始聊天文本，可为 null
     * @return 有效命令输入的不可变解析结果；非命令或仅含前缀时为空
     */
    Optional<ParsedCommand> parseInput(String rawMessage) {
        if (rawMessage == null) {
            return Optional.empty();
        }

        // Read the volatile prefix once so a concurrent setPrefix cannot split against
        // a different prefix length between startsWith() and substring().
        var currentPrefix = prefix;
        if (!rawMessage.startsWith(currentPrefix)) {
            return Optional.empty();
        }

        var body = rawMessage.substring(currentPrefix.length()).trim();
        if (body.isEmpty()) {
            return Optional.empty();
        }

        // 按空白切分：第一个 token 是命令名，其余为参数。
        var tokens = body.split("\\s+");
        var args = tokens.length > 1 ? Arrays.copyOfRange(tokens, 1, tokens.length) : new String[0];
        return Optional.of(new ParsedCommand(currentPrefix, normalize(tokens[0]), args));
    }

    /** 解析后的命令数据；参数数组在构造与读取时均复制，避免跨线程修改。 */
    record ParsedCommand(String prefix, String name, String[] args) {
        ParsedCommand {
            Objects.requireNonNull(prefix, "prefix must not be null");
            Objects.requireNonNull(name, "name must not be null");
            Objects.requireNonNull(args, "args must not be null");
            args = args.clone();
        }

        public String[] args() {
            return args.clone();
        }
    }

    /** 规范化命令名：去空白并转小写，保证不区分大小写匹配。 */
    private static String normalize(String name) {
        return name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * 内置测试指令 {@code #ping}。
     *
     * <p>执行后通过 {@code bot.sendChatMessage("Pong! sf-core is active.")} 回复，
     * 用于验证 sf-core 插件已加载、命令总线与上下文系统工作正常。</p>
     */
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
        public void execute(BotContext ctx, String[] args) {
            Objects.requireNonNull(ctx, "ctx must not be null");
            var bot = ctx.connection();
            if (bot == null) {
                return;
            }
            // sendChatMessage 内部已做 player == null 防御（假人未入服时静默跳过）。
            bot.sendChatMessage("Pong! sf-core is active.");
        }
    }
}
