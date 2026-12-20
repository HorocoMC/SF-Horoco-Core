# SoulFire Plugins

<p align="center">
  <a href="https://github.com/HorocoMC/SF-Horoco-Core/releases/latest"><img src="docs/assets/soulfire-plugins-banner.svg" alt="SoulFire Plugins — modular automation for SoulFire Bots" width="100%"></a>
</p>

<p align="center">
  <a href="https://github.com/HorocoMC/SF-Horoco-Core/releases/latest"><img src="https://img.shields.io/badge/Download-Latest-19201a?style=for-the-badge&amp;logo=github&amp;logoColor=white" alt="Download latest release"></a>
  <a href="https://github.com/HorocoMC/SF-Horoco-Core/actions"><img src="https://img.shields.io/github/actions/workflow/status/HorocoMC/SF-Horoco-Core/build.yml?branch=main&amp;label=Build&amp;style=for-the-badge&amp;colorA=19201a&amp;colorB=298046" alt="Build status"></a>
  <a href="https://github.com/HorocoMC/SF-Horoco-Core/releases/latest"><img src="https://img.shields.io/github/v/release/HorocoMC/SF-Horoco-Core?display_name=tag&amp;style=for-the-badge&amp;colorA=19201a&amp;colorB=298046" alt="Latest release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-AGPL--3.0--only-19201a?style=for-the-badge" alt="AGPL-3.0-only license"></a>
  <img src="https://img.shields.io/badge/Java-25-19201a?style=for-the-badge&amp;logo=openjdk&amp;logoColor=white" alt="Java 25">
</p>

<p align="center">
  <strong>Composable, tick-safe automation for SoulFire.</strong><br>
  Five independent plugins. Install only the capabilities you need.
</p>

<p align="center">
  <a href="#-quick-install">Install guide</a>
  &nbsp;·&nbsp; <a href="#-compatibility">Compatibility</a>
  &nbsp;·&nbsp; <a href="#-architecture">Architecture</a>
  &nbsp;·&nbsp; <a href="#-command-reference">Commands</a>
  &nbsp;·&nbsp; <a href="#-troubleshooting">Troubleshooting</a>
  &nbsp;·&nbsp; <a href="#-build-from-source">Build from source</a>
</p>

## ✨ Highlights

- **Composable:** install only the plugins you use; optional AI integrations stay optional.
- **Tick-safe:** per-Bot task queues serialize world mutations onto the correct thread.
- **Resource-aware:** prioritized leases coordinate combat, movement, flight, and survival actions.
- **Actionable:** install from the latest release, then use the command tables below as a quick reference.

## 📥 Quick install

1. Download `sf-core.jar` and the plugin JARs you want from the [latest release](https://github.com/HorocoMC/SF-Horoco-Core/releases/latest).
2. Copy them into SoulFire's `minecraft/mods/` directory.
3. Start SoulFire with the compatible versions listed under [Compatibility](#-compatibility).

| Plugin | What it adds | Required plugins | Latest JAR |
| --- | --- | --- | --- |
| `sf-core` | Per-Bot contexts, lifecycle, commands, events, task queues, resource locks, and inventory helpers | SoulFire host | [Download](https://github.com/HorocoMC/SF-Horoco-Core/releases/latest/download/sf-core.jar) |
| `sf-behavior` | Follow, navigation, combat, guard, and survival automation | `sf-core` | [Download](https://github.com/HorocoMC/SF-Horoco-Core/releases/latest/download/sf-behavior.jar) |
| `sf-elytra` | Elytra flight, landing, firework boosting, and fall rescue | `sf-core` | [Download](https://github.com/HorocoMC/SF-Horoco-Core/releases/latest/download/sf-elytra.jar) |
| `sf-swarm` | N-tier Bot trees, parent assignment, formations, and subtree commands | `sf-core` + `sf-behavior` | [Download](https://github.com/HorocoMC/SF-Horoco-Core/releases/latest/download/sf-swarm.jar) |
| `sf-ai-agent` | OpenAI-compatible chat and validated Bot actions | `sf-core`; other plugins are optional | [Download](https://github.com/HorocoMC/SF-Horoco-Core/releases/latest/download/sf-ai-agent.jar) |
| `sf-extension` | PvP/PvE assist: target selection with automatic Bot whitelisting, auto armor, and auto weapon | `sf-core` | [Download](https://github.com/HorocoMC/SF-Horoco-Core/releases/latest/download/sf-extension.jar) |

> **Keep plugin JARs on the same release.** Each module is packaged independently; companion JARs do not bundle one another. `sf-elytra` does not require `sf-behavior`. The AI agent can run without optional companions; their actions are only offered when the corresponding plugin is available.

## 🧭 Architecture

```mermaid
flowchart LR
    host["SoulFire host"] --> core["sf-core"]
    core --> behavior["sf-behavior"]
    core --> elytra["sf-elytra"]
    core --> swarm["sf-swarm"]
    behavior --> swarm
    core --> agent["sf-ai-agent"]
    core --> extension["sf-extension"]
    behavior -. optional runtime API .-> agent
    elytra -. optional runtime API .-> agent
    swarm -. optional runtime API .-> agent
```

The configured swarm commander is tier 0; Bot tiers begin at 1. Dashed arrows show optional AI integrations, not installation requirements.

## 🧩 Compatibility

| Component | Version |
| --- | --- |
| Java runtime and build toolchain | 25 |
| SoulFire | 2.10.10+ |
| Host Minecraft API | 26.3 |
| Fabric Loader | 0.19.5+ |
| Fabric Loom | 1.19.7 (build only) |
| Remote Bot server protocol | 1.20.1+ through SoulFire/ViaVersion |

> **Host vs. Bot version:** These plugins compile against SoulFire's Minecraft 26.3 host API. Each Bot's remote server protocol is selected separately by SoulFire/ViaVersion. Inventory actions use the host API `MultiPlayerGameMode.handleContainerInput(..., ContainerInput, ...)`.

## ⚙️ Runtime model

The shared `sf-core` runtime keeps automation isolated and predictable for each Bot:

- Commands and API state changes are serialized onto that Bot's tick thread.
- Each Bot has its own task queue and renewable resource leases; higher-priority work can preempt lower-priority work.
- Inventory transactions are paced across Bots: at most one container click per tick, with a shared four-Bot-tick interval.

| Resource priority | Value | Typical use |
| --- | ---: | --- |
| `CRITICAL_SURVIVAL` | 100 | Emergency survival actions |
| `ELYTRA_FLIGHT` | 80 | Flight control |
| `EAT_FOOD` | 60 | Eating and inventory changes |
| `SHIELD_BLOCK` | 40 | Shield use |
| `SWARM_FORMATION` | 30 | Formation movement and rotation |
| `COMBAT_FOLLOW` | 20 | Behavior movement |

## 📖 Command reference

### Behavior — `sf-behavior`

Per-Bot controllers provide follow, goto, attack, guard, collision-box aiming, bounded rotation, stuck recovery, and ground/lava hazard checks. Survival automation manages shields, totems, and safe food use.

| Command | Purpose |
| --- | --- |
| `#follow <player> [stop-distance]` | Follow; default stop distance is 2.5 blocks |
| `#goto <x> <y> <z>` | Navigate to coordinates |
| `#attack <player>` | Attack a player target |
| `#guard <player> [radius]` | Guard; default radius is 6 blocks |
| `#stop` | Stop behavior |
| `#status` | Show behavior status |
| `#bconfig <setting> <on-or-off>` | Toggle `crit`, `totem`, or `eat` |
| `#bconfig lowhp <health>` | Set the low-health totem threshold (default 10) |
| `#bconfig return <health>` | Set the shield-return threshold (default 14) |

Auto-eat filters harmful food and restores the previous hotbar/inventory arrangement. The shield controller reacts to nearby threats and yields to eating and higher-priority survival actions.

### Elytra — `sf-elytra`

The plugin equips an eligible Elytra, remembers the displaced chest item, steers toward a coordinate or player, and restores equipment after landing. Coordinate flights use a final landing flare; configurable fall rescue can take priority during emergencies.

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

### Swarm — `sf-swarm`

The swarm plugin compiles a deterministic Bot tree from tier settings, online Bots, and validated parent overrides. Tiers accept target counts or named rosters. On disconnect, Bots are reassigned deterministically; valid overrides return when their parent reconnects. `SQUARE`, `LINE`, `COLUMN`, and `WEDGE` layouts reserve space for child subtrees. Followers use same-world parent positions, cached UUIDs, smoothed yaw, and a five-degree-per-tick rotation cap.

`SwarmAPI.snapshot()` provides a compact status view. `SwarmAPI.treeSnapshot()` exposes immutable commander, tier, parent, layout, validation-warning, and position data. Cross-Bot charge, reform, and stop requests run through each Bot's tick queue.

**Roster rules:** titles are one token; named rosters are comma-separated. A numeric `count` sets an automatic tier target, `all` assigns remaining Bots to that tier, and a name list pins Bots while retaining disconnect failover.

| Command | Purpose |
| --- | --- |
| `#swarm start <commander> [shape] [leaders]` | Start the compatible two-tier tree; defaults to `square` and 2 leaders |
| `#swarm tier <1..32> <title> <roster>` | Set a count, `all`, or comma-separated Bot names |
| `#swarm assign <bot> <parent>` | Set an override; use `auto` to clear it |
| `#swarm launch` | Resume the configured tree |
| `#swarm shape <shape>` | Choose square, line, column, or wedge (`formation` is an alias) |
| `#swarm attack <target> [subtree-root]` | Attack a subtree; the commander defaults to the whole tree, other Bots to their own subtree |
| `#swarm charge <target> [subtree-root]` | Alias for `attack` |
| `#swarm reform [subtree-root]` | Stop subtree behavior and return it to formation |
| `#swarm status` | Show the tree |
| `#swarm stop` | Stop formation and swarm-launched charges |

### ⚔️ PvP/PvE assist — `sf-extension`

Per-Bot PvP/PvE assistance for authorized private sandboxes. Hostile `Enemy` mobs are always eligible; targeting other players is opt-in with `pvp on`, and every SoulFire-managed Bot is automatically whitelisted, so a swarm never attacks its own members. The aura turns through the shared `ROTATION` lease, attacks through `BotAttackSupport` under a `MAIN_HAND_ACTION` lease, and only approaches when it owns `MOVEMENT`. Armor upgrades are paced through the shared inventory limiter and re-check the inventory menu state id before every click; weapon selection only reorders hotbar slots.

| Command | Purpose |
| --- | --- |
| `#extension aura [on\|off\|toggle]` | Toggle hostile-mob target assist |
| `#extension pvp [on\|off\|toggle]` | Opt into player targeting; managed Bots stay whitelisted |
| `#extension whitelist` | List the automatically whitelisted SoulFire Bots |
| `#extension armor [on\|off\|toggle]` | Toggle automatic armor equipping |
| `#extension weapon [on\|off\|toggle]` | Toggle automatic best-weapon selection |
| `#extension approach [on\|off\|toggle]` | Chase targets that are out of reach |
| `#extension range <2.0-6.0>` | Set the aura target radius (default 4.5) |
| `#extension status` | Show this Bot's assist state |
| `#extension stop` | Disable all assist features and release aura leases |

### 🤖 AI agent — `sf-ai-agent`

The AI agent uses Java 25 `HttpClient`, virtual threads, and Gson with OpenAI-compatible chat-completion endpoints. Actions are parsed, validated, and dispatched through companion APIs or the Bot tick queue; unavailable companions are late-bound and remain optional.

| Guardrail | Behavior |
| --- | --- |
| Connection timeout | 5 seconds |
| Full request deadline | 15 seconds, including response body reading |
| Response size limit | 128 KiB |
| Model concurrency | At most 2 requests at once |
| Per-Bot conversation | Up to 6 turns; context captured on the Bot tick thread (nearest 15 players) |
| Chat deduplication | Same sender/message suppressed globally for 2.5 seconds |

The response parser accepts JSON surrounded by prose, fenced JSON, or `<think>` blocks. If a provider rejects optional `response_format` or `thinking` fields, the client retries once without them.

| Command | Purpose |
| --- | --- |
| `#ai [--think] <question>` | Ask a question or request a validated action; `--think` enables reasoning for this request only |
| `#ai clear` | Clear this Bot's six-turn memory and history entries |
| `#aiconfig status` | Show provider settings; the API key is masked |
| `#aiconfig preset <openai|openrouter|groq|ollama|zhipu>` | Select a provider preset |
| `#aiconfig <provider|endpoint|model|key|temperature> <value>` | Configure the provider |
| `#aiconfig timeout 15` | Show/set the fixed 15-second request deadline |
| `#aiconfig zhipu-thinking-disabled <on|off>` | Toggle Zhipu's explicit `thinking: {"type":"disabled"}` option; enabled by default for `bigmodel.cn` |
| `#aiconfig <chat|whitelist|wakeword|cooldown> <value>` | Configure opt-in game-chat triggering |

**Provider setup:** Run `#aiconfig preset <provider>`, set the model and API key with `#aiconfig model <model>` and `#aiconfig key <key>`, then confirm the masked settings with `#aiconfig status`. The Zhipu preset uses `https://open.bigmodel.cn/api/paas/v4/chat/completions`, model `glm-4.7-flash`, temperature `0.1`, `max_tokens: 1024`, and disables thinking by default. `#ai --think <question>` (or `AiAgentAPI.askAsync(context, prompt, true)`) opts into reasoning for one request without changing the saved default.

> [!WARNING]
> `config/sf-ai-agent.json` stores the configured API key in **plaintext** so it survives restarts. Restrict access to this file and do not commit it. `#aiconfig status` and the public config snapshot mask the key (short keys are fully masked).

Game-chat triggering is **off by default**. To enable it, add explicit player names with `#aiconfig whitelist Alice,Bob`, set a wake word with `#aiconfig wakeword @ai`, and run `#aiconfig chat on`. Configure a cooldown if desired. Triggers also require a recognized sender format, reject the Bot's own messages, and enforce the cooldown. Direct `#ai` and `#aiconfig` commands are limited to trusted console/internal sources; the separate chat-trigger path is whitelist-gated.

## 🩺 Troubleshooting

- **A plugin does not load:** check the required-plugin column in [Quick install](#-quick-install), Java/Fabric versions, and that all installed plugin JARs come from the same release.
- **A server-version mismatch is confusing:** Minecraft 26.3 is the SoulFire host API version; the Bot's remote server protocol is handled separately by SoulFire/ViaVersion.
- **AI chat does not respond:** game-chat triggers are opt-in. Verify the whitelist, wake word, and `#aiconfig chat on`; for direct commands, use a trusted console/internal source.
- **An AI provider request fails:** use `#aiconfig status` to check the endpoint/model configuration. Requests have a fixed 15-second deadline; the API key is stored locally in the config file.

## 🛠️ Build from source

Requires a Java 25 JDK. Build and test all six modules with:

```bash
./gradlew clean build
```

Run focused tests while developing:

```bash
./gradlew :sf-core:test
./gradlew :sf-swarm:test
```

The six installable JARs are written to each module's `build/libs/` directory. GitHub Actions builds the pinned SoulFire source, runs the test suite, and verifies each plugin JAR's metadata and independent packaging.

## ⚖️ License

Project source is licensed under the **GNU Affero General Public License v3.0 only** (`AGPL-3.0-only`); see [LICENSE](LICENSE). The Gradle wrapper retains its Apache-2.0 license, and third-party dependencies remain under their respective licenses.
