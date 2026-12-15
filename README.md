# SoulFire Plugins Monorepo

Java 25 Fabric/SoulFire plugins maintained as independent Gradle subprojects. `sf-core` provides shared Bot contexts, action-resource locks, a four-tick global inventory-click limiter, a tick-thread task queue, command dispatch, events, and math utilities. `sf-behavior` and `sf-elytra` are separate companion plugins; neither bundles `sf-core` or depends on the other.

## Compatibility

| Component | Version |
| --- | --- |
| Java toolchain | 25 |
| SoulFire | 2.10.10 |
| SoulFire host Minecraft API | 26.3 |
| Bot target-server protocols | 1.20.1+ (selected/configured by SoulFire/ViaVersion) |
| Fabric Loader | 0.19.5 |
| Fabric Loom | 1.19.7 |

> **Version distinction:** SoulFire 2.10.10's pinned source declares `minecraft_version=26.3`; all plugins compile against that host API. Bots negotiate a separately selected remote-server protocol through SoulFire/ViaVersion (including 1.20.1+), independent of the host's Fabric client API. This floor is supported by the source evidence checked here: `BotSettings` builds choices dynamically from ViaVersion's `ProtocolVersion.getReversedProtocols()` (excluding auto-detect); ViaFabricPlus 5.1.4 metadata includes `1.20-1.20.1`; and ViaVersion 5.12.3-SNAPSHOT source (commit `4d5d5e3`) registers that range and tests that `getClosest("1.20.1")` selects it. This verifies upstream source support, not the contents of SoulFire's exact resolved ViaFabricPlus snapshot artifact. Inventory operations use MC 26.3's `MultiPlayerGameMode.handleContainerInput(..., ContainerInput, ...)` API rather than the older `handleInventoryMouseClick` signature.

## Project layout

```text
.
├── sf-core/
│   └── src/                         # Shared APIs, context lifecycle, event bus, math, and tests
├── sf-behavior/
│   ├── src/main/java/com/soulfiremc/plugin/behavior/
│   │   ├── BehaviorMod.java
│   │   ├── BehaviorPlugin.java
│   │   ├── api/BehaviorAPI.java
│   │   ├── command/                 # #follow, #goto, #attack, #guard, #stop, #status, #bconfig
│   │   ├── controller/              # Movement, follow, goto, combat, guard
│   │   ├── state/                   # Per-Bot mode/config attachment
│   │   └── survival/                # Offhand shield/totem, threat shield, auto-eat
│   └── src/main/resources/fabric.mod.json
├── sf-elytra/
│   ├── src/main/java/com/soulfiremc/plugin/elytra/
│   │   ├── ElytraMod.java
│   │   ├── ElytraPlugin.java
│   │   ├── api/                     # Public per-Bot flight state API
│   │   ├── command/                 # #flyto, #flyfollow, #flystop, #elytraconfig
│   │   ├── flight/                  # Equipment, steering, rocket, restore, and rescue logic
│   │   └── state/                   # Per-Bot flight attachment
│   └── src/main/resources/fabric.mod.json
├── build.gradle                     # Shared Loom, Java 25, host, and dependency configuration
└── settings.gradle                  # Includes :sf-core, :sf-behavior, and :sf-elytra
```

## Shared resource locks

Each `BotContext` owns a `BotResourceLock` with independent tick-expiring leases for movement, rotation, main-hand actions, offhand slot changes, and chest-slot changes. A strictly higher priority may preempt a lower-priority owner; leases expire automatically if not renewed. The priority bands are `CRITICAL_SURVIVAL` 100, `ELYTRA_FLIGHT` 80, `EAT_FOOD` 60, `SHIELD_BLOCK` 40, and `COMBAT_FOLLOW` 20. The core advances the lock once before tick listeners run and clears it when a Bot context closes.

Every behavior/Elytra inventory transaction enters the same per-Bot FIFO and reserves the shared click limiter before each `handleContainerInput` packet. The interval is four Bot ticks, and multi-click exchanges retain their cursor/menu state while stepping one click at a time. Cross-thread commands and companion API updates are drained from a `ConcurrentLinkedQueue<Consumer<BotContext>>` at the beginning of each Bot tick, with a per-tick task budget to keep hot paths bounded.

## Behavior plugin

Every Bot has an isolated `BehaviorState`. Its movement and combat controllers use SoulFire's `ControlState`, collision-box aiming with smoothed/clamped target-velocity prediction, bounded rotation, repeated alternating sidestep recovery with periodic jumps, ground/lava hazard probes, attack cooldown checks, critical-hit timing, combat strafing, and friendly-managed-Bot checks.

Commands:

```text
#follow <player> [stop-distance]   (default 2.5 blocks)
#goto <x> <y> <z>
#attack <player>
#guard <player> [radius]           (default 6 blocks)
#stop
#status
#bconfig <crit|totem|eat> <on|off>
#bconfig lowhp <health>             (default 10)
#bconfig return <health>            (default 14)
```

The offhand manager equips a shield by default and switches to an available totem during configured low-health, dangerous-fall, nearby-explosion, or shield-cooldown crises. It waits for the crisis to clear and the configured recovery-health threshold before restoring the shield. Offhand, food, rocket, and chest-equipment clicks all use the shared four-tick limiter. The shield controller considers nearby hostile facing/targeting, tracks axe wielders earlier in their approach, and predicts arrow, trident, and fireball trajectories; it yields absolutely to active or pending eating and briefly releases for charged melee attacks. Auto-eat uses the 26.3 food/consumable components, filters harmful food, and restores the previous hotbar/inventory arrangement after eating.

## Independent Elytra plugin

`sf-elytra` attaches its own flight state to each Bot and has no dependency on `sf-behavior`. It equips the most durable eligible Elytra, remembers the displaced chest item, starts fall-flying with the host's `ServerboundPlayerCommandPacket` API, steers toward a coordinate or player, raycasts forward to bypass obstacles, and restores chest equipment through the paced transaction queue after landing. Coordinate flights begin a 15-block flare that disables rockets and guides the Bot toward a grounded arrival before restoring chest gear. A configurable high-altitude fall rescue takes the `CRITICAL_SURVIVAL` lease for equipment, rotation, movement, takeoff, and emergency rocket actions.

Commands:

```text
#flyto <x> <y> <z>
#flyfollow <player> [stop-distance]
#flystop
#elytraconfig
#elytraconfig rockets <on|off>
#elytraconfig cooldown <5..200>
#elytraconfig durability <1..432>
#elytraconfig distance <2..64>
#elytraconfig rescue <altitude> <fall-distance>
```

## Build and test

Requires a Java 25 JDK. From the repository root:

```bash
./gradlew :sf-core:build
./gradlew :sf-behavior:build
./gradlew :sf-elytra:build
./gradlew clean build
```

The build produces three independent plugin JARs:

```text
sf-core/build/libs/sf-core.jar
sf-behavior/build/libs/sf-behavior.jar
sf-elytra/build/libs/sf-elytra.jar
```

Install all three JARs in SoulFire's `minecraft/mods/` directory. The two companion plugins declare `sf-core` as a Fabric dependency and use `compileOnly project(':sf-core')`; they do not bundle the core JAR. The Gradle test tasks run on JUnit 5.

The GitHub Actions workflow builds the pinned SoulFire 2.10.10 source into Maven Local, then runs the complete multi-project build and tests and uploads the standalone plugin JARs.
