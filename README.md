# SoulFire Plugins

A Java 25 Fabric/SoulFire plugin suite built as four independent Gradle modules. Install only the modules you need; companion JARs do not bundle their dependencies.

## Modules

| Module | Purpose | Runtime dependency |
| --- | --- | --- |
| `sf-core` | Per-Bot contexts, lifecycle, command/event APIs, task queues, resource locks, inventory transactions, and math helpers | SoulFire |
| `sf-behavior` | Follow, navigation, combat, guard, and survival automation | `sf-core` |
| `sf-elytra` | Independent Elytra navigation, firework boosting, landing, and fall rescue | `sf-core` |
| `sf-swarm` | N-tier Bot trees, parent assignment, collision-aware formations, and subtree commands | `sf-core`, `sf-behavior` |

`sf-elytra` does not depend on `sf-behavior`. The swarm's commander is tier 0; configured Bot tiers start at 1.

## Compatibility

| Component | Version |
| --- | --- |
| Java toolchain | 25 |
| SoulFire | 2.10.10 |
| Host Minecraft API | 26.3 |
| Fabric Loader | 0.19.5 |
| Fabric Loom | 1.19.7 |
| Bot server protocol | 1.20.1+ through SoulFire/ViaVersion |

The Minecraft version in the table is the **SoulFire host API** used to compile these plugins. It is separate from the remote protocol selected for each Bot. Inventory operations use the host's `MultiPlayerGameMode.handleContainerInput(..., ContainerInput, ...)` API.

## Quick start

1. Build with a Java 25 JDK:
   ```bash
   ./gradlew clean build
   ```
2. Copy the JARs you need from the module `build/libs/` directories into SoulFire's `minecraft/mods/` directory.
3. Install dependencies alongside each companion: `sf-core` for `sf-behavior` and `sf-elytra`; both `sf-core` and `sf-behavior` for `sf-swarm`.

The build produces `sf-core.jar`, `sf-behavior.jar`, `sf-elytra.jar`, and `sf-swarm.jar`. GitHub Actions builds the pinned SoulFire source, runs the tests, and verifies that these JARs remain independently packaged.

## Core services

Each Bot has its own `BotContext`, task queue, action-resource arbiter, and paced inventory transaction queue. Commands and API state changes are serialized onto the Bot tick thread. Inventory transactions share a four-Bot-tick click interval and perform at most one container click per tick.

Resource leases are per Bot and expire unless renewed. Higher-priority actions can preempt lower-priority ones:

| Priority | Value | Typical use |
| --- | ---: | --- |
| `CRITICAL_SURVIVAL` | 100 | Emergency survival actions |
| `ELYTRA_FLIGHT` | 80 | Flight control |
| `EAT_FOOD` | 60 | Eating and inventory changes |
| `SHIELD_BLOCK` | 40 | Shield use |
| `SWARM_FORMATION` | 30 | Formation movement and rotation |
| `COMBAT_FOLLOW` | 20 | Behavior movement |

## Behavior plugin

The per-Bot behavior controller provides follow, goto, attack, guard, collision-box aiming, bounded rotation, stuck recovery, and ground/lava hazard checks. Survival automation manages shields, totems, and safe food use.

| Command | Purpose |
| --- | --- |
| `#follow <player> [stop-distance]` | Follow a player; default stop distance is 2.5 blocks |
| `#goto <x> <y> <z>` | Navigate to coordinates |
| `#attack <player>` | Attack a player target |
| `#guard <player> [radius]` | Guard a player; default radius is 6 blocks |
| `#stop` / `#status` | Stop the active behavior / show status |
| `#bconfig <setting> <on-or-off>` | Toggle `crit`, `totem`, or `eat` options |
| `#bconfig lowhp <health>` | Set the low-health totem threshold (default 10) |
| `#bconfig return <health>` | Set the shield-return health threshold (default 14) |

Auto-eat filters harmful food and restores the prior hotbar/inventory arrangement. The shield controller reacts to nearby threats and yields to eating and higher-priority survival actions.

## Elytra plugin

`sf-elytra` equips an eligible Elytra, remembers the displaced chest item, steers toward a coordinate or player, and restores equipment after landing. Coordinate flights use a final landing flare; configurable fall rescue can take priority for emergency recovery.

| Command | Purpose |
| --- | --- |
| `#flyto <x> <y> <z>` | Fly to coordinates |
| `#flyfollow <player> [stop-distance]` | Follow a player by Elytra |
| `#flystop` | Stop flight and restore equipment when safe |
| `#elytraconfig` | Show flight settings |
| `#elytraconfig rockets <on-or-off>` | Toggle firework boosting |
| `#elytraconfig cooldown <5..200>` | Set rocket cooldown |
| `#elytraconfig durability <1..432>` | Set minimum Elytra durability |
| `#elytraconfig distance <2..64>` | Set obstacle-lookahead distance |
| `#elytraconfig rescue <altitude> <fall-distance>` | Configure fall rescue |

## N-tier swarm plugin

`sf-swarm` compiles a deterministic tree from tier configuration, online Bots, and validated parent overrides. Tiers support target counts or named rosters; disconnected Bots are reassigned deterministically, while valid overrides are restored when their parent returns. SQUARE, LINE, COLUMN, and WEDGE formations account for child-subtree width. Followers use same-world parent positions, cached UUIDs, smoothed yaw, and a five-degree-per-tick rotation cap.

`SwarmAPI.snapshot()` retains the compact status view. `SwarmAPI.treeSnapshot()` provides immutable commander, tier, parent, layout, validation-warning, and position data. Cross-Bot charge, reform, and stop requests run through each Bot's tick queue.

Titles are single tokens; named rosters are comma-separated. `count` configures an automatic tier target, `all` assigns all remaining Bots to that tier, and a roster pins named Bots while retaining disconnect failover.

| Command | Purpose |
| --- | --- |
| `#swarm start <commander> [shape] [leaders]` | Start a compatible two-tier tree; defaults to `square` and 2 leaders |
| `#swarm tier <1..32> <title> <roster>` | Set a target count, `all`, or comma-separated Bot names |
| `#swarm assign <bot> <parent>` | Set a parent override; use `auto` to clear it |
| `#swarm launch` | Resume the configured tree |
| `#swarm shape <shape>` | Choose square, line, column, or wedge (`formation` is an alias) |
| `#swarm attack <target> [subtree-root]` / `#swarm charge ...` | Charge a subtree; the commander defaults to the whole tree, other Bots to their own subtree |
| `#swarm reform [subtree-root]` | Stop behavior for a subtree and return it to formation |
| `#swarm status` / `#swarm stop` | Show the tree / stop formation and swarm-launched charges |

## Build and test

Requires a Java 25 JDK. Run all tests and package all modules with:

```bash
./gradlew clean build
```

Build or test one module with, for example:

```bash
./gradlew :sf-core:test :sf-core:build
./gradlew :sf-swarm:test :sf-swarm:build
```

## License

Project source is licensed under the **GNU Affero General Public License v3.0 only** (`AGPL-3.0-only`); see [LICENSE](LICENSE). The vendored Gradle wrapper retains its Apache-2.0 license, and third-party dependencies remain under their respective licenses.
