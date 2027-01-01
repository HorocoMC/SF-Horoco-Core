# sf-extension 移植说明（SoulFire 无头多假人架构）

本模块把常见 Fabric 客户端的 PvP/PvE 辅助能力（目标索敌、假人自动白名单、自动护甲、自动武器）重构为
SoulFire 插件：**每个假人（Bot）独立状态、无物理按键、无全局客户端单例**，并通过
`:sf-core` 的资源仲裁与背包节流和 `:sf-behavior` / `:sf-elytra` 协同。

## 1. 参考代码与版本

参考目录 `../example` 中的开源客户端（仅作行为与 API 参考，不复制实现）：

| 参考 | 目标版本 | 参考文件 |
| --- | --- | --- |
| Meteor-Client (Java) | 1.21.x | `systems/modules/combat/KillAura.java`, `AutoArmor.java`, `AutoWeapon.java` |
| Aoba-Client (Java) | **26.3** | `module/modules/combat/KillAura.java`, `utils/player/InteractionUtils.java`, `utils/entity/DamageUtils.java`, `module/modules/world/AutoTool.java` |
| LiquidBounce (Kotlin) | 26.2 - 26.4 | `utils/item/ItemCategorizations.kt`, `utils/item/ItemExtensions.kt`, `utils/item/armor/ArmorComparator.kt`, `features/module/modules/combat/ModuleAutoWeapon.kt` |

Aoba-Client 与 LiquidBounce 用于核对 **Minecraft 26.3 / 26.x 的真实类签名**（26.4 编译 API 以 Gradle 缓存中 26.4 的真实签名与编译结果为准）；Meteor 用于核对
功能语义。旧版（1.20 / 1.21.1）参考代码中的 API 一律按 26.3 重写，26.4 迁移时经 26.4 真实签名编译复核。

## 2. 必须重构的兼容点

### 2.1 全局单例 -> 每假人 BotContext

参考代码普遍使用 `Minecraft.getInstance().player`、`mc.level`、`mc.gameMode`。
在本工程中：

- `ExtensionPlugin.onBotTick(BotContext)` 从 `context.connection().minecraft()` 取该假人自己的
  `Minecraft` 实例，再取 `player` 与 `gameMode`；严禁缓存到静态字段。
- 每个假人的配置与瞬时状态放在 `ExtensionState`（实现 `DisposableAttachment`），通过
  `BotContext.setAttachment(...)` 挂载；断线时 `BotContext.close()` 自动调用 `dispose()`。
- 命令、Tick 监听器、控制器全部无状态（`static` 工具方法），唯一的状态是 per-Bot attachment。

### 2.2 物理按键 -> 无头输入

- 删除所有 `KeyMapping`、`mc.options.keyAttack.isDown()`、`keyForward.setDown(...)` 依赖。
- 移动通过 `BotConnection.controlState()`（SoulFire 对 26.4 `ClientInput` / `Input` /
  `Vec2` 的无头适配）设置；交互直接走 `MultiPlayerGameMode` 或 `BotAttackSupport`。
- 攻击：参考 Aoba 26.3 的 `MC.gameMode.attack(player, entity)`；本工程改用
  `BotAttackSupport.tryAttack(bot, target, sprinting)`（与 `sf-behavior` 的 CombatController
  同一路径，含服务端合法性校验）。
- 视角：直接写 `player.setYRot / setXRot / setYHeadRot`，每 Tick 限幅 30 度。

### 2.3 资源仲裁（BotResourceLock）

| 动作 | 资源 | owner |
| --- | --- | --- |
| 索敌转向 | `ROTATION` | `sf-extension:aura-rotation` |
| 近战攻击 | `MAIN_HAND_ACTION` | `sf-extension:aura-attack` |
| 追击移动 | `MOVEMENT` | `sf-extension:aura-movement` |
| 自动武器切换 | `MAIN_HAND_ACTION` | `sf-extension:auto-weapon` |
| 自动护甲换装 | `MAIN_HAND_ACTION` + `CHEST_SLOT`（胸甲） | `sf-extension:auto-armor` |

优先级统一使用 `ActionPriority.COMBAT_FOLLOW`，低于 `CRITICAL_SURVIVAL`、`ELYTRA_FLIGHT`、
`EAT_FOOD`、`SHIELD_BLOCK`，因此生存、鞘翅、进食永远可以抢占 PvE 辅助。释放移动资源时仅当
自己仍持有 `MOVEMENT` 才 `controlState().resetAll()`，避免清掉更高优先级控制者的输入。

### 2.4 背包操作（GlobalInventoryLimiter）

参考代码的 `InvUtils.move()/clickSlot()` 直接发包。本工程：

- 所有容器点击经 `PlayerInventoryTransaction` 入队到 `GlobalInventoryLimiter`
  （四 Tick 最小间隔，每 Tick 最多一次点击）。
- 入队前同步读取 `player.inventoryMenu.getStateId()`，并在事务前置条件中重新校验
  `stateId`、源/目标槽位 ItemStack、光标为空、无容器打开；任何一项变化即放弃事务。
- 快捷栏切换（不涉及容器）使用 `Inventory.setSelectedSlot()`，但仍需持有 `MAIN_HAND_ACTION`
  租约，避免与进食、举盾、攻击窗口冲突。
- 胸甲槽位使用 `CHEST_SLOT` 资源，与 `sf-elytra` 的鞘翅换装互斥；已穿鞘翅时不替换胸甲。

### 2.5 事件与命令

- 参考代码的 Orbit / Aoba EventManager -> `CoreAPI.registerTickListener`（`EventBus`）。
- 模块开关与配置 -> `#extension` / `sf extension` 命令（无 GUI，适配无头环境）：
  `aura`、`armor`、`weapon`、`approach`、`range`、`status`、`stop`。
- 命令在 `:sf-core` 中已被投递到 Bot Tick 线程（`BotTaskQueue`），因此状态修改天然串行。

### 2.6 多假人并发

- 命令从终端执行时由 `TerminalCommandBridge` 对每个可见假人分别调用；`ExtensionCommand`
  只操作自己收到的 `BotContext`。
- 不在静态字段保存任何 `LocalPlayer` / `ClientLevel` / `Minecraft` 引用。
- 实体扫描只遍历本假人的 `ClientLevel.entitiesForRendering()`，不跨假人、不跨世界。

### 2.7 PvP 与假人自动白名单

- 参考客户端（Meteor / Aoba / LiquidBounce）的 KillAura 默认把所有 `Player` 当作目标；
  本模块把玩家目标改为 **显式开关** `pvp on`（默认关闭），并复用与 `sf-behavior`
  `CombatController.isFriendlyBot` 相同的判定：
  `CoreAPI.botContextManager().isBotNameOnline(candidate.getGameProfile().name())`。
- 白名单是**实时自动**的：不落配置文件、不缓存名称；新上线的假人立即受保护，
  断线的假人立即退出白名单。`#extension whitelist` 可查看当前名单。
- 目标保留（target id）每 Tick 都会重新校验：关闭 PvP 后，已锁定的玩家目标立即失效并回到 PvE 索敌。
- PvP 开启时优先选择最近的玩家，其次才是敌对生物；武器自动切换同样遵循该目标集合。

## 3. 1.21 -> 26.4 API 映射（已按 26.3 参考代码核对，并经 26.4 编译复核）

| 旧写法 | 26.4 写法 |
| --- | --- |
| `mc.player.getInventory().selectedSlot` | `inventory.getSelectedSlot()` / `setSelectedSlot(int)` |
| `mc.player.swingHand(...)` + `mc.gameMode.attack(...)` | `BotAttackSupport.tryAttack(bot, target, sprinting)` |
| `stack.isDamageableItem()` | `stack.getMaxDamage() > 0` |
| `DataComponents.EQUIPPABLE` 按槽位判断 | `stack.get(DataComponents.EQUIPPABLE).slot()` |
| 附魔/护甲值硬编码 | `stack.get(DataComponents.ATTRIBUTE_MODIFIERS).compute(Attributes.ARMOR, 0.0, slot)` |
| 武器伤害手写表 | `...compute(Attributes.ATTACK_DAMAGE, player.getAttributeBaseValue(Attributes.ATTACK_DAMAGE), EquipmentSlot.MAINHAND)` |
| `KeyMapping.setDown(...)` | `BotConnection.controlState()`（内部适配 26.4 `Input` / `Vec2`） |
| `player.getCooldowns().isOnCooldown(...)` | 不变（26.4 仍是 `ItemCooldowns`） |
| `player.attackStrengthTicker` | `player.getAttackStrengthScale(0.0F)` |

## 4. 性能与线程规则

- Tick 热路径：无 `.stream()`、无新数组/集合、无 `Optional` 包装；`RotationAngles.Mutable`
  复用，实体扫描只做平方距离比较。
- 跨线程状态：命令/终端线程只入队 `BotTaskQueue`；attachment 字段使用 `volatile`，
  复合状态转换使用 `synchronized`。
- 每个假人的状态在断线时通过 `Dispose()` 清空，不保留世界/玩家引用。

## 5. 验证状态

- 按项目所有者要求，本次不执行本地 `./gradlew clean build`；验收走 GitHub Actions
  （`.github/workflows/build.yml` 已把 `sf-extension` 纳入编译、JAR 打包校验与产物上传）。
- CI 覆盖：全模块 `clean build`、`sf-extension.jar` 存在性、`fabric.mod.json` 元数据、
  entrypoint、依赖声明、独立打包（不包含其它插件包）、以及无 `TODO` / 无 Stream 的源码约束。
- 本地可做的静态核对：所有 Minecraft 26.4 API 均对照 Gradle 缓存中 26.4 的真实签名编译核对（历史核对基于 26.3 参考客户端，见第 1、3 节），未凭旧版本记忆编写。
- 26.4 迁移复核：已在 Windows 宿主执行 `./gradlew clean build`（SoulFire 2.11.1 + Minecraft 26.4 钉点），六模块编译与 173 项测试全部通过。

## 6. 范围声明

本模块仅面向**授权私有沙盒测试服**。默认只选择 `Enemy` 敌对生物；`pvp on` 后才把其他玩家
纳入目标，且由 sf-core 管理的假人（`BotContextManager.isBotNameOnline`）始终自动白名单，
不会被攻击。不包含任何反检测、伪装或规避服务端校验的功能。