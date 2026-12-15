# SoulFire Plugins Monorepo

Java 25 Fabric/SoulFire plugins maintained as independent Gradle subprojects. `sf-core` provides shared Bot contexts, command dispatch, Tick events, and math utilities; `sf-behavior` depends on the core API at compile time and is packaged as a separate plugin JAR.

## Compatibility

| Component | Version |
| --- | --- |
| Java toolchain | 25 |
| SoulFire | 2.10.10 |
| SoulFire host Minecraft API | 26.3 |
| Bot remote-server protocol | 1.21.11 |
| Fabric Loader | 0.19.5 |
| Fabric Loom | 1.19.7 |

> **Version distinction:** SoulFire 2.10.10's pinned source declares `minecraft_version=26.3`; both plugins must compile against that host API. Minecraft 1.21.11 is the Bot's remote-server protocol target, not the Fabric client API dependency. Pinning the shared dependency to 1.21.11 while keeping SoulFire 2.10.10 would mix incompatible host API versions.

## Project layout

```text
.
├── sf-core/
│   └── src/                         # Existing sf-core sources/resources/tests, moved unchanged
├── sf-behavior/
│   ├── src/main/java/com/soulfiremc/plugin/behavior/
│   │   ├── BehaviorMod.java
│   │   ├── BehaviorPlugin.java
│   │   ├── api/BehaviorAPI.java
│   │   ├── command/                 # #follow, #goto, #attack, #guard, #stop, #status, #bconfig
│   │   ├── controller/              # Movement, follow, goto, combat, guard
│   │   ├── state/                   # Per-Bot mode/config attachment
│   │   └── survival/                # Auto-totem and auto-eat
│   └── src/main/resources/fabric.mod.json
├── build.gradle                    # Shared Loom, Java 25, mappings, and dependencies
└── settings.gradle                 # Includes :sf-core and :sf-behavior
```

The `sf-core/src` move preserved all source, metadata, and test file contents. Its sole source addition is `BotContextManager.isBotNameOnline`, a read-only API used by behavior combat to protect all active managed Bots without copying the context list.

## Behavior plugin

Each Bot gets an independent `BehaviorState` attached to its `BotContext`. The state implements `DisposableAttachment`, defaults `autoCriticals` off and `autoTotem`/`autoEat` on, and clears target references and timers when detached. `BehaviorAPI` exposes `startFollow`, `startGoto`, `startAttack`, `startGuard`, `stopBehavior`, and `getState` for companion plugins.

Commands are registered through Core's source-aware command bus and explicitly allow in-game chat:

```text
#follow <player> [stop-distance]   (default 2.5 blocks)
#goto <x> <y> <z>
#attack <player>
#guard <player> [radius]           (default 6 blocks)
#stop
#status
#bconfig <crit|totem|eat> <on|off>
```

`#stop` sets the mode to `IDLE` and requests a one-shot neutral movement input. Follow and guard time out safely after 200 missing-target ticks. The controllers use squared-distance checks, no streams, SoulFire's `ControlState` movement API, and a 45-degree-per-tick turn cap. Combat checks the sf-core Bot registry before every player attack, waits for at least 0.95 attack strength, checks the remaining yaw/pitch error stays below 10 degrees, and only performs configured critical attacks while falling. Eating keeps movement available while suppressing melee attacks.

Auto-totem checks the offhand every tick and uses paced inventory-menu clicks to equip a backpack totem into slot 45, with a four-tick cooldown. Auto-eat uses `DataComponents.FOOD` and `DataComponents.CONSUMABLE`, rejects rotten flesh, poisonous potatoes, spider eyes, pufferfish, suspicious stew, and consumables with harmful status effects; at full hunger it only tries foods that can be consumed at full hunger. It restores the prior selected slot and any inventory swap when finished. This implementation intentionally uses the pinned 2.10.10 host API (`handleContainerInput` on MC 26.3). It is not source-compatible with a Fabric host built on MC 1.21.11, where inventory clicks use the older `handleInventoryMouseClick`/click-type API; switching the host dependency to 1.21.11 requires a version-specific inventory adapter and matching SoulFire host build.

## Build

Requires a Java 25 JDK. From the repository root:

```bash
./gradlew :sf-core:build
./gradlew :sf-behavior:build
./gradlew clean build
```

The build produces independent plugin JARs:

```text
sf-core/build/libs/sf-core.jar
sf-behavior/build/libs/sf-behavior.jar
```

Install both JARs in SoulFire's `minecraft/mods/` directory. `sf-behavior` declares `sf-core` as a Fabric dependency and uses `compileOnly project(':sf-core')`, so it does not bundle the core JAR. Its test source set also declares the core with `testImplementation` so the core API is available when compiling and running tests.

The GitHub Actions workflow builds the pinned SoulFire 2.10.10 source into Maven Local, then runs the complete multi-project build and tests and uploads both plugin JARs.
