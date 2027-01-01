# AGENTS.md - SoulFire Plugins Monorepo 开发规范

## 1. 环境与技术栈
- **语言**: Java 25 (支持虚拟线程、Record、现代 Switch 模式匹配)
- **目标平台**: SoulFire 2.11.1 + Minecraft 26.4 (Fabric Loader)
- **构建方式**: Gradle 多模块 Monorepo，验证编译命令为 `./gradlew clean build`
- **运行环境**: 手机端 Termux PRoot Debian (受限内存 `-Xmx4096M`，严禁在 20 TPS 热路径产生 GC 垃圾)

## 2. 现有模块架构（严禁破坏已有模块核心逻辑）
- `:sf-core`: 核心基础设施底座
  - 提供 `CoreAPI`、`BotContext`、`DisposableAttachment`（挂载 Per-Bot 独立状态，断线自动销毁防泄漏）
  - 提供 `CommandManager`（同时桥接至 SoulFire 原生终端 `CommandManagerInitEvent` 的 `sf <cmd>` 命令树）
  - 提供 `BotResourceLock`（控制权优先级仲裁：`MOVEMENT`, `ROTATION`, `MAIN_HAND_ACTION`, `OFFHAND_SLOT`, `CHEST_SLOT`）
  - 提供 `GlobalInventoryLimiter`（全局背包容器点击节流，防止同 Tick 多模块并发换装）
  - 提供 `BotTaskQueue`（线程安全任务队列，外部线程操作必须入队在 Bot Tick 线程消费）
- `:sf-behavior`: 物理移动 (`ClientInput` 26.4 适配)、平滑运镜、战斗、防御、吃食、图腾、搭桥与挖掘
- `:sf-elytra`: 鞘翅换装、巡航与高空防摔
- `:sf-swarm`: N 级树形指挥编队（总指挥 -> 多层级长官 -> 士兵方阵）
- `:sf-ai-agent`: 大模型异步意图调度（Zhipu GLM-4.7-Flash）

## 3. 新增子模块接入硬性约束
1. **状态隔离**: 所有新模块的状态必须实现 `DisposableAttachment` 并通过 `BotContext` 按 Bot 实例隔离，严禁使用全局静态变量保存单个假人状态。
2. **源码对齐**: 所有 Minecraft 26.4 API 调用（如 `ClientInput`、`DataComponents`、`InventoryMenu` 槽位与 `stateId`）必须核对当前工程 Gradle 缓存中的真实类签名，严禁凭旧版 1.21.1 记忆编写。
3. **协同互斥**: 任何涉及移动、视角、双手或背包槽位的操作，必须接入 `:sf-core` 的 `BotResourceLock` 与 `GlobalInventoryLimiter`。
4. **热路径 Zero-GC**: 在每 Tick 执行的回调函数内，严禁使用 Java `.stream()` 或每帧创建新数组/集合。
5. **命令注册**: 统一通过 `CoreAPI` 注册子命令，自动获得 SoulFire 原生终端 `sf <cmd>` 与 `bot <names> sf <cmd>` 的调用及回显支持。