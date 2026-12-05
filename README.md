# Companion Mod (Minecraft 26.1.2 / 26.2 / 26.3)

A voice-controlled, player-like companion for **Fabric** and **NeoForge** across **Minecraft 26.1.2, 26.2, and 26.3** (Java 25, single universal JAR or per-loader builds). Summon your companion at a shrine, talk to it with push-to-talk (local Ollama), order it through a rebindable ARK-style radial wheel, dress it in any Minecraft player's skin, and let it fight, swim, mine, farm, craft, smelt, build blueprints, and tend to chores even when you step away.

## Features

### Talking to it & situational subtitles
- **Hold `V`** to talk (push-to-talk). Release to send the recording to your local Ollama.
- The model hears the audio, answers in character, and picks a canonical action (spoken synonyms still work seamlessly).
- Replies and idle/situational remarks appear as **AAA floating subtitles above the companion's head** (per-word animation bubbles synced to clients, per-entity animation clocks — zero chat spam).
- The **name tag only shows while your crosshair is on the companion**.
- Chat history (12 turns), live world context (including hunger/drive/autonomy state), and long-term memory are included in the prompt.

### Player-like body, hunger, movement, and combat
- **World actions via hidden `FakePlayer` (`PlayerActor`):** Block breaking, placement, crop farming, sapling replanting, torch lighting, door/fence-gate toggling, and blueprint construction go through real player permissions (`canModify`, world border, spawn/claim checks), player reach (`4.5` blocks / `3.5` entity combat reach), tool break speeds, attack cooldowns, and exhaustion.
- **Hunger & eating:** Uses vanilla `FoodData` hunger/saturation/exhaustion, natural regeneration, and starvation rules (respecting `NATURAL_HEALTH_REGENERATION` and `Difficulty`). Carries food and eats automatically or on `heal` when injured/hungry.
- **Locomotion, swimming, and obstacles:** Navigates through fence gates, climbs/descends ladders and vines, avoids fire/lava/hazardous drops (`3`-block safe fall limit), sprints and sprint-jumps when fed, **swims smoothly with horizontal thrust and resurfaces on low air**, and exits steep or walled banks cleanly. Automatically pillar/bridge/breaches short obstacles when following or mining.
- **Smart group combat:** Retargets the closest active threat, respects ranged vs. melee spacing, kiting, and creeper fuse retreats while weaving swings on cooldown.
- **Teleportation:** Explicit `Come` orders and automatic cross-dimension / `> 64`-block `10 s` stuck catch-ups teleport cleanly to safe dry ground; plan-internal `come` steps walk when `< 48` blocks.

### Companion 41-slot player inventory
- Full **41-slot vanilla player layout**: `0..8` hotbar (`9`), `9..35` main storage (`27`), `36..39` armor (`4`, auto-worn), and `40` offhand (`1`, shield/torch).
- Legacy `26`-slot and `35`-slot entity saves migrate losslessly into the `41`-slot layout on load.
- Open with the **Inventory** radial action or `/companion do inventory` (owner-only within `8` blocks).

### Server-side Brain & Idle Life
- Driven server-side by `CompanionBrain` priority arbitration:
  `DOWNED -> SURVIVAL -> PROTECT -> ACTIVE_ORDER -> IDLE_LIFE -> STANDBY`.
- **Autonomy OFF + Stay (owner online):** holds position in `STANDBY`, gently looking around with zero idle chores or roaming.
- **Autonomy ON + Stay (or owner offline on Stay):** lives autonomously within the **12-block stay leash** — sorting chests/barrels and its main bag, smelting whitelisted ores/raw food, lighting dark covered floors, sleeping in nearby free beds at night, harvesting mature crops, collecting loose drops, and strolling/returning home. Emits throttled floating subtitles (smelting, sorting, sunrise, thunder, returning owner welcome-back).

### Downed / revive & shrine
- Any lethal hit (even non-bypass damage) **knocks the companion down** into the crawl pose with a `60 s` bleed-out timer (mobs drop target).
- **Hold right-click** (Use Item / Interact) on the companion for **3 seconds** (owner within `7` blocks) to revive it; the countdown pauses while you hold. (`/companion revive` also works as an OP/testing helper.)
- If bleed-out finishes (`60 s`), items drop safely and the shrine lets you re-summon. `/kill` and void damage still bypass directly.

### Multiplayer & persistent offline chunks
- **1 companion per player** enforced server-side (`CompanionRegistry` + tick audit).
- Non-owners cannot issue commands, open inventory, unleash/lead, rename/reskin, preview blueprints, or revive (`"This companion belongs to someone else."` overlay throttled on interact).
- PvP OFF, same-team allies, and **offline owner** protect the companion against player griefing while still permitting mob/environment hazards and `/kill`.
- **Persisted offline chunk loading:** Uses custom ref-counted chunk tickets (`ModContent.COMPANION_TICKET`, radius `2`) toggled via `Load Chunks` (default ON) or `/companion do chunks`. Kept active across owner logouts so autonomous idle chores continue offline; released cleanly on permanent removal or dimension change.

### Personalization, Skin Library & Female Gender Mod
- **Radial → More → Personalize** sets name, backstory, personality, and traits.
- **Skin Library** resolves any Minecraft player skin via `PlayerSkinRenderCache` (or `"owner"` for your own skin) with automatic Slim/Classic detection or manual override.
- Optional **Female Gender Mod (`female_gender_mod`)** support renders Wildfire's chest & breast-armor layers without hard dependencies.

### Canonical Voice & Command Verbs
40 canonical `CompanionCommand` verbs (with all natural-language synonyms preserved in `CompanionCommand.parse`):
- **Movement:** `follow`, `stay`, `sit`, `stand`, `come`, `stop`, `continue`, `patrol`, `wander`, `retreat`, `surface`
- **Combat:** `attack`, `guard`, `defensive`, `passive`
- **Work & Survival:** `seek_block` (any vanilla/modded block id; aliases `mine`/`dig`/`find`/`seek`/`search`), `pickup` (`loot`/`take`), `drop` (`give`), `inventory`, `build`, `farm`, `plant`, `fish`, `craft`, `smelt` (`cook`), `equip`, `heal`, `sleep`, `wake`
- **Identity & Toggles:** `set_name`, `set_skin`, `feminine`, `masculine`, `remember`, `forget`, `revive`, `plan`, `chunks`, `autonomy`, `none`

### Connecting a smarter AI model
Settings (`O`) → **AI**:
- `host` — Ollama server (default `http://127.0.0.1:11434`).
- `chatModel` — Audio-native model (e.g. `lfm3-audio`) or text LLM + `sttModel` (Whisper / OpenAI-compatible `/v1/audio/transcriptions`).
- `speechModel` / `speechVoice` / `speechVolume` — Spoken replies via `/v1/audio/speech` (OpenAL 3D positional source at companion's head, falling back to Java Sound `outputDevice`).

## Keys & Controls

All keys are rebindable in Minecraft's **Controls** menu and work across GLFW (`26.1.2` / `26.2`) and SDL (`26.3`):

| Default Key | Action |
| --- | --- |
| `V` | Hold to talk (push-to-talk; ignored while a screen is open) |
| `R` | Radial command wheel (hold & release or click; `1-9` quick select; right-click / Backspace back) |
| `O` | Companion settings |

## Commands

```
/companion shrine                 place a shrine at your feet
/companion summon                 summon or recall your companion
/companion do <action> [target]   issue any canonical command or alias (e.g. /companion do seek_block diamond_ore)
/companion inventory              open your companion's 41-slot bag
/companion skin <playerName>      wear that player's skin (or "owner")
/companion feminine <true|false>  toggle the feminine chest layer
/companion name <name>            rename the companion
/companion find <block>           go mine that block
/companion revive                 revive your downed companion (OP / testing)
/cbuild rotate|mirror|up|down|place|cancel|stop|resume|info   manage blueprint builds
```

## Build

Requires **Java 25**. Supported targets: **Minecraft `26.1.2`, `26.2`, and `26.3`** (Fabric + NeoForge).

```bash
./gradlew :fabric:build :neoforge:build universalJar --console=plain
```

Outputs:
- `fabric/build/libs/companionmod-0.1.1.jar` (Fabric 26.1.2–26.3)
- `neoforge/build/libs/companionmod-0.1.1.jar` (NeoForge 26.1.2–26.3)
- `build/libs/companionmod-0.1.1-universal.jar` (Combined single universal JAR for both loaders across `26.1.2`, `26.2`, and `26.3`)
