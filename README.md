# SoulFire Plugins Monorepo

Java 25 Fabric/SoulFire plugins maintained as independent Gradle subprojects. `sf-core` provides shared Bot contexts, action-resource locks, command dispatch, tick events, and math utilities. `sf-behavior` and `sf-elytra` are separate companion plugins; neither bundles `sf-core` or depends on the other.

## Compatibility

| Component | Version |
| --- | --- |
| Java toolchain | 25 |
| SoulFire | 2.10.10 |
| SoulFire host Minecraft API | 26.3 |
| Bot remote-server protocol | 1.21.11 |
| Fabric Loader | 0.19.5 |
| Fabric Loom | 1.19.7 |

> **Version distinction:** SoulFire 2.10.10's pinned source declares `minecraft_version=26.3`; all plugins compile against that host API. Minecraft 1.21.11 is the Bot's remote-server protocol target, not the Fabric client API dependency. In particular, inventory operations use MC 26.3's `MultiPlayerGameMode.handleContainerInput(..., ContainerInput, ...)` API rather than the older `handleInventoryMouseClick` signature.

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

## Behavior plugin

Every Bot has an isolated `BehaviorState`. Its movement and combat controllers use SoulFire's `ControlState`, collision-box aiming with target-velocity lead, bounded rotation, a twenty-tick stuck sidestep recovery, ground/lava hazard probes, attack cooldown checks, critical-hit timing, combat strafing, and friendly-managed-Bot checks.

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

The offhand manager equips a shield by default and switches to an available totem during configured low-health, dangerous-fall, nearby-explosion, or shield-cooldown crises. It waits for the crisis to clear and the configured recovery-health threshold before restoring the shield. Offhand inventory actions retain a four-tick cooldown. The shield controller considers nearby hostile facing/targeting and predicted arrow, trident, and fireball trajectories; it yields to eating and briefly releases for charged melee attacks. Auto-eat uses the 26.3 food/consumable components, filters harmful food, and restores the previous hotbar/inventory arrangement after eating.

## Independent Elytra plugin

`sf-elytra` attaches its own flight state to each Bot and has no dependency on `sf-behavior`. It equips the most durable eligible Elytra, remembers the displaced chest item, starts fall-flying with the host's `ServerboundPlayerCommandPacket` API, steers toward a coordinate or player, manages firework rockets and cooldowns, and restores chest equipment after landing. A configurable high-altitude fall rescue takes the `CRITICAL_SURVIVAL` lease for equipment, rotation, movement, takeoff, and emergency rocket actions.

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
