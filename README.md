# SoulFire Plugins

<p align="center">
  <strong>Modular automation for SoulFire Bots</strong><br>
  Per-Bot behavior · Elytra flight · N-tier formations · optional AI agent
</p>

<p align="center">
  <a href="https://github.com/HorocoMC/SF-Horoco-Core/actions/workflows/build.yml"><img src="https://github.com/HorocoMC/SF-Horoco-Core/actions/workflows/build.yml/badge.svg?branch=main" alt="Build status"></a>
  &nbsp;·&nbsp; <a href="LICENSE">AGPL-3.0-only</a>
  &nbsp;·&nbsp; Java 25
  &nbsp;·&nbsp; Minecraft host API 26.3
</p>

Five focused Gradle modules, packaged as independent Fabric/SoulFire plugins. Install only the companions you need; their JARs do not bundle dependencies.

**Explore:** [Modules](#modules) · [Quick start](#quick-start) · [Compatibility](#compatibility) · [Core services](#core-services) · [Behavior](#behavior-plugin) · [Elytra](#elytra-plugin) · [Swarm](#n-tier-swarm-plugin) · [AI agent](#ai-agent-plugin) · [Build](#build-and-test) · [License](#license)

## Modules

| Module | What it does | Install with |
| --- | --- | --- |
| 🧱 `sf-core` | Per-Bot contexts, lifecycle, command/event APIs, task queues, resource locks, inventory transactions, and math helpers | SoulFire |
| 🤖 `sf-behavior` | Follow, navigation, combat, guard, and survival automation | `sf-core` |
| 🪽 `sf-elytra` | Independent Elytra navigation, firework boosting, landing, and fall rescue | `sf-core` |
| 🐝 `sf-swarm` | N-tier Bot trees, parent assignment, collision-aware formations, and subtree commands | `sf-core` + `sf-behavior` |
| 🧠 `sf-ai-agent` | Provider-configurable AI requests and validated Bot, Elytra, and swarm actions | `sf-core`; other plugins are optional |

`sf-elytra` does not depend on `sf-behavior`. `sf-ai-agent` remains usable without any optional companion; unavailable actions are omitted from its prompt and rejected if requested. In a swarm, the configured commander is tier 0 and Bot tiers start at 1.

## Quick start

1. **Build** with a Java 25 JDK:
   ```bash
   ./gradlew clean build
   ```
2. **Install** the JARs you need from each module's `build/libs/` directory into SoulFire's `minecraft/mods/` directory.
3. **Include dependencies:** install `sf-core` with `sf-behavior` or `sf-elytra`; install both `sf-core` and `sf-behavior` with `sf-swarm`; `sf-ai-agent` requires only `sf-core` and uses any other installed plugins opportunistically.

The build creates five independent JARs: `sf-core.jar`, `sf-behavior.jar`, `sf-elytra.jar`, `sf-swarm.jar`, and `sf-ai-agent.jar`. GitHub Actions builds the pinned SoulFire source, runs the tests, and checks that each JAR remains independently packaged.

## Compatibility

| Component | Version |
| --- | --- |
| Java toolchain | 25 |
| SoulFire | 2.10.10 |
| Host Minecraft API | 26.3 |
| Fabric Loader | 0.19.5 |
| Fabric Loom | 1.19.7 |
| Bot server protocol | 1.20.1+ through SoulFire/ViaVersion |

> **Host vs. Bot version:** plugins compile against SoulFire's Minecraft 26.3 host API. Each Bot's remote server protocol is selected separately through SoulFire/ViaVersion. Inventory actions use the host API `MultiPlayerGameMode.handleContainerInput(..., ContainerInput, ...)`.

## Core services

Every Bot receives an isolated `BotContext`, tick-thread task queue, action-resource arbiter, and paced inventory transaction queue. Commands and API state changes are serialized onto that Bot's tick thread. Inventory transactions share a four-Bot-tick interval and emit at most one container click per tick.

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

Per-Bot controllers provide follow, goto, attack, guard, collision-box aiming, bounded rotation, stuck recovery, and ground/lava hazard checks. Survival automation manages shields, totems, and safe food use.

| Command | Purpose |
| --- | --- |
| `#follow <player> [stop-distance]` | Follow; default stop distance is 2.5 blocks |
| `#goto <x> <y> <z>` | Navigate to coordinates |
| `#attack <player>` | Attack a player target |
| `#guard <player> [radius]` | Guard; default radius is 6 blocks |
| `#stop` · `#status` | Stop behavior · show status |
| `#bconfig <setting> <on-or-off>` | Toggle `crit`, `totem`, or `eat` |
| `#bconfig lowhp <health>` | Set the low-health totem threshold (default 10) |
| `#bconfig return <health>` | Set the shield-return threshold (default 14) |

Auto-eat filters harmful food and restores the prior hotbar/inventory arrangement. The shield controller reacts to nearby threats and yields to eating and higher-priority survival actions.

## Elytra plugin

`sf-elytra` equips an eligible Elytra, remembers the displaced chest item, steers toward a coordinate or player, and restores equipment after landing. Coordinate flights use a final landing flare; configurable fall rescue can take priority during emergencies.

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

`sf-swarm` compiles a deterministic tree from tier configuration, online Bots, and validated parent overrides. Tiers accept target counts or named rosters. On disconnect, Bots are reassigned deterministically; valid overrides return when their parent reconnects. SQUARE, LINE, COLUMN, and WEDGE layouts reserve space for child subtrees. Followers use same-world parent positions, cached UUIDs, smoothed yaw, and a five-degree-per-tick rotation cap.

`SwarmAPI.snapshot()` retains the compact status view. `SwarmAPI.treeSnapshot()` exposes immutable commander, tier, parent, layout, validation-warning, and position data. Cross-Bot charge, reform, and stop requests run through each Bot's tick queue.

**Roster rules:** titles are one token; named rosters are comma-separated. A numeric `count` sets an automatic tier target, `all` assigns remaining Bots to that tier, and a name list pins Bots while retaining disconnect failover.

| Command | Purpose |
| --- | --- |
| `#swarm start <commander> [shape] [leaders]` | Start the compatible two-tier tree; defaults to `square` and 2 leaders |
| `#swarm tier <1..32> <title> <roster>` | Set a count, `all`, or comma-separated Bot names |
| `#swarm assign <bot> <parent>` | Set an override; use `auto` to clear it |
| `#swarm launch` | Resume the configured tree |
| `#swarm shape <shape>` | Choose square, line, column, or wedge (`formation` is an alias) |
| `#swarm attack <target> [subtree-root]` | Attack a subtree; commander defaults to the whole tree, other Bots to their own subtree |
| `#swarm charge <target> [subtree-root]` | Alias for `attack` |
| `#swarm reform [subtree-root]` | Stop subtree behavior and return it to formation |
| `#swarm status` · `#swarm stop` | Show the tree · stop formation and swarm-launched charges |

## AI agent plugin

`sf-ai-agent` uses Java 25 `HttpClient`, virtual threads, and Gson to talk to OpenAI-compatible chat-completion endpoints. Connections time out after 5 seconds; the fixed 15-second request deadline covers response headers and full body reading, with responses capped at 128 KiB. Closing the service terminates its request executor. It captures world/player state on the Bot tick thread (nearest 15 players), keeps up to six turns per Bot, parses JSON (including `<think>` blocks, fenced JSON, and surrounding prose), validates every proposed action, and dispatches companion actions through their safe APIs or Bot tick queues. At most two model requests run concurrently; duplicate sender/message chat triggers are globally suppressed for 2.5 seconds. Optional behavior, Elytra, and swarm APIs are late-bound, so any of those plugins may be absent.

| Command | Purpose |
| --- | --- |
| `#ai [--think] <question>` | Ask the AI agent for an answer or a validated action; `--think` enables reasoning for this request only |
| `#ai clear` | Clear that Bot's six-turn memory and history entries |
| `#aiconfig status` | Show provider settings; the API key is masked |
| `#aiconfig preset <openai|openrouter|groq|ollama|zhipu>` | Select an OpenAI-compatible provider preset; Zhipu uses `https://open.bigmodel.cn/api/paas/v4/chat/completions` and `glm-4.7-flash` |
| `#aiconfig <provider|endpoint|model|key|temperature> <value>` · `timeout 15` | Configure the provider; response timeout is fixed at 15 seconds |
| `#aiconfig zhipu-thinking-disabled <on|off>` | Toggle Zhipu's explicit `thinking: {"type":"disabled"}` request option (on by default for `bigmodel.cn`) |
| `#aiconfig <chat|whitelist|wakeword|cooldown> <value>` | Configure opt-in game-chat triggering |

The Zhipu preset uses `https://open.bigmodel.cn/api/paas/v4/chat/completions`, model `glm-4.7-flash`, temperature `0.1`, and `max_tokens: 1024`; thinking is disabled by default. `#ai --think <question>` (or `AiAgentAPI.askAsync(context, prompt, true)`) opts into thinking for one request without changing the saved default. If a provider rejects `response_format` or `thinking`, the client retries once without those optional fields. The public API exposes a masked config snapshot and up to 30 recent executions, including provider reasoning.

Configuration is persisted in `config/sf-ai-agent.json`. The file contains the configured API key in plaintext so the agent can authenticate after restart; restrict access to it. `#aiconfig status` and the public API snapshot reveal only the first and last four key characters (short keys are fully masked).

Game-chat triggering is **off by default**. To opt in, add explicit player names with `#aiconfig whitelist Alice,Bob`, set a wake word with `#aiconfig wakeword @ai`, choose a cooldown, then run `#aiconfig chat on`. Triggers also require a recognized sender format, reject the Bot's own messages, and enforce the cooldown. `#ai` and `#aiconfig` commands are limited to trusted console/internal sources; the separate chat-trigger path is whitelist-gated.

## Build and test

Requires a Java 25 JDK. Build and test all modules with:

```bash
./gradlew clean build
```

Run a single module's tests and build, for example:

```bash
./gradlew :sf-core:test :sf-core:build
./gradlew :sf-swarm:test :sf-swarm:build
```

## License

Project source is licensed under the **GNU Affero General Public License v3.0 only** (`AGPL-3.0-only`); see [LICENSE](LICENSE). The vendored Gradle wrapper retains its Apache-2.0 license, and third-party dependencies remain under their respective licenses.
