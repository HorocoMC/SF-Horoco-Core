# SoulFire-Core（sf-core）

SoulFire 平台的核心基础设施插件：为后续的动作（Behavior）、AI 与集群编队插件提供
**上下文隔离、命令注册总线、Tick 事件分发与安全数学工具**。

| 项目 | 版本 |
| --- | --- |
| SoulFire | 2.10.10 |
| 插件编译 / Fabric 宿主 API | Minecraft 26.3 |
| Bot 连接目标协议（本部署） | Minecraft 1.21.11 |
| Fabric Loader | 0.19.5 |
| Java | 25（虚拟线程、Record、Pattern Matching） |
| 插件 ID | `sf-core` |

> **版本区分：** 这里的 Minecraft 26.3 是 SoulFire 2.10.10 自身 Fabric 客户端运行时及插件 API 的编译版本；
> 你使用的 1.21.11 是 Bot 连接远程游戏服务器时所选的目标协议版本。两者用途不同，
> 不应把 `gradle/libs.versions.toml` 中的 `minecraft` 改成 1.21.11：插件需要与 SoulFire 宿主的
> Minecraft 类和二进制 API 对齐。请继续在 SoulFire 的 Bot / 协议设置中选择 1.21.11。

## 目录结构

```
src/main/java/com/soulfiremc/sfcore/
├── CoreMod.java                      # Fabric 入口：SoulFireAPI.loadPlugin(new CorePlugin())
├── CorePlugin.java                   # SoulFire 外部插件：桥接初始化、Tick、聊天与移除事件
└── api/
    ├── CoreAPI.java                  # 统一外观（Facade）：后续插件只依赖它
    ├── context/
    │   ├── BotContext.java           # 单假人上下文：ConcurrentHashMap 动态组件挂载
    │   └── BotContextManager.java    # 单例：BotConnection -> BotContext 映射
    ├── command/
    │   ├── ISubCommand.java          # 聊天子命令接口
    │   └── CommandManager.java       # 命令注册表 + 前缀判定/参数切分/分发（含内置 #ping）
    ├── math/
    │   ├── LookAtCalculator.java     # 视角 Yaw/Pitch 计算（纯函数）
    │   └── EntityFinder.java         # 在线玩家安全查找（null/移除/死亡防御）
    └── event/
        └── EventBus.java             # Tick 广播总线（BotTickCallback 订阅）
src/main/resources/fabric.mod.json    # Fabric 模组元数据
src/test/java/...                     # 纯逻辑单元测试（视角数学、命令解析）
```

## 与任务规范的 API 对照

任务规范中的包名与方法名为示意写法，实际 SoulFire 2.10.10 的 API 如下
（均已对照 SoulFire 2.10.10 源码核实）：

| 规范写法 | 真实 API（2.10.10） | 说明 |
| --- | --- | --- |
| `com.soulfiremc.api.*` | `com.soulfiremc.server.api.*` | SoulFire 官方 API 包名 |
| `com.soulfiremc.api.plugin.Plugin` | `com.soulfiremc.server.api.ExternalPlugin` | 外部插件基类（`Plugin` 为 sealed 基类） |
| `SoulFireAPI.loadPlugin(...)` | `com.soulfiremc.server.api.SoulFireAPI.loadPlugin(...)` | 一致 |
| `BotConnection` | `com.soulfiremc.server.bot.BotConnection` | 一致 |
| `bot.sendChat(...)` | `bot.sendChatMessage(...)` | 官方发送聊天方法（内部已做 player null 防御） |
| `self.level().players()` | `self.level() instanceof ClientLevel` 后取 `players()` | `Entity.level()` 声明类型为 `Level`，需收窄到 `ClientLevel` |
| 每 Tick 遍历所有在线 Bot | 监听 `BotPostTickEvent` 逐假人分发 | 每个在线假人每 Tick 触发一次，等价于遍历 |

## 给后续插件的使用示例

```java
// 1. 注册聊天子命令：游戏内发送 #follow Steve 触发
CoreAPI.registerCommand(new ISubCommand() {
    @Override public String getName() { return "follow"; }
    @Override public String getDescription() { return "Follow a player."; }
    @Override public void execute(BotContext ctx, String[] args) {
        // 参数与 Minecraft 原生对象都可能尚未就绪，先做边界检查。
        if (args.length == 0) return;
        var bot = ctx.connection();
        var minecraft = bot.minecraft();
        if (minecraft == null || minecraft.player == null) return;
        var self = minecraft.player;
        var target = EntityFinder.findOnlinePlayer(self, args[0]);
        target.ifPresent(player -> {
            var angles = LookAtCalculator.getLookAtAngles(
                self.getX(), self.getEyeY(), self.getZ(),
                player.getX(), player.getEyeY(), player.getZ());
            bot.rotationControl().lookTo(angles[0], angles[1]);
        });
    }
});

// 2. 订阅 Tick：每个假人每 Tick 触发
CoreAPI.registerTickListener(ctx -> {
    // 读取本插件挂载在该假人上的组件状态（上下文隔离）
    ctx.getAttachment(MyAiState.class).ifPresent(state -> state.tick(ctx));
});

// 3. 挂载组件状态
CoreAPI.getBotContext(bot).setAttachment(MyAiState.class, new MyAiState());
```

## 构建与安装

```bash
# 需要 JDK 25（Gradle toolchain 会自动准备）
./gradlew build

# 产物位于 build/libs/sf-core-1.0.0-SNAPSHOT.jar
# 复制到 SoulFire 后端目录的 minecraft/mods/ 下，重启 SoulFire 即可
```

运行单元测试：

```bash
./gradlew test
```

## 设计约束落实

1. **工业级健壮性**：所有触及 Minecraft 原生对象（`level()`、`minecraft.player`、
   `getName()` 等）的位置均做防御性 null 校验；`EntityFinder` 额外过滤
   `isRemoved()` 与生命值 `<= 0` 的实体。
2. **线程安全**：`BotContext.attachments` 与 `BotContextManager` 映射使用
   `ConcurrentHashMap`；命令注册表使用 `ConcurrentHashMap`（命令名小写归一）；
   Tick 监听器使用 `CopyOnWriteArrayList`（分发快照、故障隔离）。
3. **故障隔离**：子命令与 Tick 回调的异常均被捕获并记录日志，不中断假人运行。
4. **生命周期清理**：假人被移除时自动清理其 `BotContext`，防止内存泄漏。
