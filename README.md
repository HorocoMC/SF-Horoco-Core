# SoulFire Plugins Monorepo

Java 25 Fabric/SoulFire plugins maintained as independent Gradle subprojects. `sf-core` provides shared Bot contexts, action-resource locks, a four-tick global inventory-click limiter, a tick-thread task queue, command dispatch, events, and math utilities. `sf-behavior` and `sf-elytra` are separate companions; `sf-swarm` composes the public core and behavior APIs for coordinated formations. Companion JARs do not bundle their dependencies.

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
├── sf-swarm/
│   ├── src/main/java/com/soulfiremc/plugin/swarm/
│   │   ├── SwarmMod.java
│   │   ├── SwarmPlugin.java
│   │   ├── api/                     # Public control facade and immutable status snapshots
│   │   ├── command/                 # Global #swarm command
│   │   ├── formation/               # Roster assignment, slot geometry, tick coordinator
│   │   └── state/                   # Per-Bot role/slot and global roster attachment state
│   └── src/main/resources/fabric.mod.json
├── build.gradle                     # Shared Loom, Java 25, host, and dependency configuration
└── settings.gradle                  # Includes :sf-core, :sf-behavior, :sf-elytra, and :sf-swarm
```

## Shared resource locks

Each `BotContext` owns a `BotResourceLock` with independent tick-expiring leases for movement, rotation, main-hand actions, offhand slot changes, and chest-slot changes. A strictly higher priority may preempt a lower-priority owner; leases expire automatically if not renewed. The priority bands are `CRITICAL_SURVIVAL` 100, `ELYTRA_FLIGHT` 80, `EAT_FOOD` 60, `SHIELD_BLOCK` 40, `SWARM_FORMATION` 30, and `COMBAT_FOLLOW` 20. The core advances the lock once before tick listeners run and clears it when a Bot context closes.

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

## N-tier swarm plugin

`sf-swarm` is the fourth independent plugin module. It depends on the public `sf-core` and `sf-behavior` APIs without bundling either JAR. Tier 0 is the configured commander; arbitrary intermediate tiers have configurable titles, target sizes or named rosters, and stable case-insensitive Bot ordering. Explicit parent overrides are checked for self-reference, cycles, and downward-tier control when assigned and again during each tree compilation. A disconnect recompiles the tree from the online-roster revision, deterministically re-parents children, and restores a valid explicit parent when it returns.

Tree sorting, parent selection, validation, and bottom-up subtree-width layout run only when a configuration or online-context fingerprint changes. Each Bot then uses its cached parent, tier/title, formation offset, and parent UUID on the tick fast path. SQUARE, LINE, COLUMN, and WEDGE layouts reserve space for child subtrees. Same-world coordinate snapshots carry the namespaced dimension key; Bots brake and wait if the parent is unavailable or the key differs. Parent yaw is shared and smoothed, and follower rotation is capped at five degrees per tick. Formation owns the priority-30 movement/rotation lease and releases it once when charging or stopping.

`SwarmAPI.snapshot()` remains available for the previous compact role view. `SwarmAPI.treeSnapshot()` exposes immutable N-tier nodes, parent edges, offsets, widths, tier titles, validation warnings, and fresh positions for dashboards or AI consumers. Command-driven cross-Bot charge, reform, and stop operations are serialized through `BotTaskQueue`.

Commands (titles are one token; named rosters are comma-separated):

```text
#swarm start <commander> [square|line|column|wedge] [generals]  (compatible default: square, 2 leaders)
#swarm tier <1..32> <title> <count|all|bot1,bot2,...>
#swarm assign <bot> <parent|auto>
#swarm launch
#swarm shape <square|line|column|wedge>   (formation is a compatibility alias)
#swarm attack <target-player> [subtree-root]
#swarm charge <target-player> [subtree-root]
#swarm reform [subtree-root]
#swarm status
#swarm stop
```

An attack/charge command from the configured commander defaults to the whole tree; from a managed Bot it defaults to that Bot's subtree. `tier` counts set automatic roster targets, `all` makes a tier absorb the remaining Bots, and a comma-separated list pins named Bots to that tier while preserving disconnect failover.

## Build and test

Requires a Java 25 JDK. From the repository root:

```bash
./gradlew :sf-core:build
./gradlew :sf-behavior:build
./gradlew :sf-elytra:build
./gradlew :sf-swarm:build
./gradlew clean build
```

The build produces four independent plugin JARs:

```text
sf-core/build/libs/sf-core.jar
sf-behavior/build/libs/sf-behavior.jar
sf-elytra/build/libs/sf-elytra.jar
sf-swarm/build/libs/sf-swarm.jar
```

Install the four JARs in SoulFire's `minecraft/mods/` directory. The behavior and Elytra plugins declare `sf-core` as a Fabric dependency. `sf-swarm` declares both `sf-core` and `sf-behavior`; all companion APIs are `compileOnly` and are not bundled into dependent JARs. The Gradle test tasks run on JUnit 5.

The GitHub Actions workflow builds the pinned SoulFire 2.10.10 source into Maven Local, then runs the complete multi-project build and tests, verifies independent packaging, and uploads all four standalone plugin JARs.
