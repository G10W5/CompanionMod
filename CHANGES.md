# companionmod Changelog & Architecture Notes — MC 26.1.2 / 26.2 / 26.3 (Fabric + NeoForge)

## Player-Like Companion Rework (Phases 1–7) + Universal `26.1.2` / `26.2` / `26.3` Build

### Universal Multi-Version Support (`26.1.2`, `26.2`, `26.3`)
- Added runtime compatibility layers [`McCompat`](common/src/main/java/com/example/companionmod/compat/McCompat.java) (server/common-safe) and [`ClientCompat`](common/src/main/java/com/example/companionmod/client/ClientCompat.java) (client-only) so a **single compiled binary** runs across **26.1.2**, **26.2**, and **26.3** on both Fabric (`>=26.1.2 <26.4`) and NeoForge (`[26.1.2,26.4)`):
  - Screens: `Minecraft.screen` / `setScreen` (`26.1.2`) and `Minecraft.gui.screen()` / `setScreen()` (`26.2` / `26.3`).
  - Input: removed direct `org.lwjgl.glfw.GLFW` and `InputConstants.Type.KEYSYM` compile-time bindings; mouse and key codes reflect vanilla `InputConstants` at runtime (working across GLFW `26.1.2`/`26.2` and SDL `26.3`).
  - Pose rotation: `PoseStack.mulPose(Quaternionfc)` (`26.1.2`/`26.2`) and `PoseStack.rotate(Quaternionfc)` (`26.3`).
  - Entity/block/fuel/sound APIs: `LivingEntity.swing` (`2-arg` vs `3-arg SwingAnimation` on `26.3`), `updateSwingTime()` (no-op on `26.3`), `startSleeping` (`void` vs `boolean`), `ServerLevel.fuelValues()` vs `DataComponents.COOKING_FUEL` (`26.3`), `BedBlock` scan replacing removed `BedBlockEntity`, `McCompat.SAPLINGS_TAG` + `McCompat.itemOr(...)`, explicit RGB `Style.withColor(int)` replacing `ChatFormatting`, `CompanionShrineBlock` inheriting `Block.codec()`, and `PcmStreamSound` implementing both `resolve` and `getOrResolve`.
- Dropped unused `dev.architectury:architectury` dependency from `common/build.gradle` and redundant `include project(":common")` from `fabric/build.gradle`.
- Added `:universalJar` packaging (`build/libs/companionmod-0.1.1-universal.jar`) alongside loader-specific shadowed JARs.

### Phase 1: Player Body & 41-Slot Inventory
- Added [`PlayerActor`](common/src/main/java/com/example/companionmod/entity/actor/PlayerActor.java) + [`FakePlayerBridge`](common/src/main/java/com/example/companionmod/entity/actor/FakePlayerBridge.java) backed by Fabric `FakePlayer` and NeoForge `FakePlayerFactory`. All world edits now obey player reach, tool speed, attack cooldown, and claim/spawn permissions (zero direct `setBlock` outside `PlayerActor` and `ShrinePlacer`).
- Upgraded entity storage from legacy 35/26-slot bags to a **41-slot player layout** (`0..8` hotbar, `9..35` main, `36..39` armor, `40` offhand) with lossless migration via [`CompanionInventoryMigration`](common/src/main/java/com/example/companionmod/entity/CompanionInventoryMigration.java).
- Added player-parity [`HungerRules`](common/src/main/java/com/example/companionmod/entity/HungerRules.java) (`FoodData` hunger/saturation/exhaustion, eating animation, vanilla regen & starvation).

### Phase 2: Human-Like Locomotion, Obstacles & Look Arbitration
- Upgraded ground pathfinding ([`CompanionNodeEvaluator`](common/src/main/java/com/example/companionmod/entity/movement/CompanionNodeEvaluator.java), [`CompanionNavigation`](common/src/main/java/com/example/companionmod/entity/movement/CompanionNavigation.java)) for fence gates, ladders/vines, fire/lava hazard avoidance, and 3-block safe drops.
- Added [`CompanionLocomotion`](common/src/main/java/com/example/companionmod/entity/movement/CompanionLocomotion.java), [`ObstacleSkills`](common/src/main/java/com/example/companionmod/entity/movement/ObstacleSkills.java), [`CompanionDoorAndGateGoal`](common/src/main/java/com/example/companionmod/entity/ai/CompanionDoorAndGateGoal.java), and priority-arbitrated [`CompanionLookController`](common/src/main/java/com/example/companionmod/entity/movement/CompanionLookController.java).

### Phase 3: Composable Skill Library
- Extracted skills under `entity/skill/` (`BlockBreaker`, `MineSkill`, `DigShaftSkill`, `PillarSkill`, `BridgeSkill`, `FarmSkill`, `PlantSkill`, `FishSkill`, `BlueprintBuildSkill`, `PatrolSkill`, `WanderSkill`, `PickupSkill`) plus new survival/utility skills: [`CraftSkill`](common/src/main/java/com/example/companionmod/entity/skill/CraftSkill.java), [`SmeltSkill`](common/src/main/java/com/example/companionmod/entity/skill/SmeltSkill.java), [`ContainerTransferSkill`](common/src/main/java/com/example/companionmod/entity/skill/ContainerTransferSkill.java), [`EatSkill`](common/src/main/java/com/example/companionmod/entity/skill/EatSkill.java), [`SleepSkill`](common/src/main/java/com/example/companionmod/entity/skill/SleepSkill.java), and [`EquipBestSkill`](common/src/main/java/com/example/companionmod/entity/skill/EquipBestSkill.java).

### Phase 4: Server Brain, Swimming & Group Combat
- Replaced periodic client-side autonomy polling with server-side [`CompanionBrain`](common/src/main/java/com/example/companionmod/entity/brain/CompanionBrain.java) (`DOWNED -> SURVIVAL -> PROTECT -> ACTIVE_ORDER -> IDLE_LIFE -> STANDBY`).
- Restored explicit `COME` teleport near owner while keeping `< 48`-block plan steps walking.
- Implemented horizontal water swimming, low-air resurfacing, shore-bank vaulting, and 10-block water exit recovery across `CompanionLocomotion`, `CompanionNodeEvaluator`, `CompanionEntity`, and `CompanionRenderer`.
- Upgraded [`CombatRules`](common/src/main/java/com/example/companionmod/entity/combat/CombatRules.java), `CompanionTargetGoal`, and `CompanionMeleeGoal` for closest-threat retargeting and multi-enemy / creeper kiting.

### Phase 5: Idle Life & Situational Subtitles
- Added [`IdleLifeRules`](common/src/main/java/com/example/companionmod/entity/brain/IdleLifeRules.java), [`SortBagSkill`](common/src/main/java/com/example/companionmod/entity/skill/SortBagSkill.java), [`LightDarkSpotSkill`](common/src/main/java/com/example/companionmod/entity/skill/LightDarkSpotSkill.java), [`IdleStrollSkill`](common/src/main/java/com/example/companionmod/entity/skill/IdleStrollSkill.java), and [`IdleComments`](common/src/main/java/com/example/companionmod/entity/brain/IdleComments.java) for autonomy-ON / owner-offline chores within the 12-block stay leash while keeping `STANDBY` calm when autonomy is OFF.

### Phase 6: Multiplayer Hardening & Persisted Offline Chunk Tickets
- Added [`MultiplayerRules`](common/src/main/java/com/example/companionmod/world/MultiplayerRules.java) enforcing owner-only commands, inventory (`8` blocks), revive (hold right-click `3 s` within `7` blocks), and blueprint placement; blocks non-owner leashing and shows throttled ownership overlay.
- Hardened PvP OFF, same-team, and offline-owner damage protection while keeping mob damage and `/kill` intact; prevented target ping-pong across owned companions.
- Refactored [`CompanionChunkTickets`](common/src/main/java/com/example/companionmod/world/CompanionChunkTickets.java) around ref-counted `TicketLedger` + persisted `COMPANION_TICKET` (default ON), per-player lookup/summon cooldowns, NeoForge `LevelEvent.Unload` FakePlayer cleanup, and per-entity subtitle clocks.

### Phase 7: Cleanup & Polish
- Removed legacy `CompanionBuildGoal`, legacy JSON schematic bypass (`hasLegacyJson`), `buildSchematic` entity state, and dead `CompanionAutonomy.nextThinkAt` / Settings `"Think Every"` slider.
- Deduplicated [`CompanionCommand`](common/src/main/java/com/example/companionmod/command/CompanionCommand.java) to 40 canonical implemented verbs (preserving every natural-language alias in `parse`) and removed duplicate `Explore`/`Inventory` buttons from [`CompanionRadialScreen`](common/src/main/java/com/example/companionmod/client/CompanionRadialScreen.java).
- Updated unit test coverage across 11 pure-Java suites (`VoiceSmokeTest`, `RunnerTest`, `SelfTest`, `SelfTest2`, `Phase1Test`–`Phase7Test`).
