# SoulFire-Core（sf-core）

SoulFire 平台的核心基础设施插件：为后续 Behavior、AI 与集群编队插件提供
**Bot 上下文隔离、命令总线、零临时对象 Tick 广播、资源生命周期清理与安全数学工具**。

| 项目 | 版本 |
| --- | --- |
| SoulFire | 2.10.10 |
| 插件编译 / Fabric 宿主 API | Minecraft 26.3 |
| Bot 连接目标协议（本部署） | Minecraft 1.21.11 |
| Fabric Loader | 0.19.5 |
| Java | 25 |

> **版本区分：** `gradle/libs.versions.toml` 中的 Minecraft 版本是 SoulFire 2.10.10 插件运行时的编译 API，
> 其 2.10.10 源码声明 `minecraft_version=26.3`。本部署的 Bot 目标协议为 Minecraft 1.21.11，
> 应在 SoulFire 的 Bot / 协议设置中选择；它不是 sf-core 的 `com.mojang:minecraft` 编译依赖版本。

## 核心源码

```
src/main/java/com/soulfiremc/sfcore/
├── CoreMod.java                            # Fabric 入口：SoulFireAPI.loadPlugin(new CorePlugin())
├── CorePlugin.java                         # 桥接 init / tick / disconnect / remove / chat 事件
├── CoreRuntime.java                        # 启停门禁、注册表清理与僵尸 Context 定时扫描
└── api/
    ├── CoreAPI.java                        # 统一 Facade
    ├── context/
    │   ├── BotContext.java                 # 并发 attachments、清理钩子、断开后释放 Bot 引用
    │   ├── BotContextAttachment.java        # 带 Context 参数的生命周期 attachment 接口
    │   ├── DisposableAttachment.java        # dispose/close 生命周期附件
    │   └── BotContextManager.java           # Bot -> Context 并发单例映射与离线清理
    ├── command/
    │   ├── ISubCommand.java                # 原始 String[] 参数兼容接口
    │   ├── TypedSubCommand.java             # Java 25 typed 参数子命令接口
    │   ├── CommandArgument.java             # sealed Positional / Option record
    │   ├── CommandInvocation.java           # 不可变命令参数记录
    │   ├── CommandSource.java               # console / chat / internal 来源权限
    │   └── CommandManager.java              # 并发注册、长度限制、来源校验、内置 #ping
    ├── event/
    │   └── EventBus.java                    # Tick listener 快照，热路径不创建 iterator
    └── math/
        ├── RotationAngles.java              # 不可变角度 record + 可复用 Mutable 输出
        ├── LookAtCalculator.java            # 零临时对象的 Mutable 热路径
        └── EntityFinder.java                 # 同维度、存活、非旁观实体查找
.github/workflows/build.yml                  # Java 25 自动构建 / 测试 / JAR artifact
src/main/resources/fabric.mod.json
src/test/java/...                            # 数学与命令参数测试
```

## Zero-GC 视角计算

普通调用返回不可变记录（适合命令、低频业务）；Bot 每 Tick 应复用输出容器：

```java
// 每个 Bot / Tick 执行线程独占一个 scratch holder，不要跨 Bot 或跨线程共享。
private final RotationAngles.Mutable rotationScratch = new RotationAngles.Mutable();

var selfEye = self.getEyePosition();
var targetEye = target.getEyePosition();
LookAtCalculator.getLookAtAngles(
    selfEye.x, selfEye.y, selfEye.z,
    targetEye.x, targetEye.y, targetEye.z,
    rotationScratch);
bot.rotationControl().lookTo(rotationScratch.yaw(), rotationScratch.pitch());
```

带输出容器的重载只用 primitive 局部变量和一个 `long` 装载两个 float 位模式；正常路径不创建
数组、记录或临时对象。平方距离先进行近零阈值判断；只有之后计算 Pitch 时才取水平距离。
如果无需零分配，可以使用 `RotationAngles getLookAtAngles(...)`。

## 结构化子命令（Java 25 switch pattern matching）

`TypedSubCommand` 获取不可变 `CommandInvocation`；位置参数和 `--option=value` 使用 sealed record
表示，可在 switch 中穷尽匹配：

```java
CoreAPI.registerCommand(new TypedSubCommand() {
    @Override public String getName() { return "follow"; }
    @Override public String getDescription() { return "Look at an online player."; }
    @Override public boolean canExecute(CommandSource source) {
        return source == CommandSource.IN_GAME_CHAT;
    }

    @Override
    public void execute(BotContext ctx, CommandInvocation invocation) {
        var targetName = invocation.positionalArguments().stream().findFirst().orElse(null);
        if (targetName == null) return;

        var bot = ctx.connection();
        var minecraft = bot.minecraft();
        if (minecraft == null || minecraft.player == null) return;
        var target = EntityFinder.findOnlinePlayerOrNull(minecraft.player, targetName);
        if (target == null) return;

        var selfEye = minecraft.player.getEyePosition();
        var targetEye = target.getEyePosition();
        var angles = LookAtCalculator.getLookAtAngles(
            selfEye.x, selfEye.y, selfEye.z,
            targetEye.x, targetEye.y, targetEye.z);
        bot.rotationControl().lookTo(angles.yaw(), angles.pitch());

        var radius = invocation.option("radius")
            .flatMap(CommandArgument.Option::value)
            .map(Integer::parseInt)
            .orElse(6);
    }
});
```

旧式 `ISubCommand.execute(BotContext, String[])` 仍受支持；它接收参数原文，不含命令名。命令输入会先 trim，
以任意连续空白切分，且原始长度限制为 512 个 UTF-16 字符。命令名使用 `Locale.ROOT` 规范化，不区分大小写。
`ISubCommand.canExecute(CommandSource)` 默认拒绝 `IN_GAME_CHAT`；需要响应聊天的命令必须显式授权。
内置 `#ping` 已显式允许聊天来源。`CoreAPI` 在插件 `onEnable` 前及 `onDisable` 后会抛出明确的 `IllegalStateException`。

## 生命周期附件

Context 被移除、清空，或 attachment 被替换/单独移除时，会调用清理钩子。attachment 可实现
`BotContextAttachment`、`DisposableAttachment` 或 `AutoCloseable`：

```java
final class FollowState implements BotContextAttachment {
    @Override
    public void onDetach(BotContext ctx) {
        // 解除自己的订阅并清空可能引用 Entity / Level 的字段。
    }
}
```

SoulFire 2.10.10 的真实事件名为 `BotDisconnectedEvent` 与 `BotConnectionRemovedEvent`；
sf-core 在两种事件中幂等清理。Tick 还检查 `BotConnection.isDisconnecting()`，因为该版本没有
通用的 `isConnected()` getter。`BotContext.close()` 运行所有 attachment 钩子并清空附件表；
完成后它会清空自身的 BotConnection 强引用，降低暂存 Context 间接持有 `Minecraft`、`LocalPlayer`
或 `ClientLevel` 的风险。

```java
// 零 Optional 分配读取路径，可用于每 Tick 的组件查找。
var state = ctx.getAttachmentOrNull(FollowState.class);
if (state != null) state.tick(ctx);
```

## Tick 订阅与异常隔离

```java
CoreAPI.registerTickListener(ctx -> {
    var state = ctx.getAttachmentOrNull(FollowState.class);
    if (state != null) state.tick(ctx);
});
```

监听器使用 `CopyOnWriteArrayList` 管理动态注册；注册/注销时重建 volatile 数组快照。每 Bot Tick
只读取并遍历数组，不分配 `CopyOnWriteArrayList` iterator。连接、LocalPlayer 或 ClientLevel 尚未就绪时不分发。
每个 listener 单独统计连续异常；成功后计数清零，连续失败超过 10 次后熔断并仅告警一次。独立 daemon 扫描器
每 30 秒清理断线/已关闭的 Context，不占用 Bot Tick 线程；`onDisable` 停止扫描器、清空 listener/命令注册表并关闭全部 Context。

## 严格实体有效性

`EntityFinder` 仅返回同时符合以下条件的目标：目标非 null、与自身在同一个 Level 实例、未被移除、
`isAlive()`、`getHealth() > 0`、非 spectator、名称匹配。Minecraft 世界/实体对象不保证跨线程安全；
查找必须在对应 Bot 的游戏/Tick 线程执行。高频场景可调用 `findOnlinePlayerOrNull(...)` 避免 `Optional` 包装。

## GitHub Actions 自动构建

`.github/workflows/build.yml` 会在任意分支 push、目标为 `main` 的 pull request，以及手动触发时运行：

1. 安装 Temurin Java 25 并缓存 Gradle 依赖；
2. 检出 SoulFire 2.10.10 对应的固定源码 revision，并执行 `:mod:publishToMavenLocal`，供插件构建使用；
3. 执行 `./gradlew --no-daemon clean build --stacktrace`（包含测试）；
4. 将 `build/libs/*.jar` 上传为本次 Actions run 的 artifact，保留 14 天。

工作流从 SoulFire 2.10.10 的固定源码 revision 本地构建 `mod`，因为该版本的 Maven 坐标目前无法从公开仓库解析；这可以在不升级 SoulFire 依赖的前提下保持构建可复现。

## 构建与安装

```bash
# 需要 JDK 25
./gradlew build
./gradlew test

# jar 位于 build/libs/，放入 SoulFire 的 minecraft/mods/ 后重启。
```
