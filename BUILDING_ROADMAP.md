# Building Mechanics — Status & Roadmap

**Status: Shipped (`BlueprintBuildSkill` + `BuildManager` + `PlayerActor`).**
Legacy `CompanionBuildGoal` and direct `level.setBlock(...)` JSON schematic placement have been removed. All construction now runs through player-rule placement ([`PlayerActor.placeBlueprintState`](common/src/main/java/com/example/companionmod/entity/actor/PlayerActor.java)), 41-slot bag + nearby container pulls ([`BlueprintSupply`](common/src/main/java/com/example/companionmod/entity/BlueprintSupply.java)), live aim-following particle previews ([`BuildManager`](common/src/main/java/com/example/companionmod/world/BuildManager.java)), and resumable blueprint jobs ([`BuildJob`](common/src/main/java/com/example/companionmod/entity/task/BuildJob.java), [`BlueprintBuildSkill`](common/src/main/java/com/example/companionmod/entity/skill/BlueprintBuildSkill.java)).

---

## Current Shipped System

### Authoring & Sources ([`BuildSources`](common/src/main/java/com/example/companionmod/world/BuildSources.java), [`Generators`](common/src/main/java/com/example/companionmod/build/Generators.java))
- **Natural-language / AI specs (`BuildSpec`):** Opened from **Radial → Work → Build** ([`CompanionBuildScreen`](common/src/main/java/com/example/companionmod/client/CompanionBuildScreen.java)) or `/companion do build <description>`. Ollama designs a structured `BuildSpec` (or falls back deterministically via `SpecParser.heuristic`), generating houses/towers/walls/rooms.
- **Vanilla Structure `.nbt` import:** Drop vanilla structure `.nbt` files into `config/companionmod/schematics/` (up to `4 MB` / `40,000` blocks) and select them in the Build screen or by name.
- **Exact block state ordering (`BuildPlan` + `Transform`):** Supports `0/90/180/270` rotation (auto-oriented so building fronts face the player), mirroring, height offset (`±dy`), and automatic material substitution ([`Substitution`](common/src/main/java/com/example/companionmod/build/Substitution.java)).

### Preview, Controls & Multiplayer Safety ([`BuildManager`](common/src/main/java/com/example/companionmod/world/BuildManager.java))
- Pending designs project an outline with vanilla particles **privately to the owning player**, plus clickable `/cbuild` controls (`Rotate`, `Mirror`, `Up`, `Down`, `Place`, `Cancel`, `Stop`, `Resume`, `Info`).
- Before placing a job, the server verifies owner identity, same dimension, `!isInjured()`, `Y` bounds, distance, and `ServerLevel.mayInteract` across all 4 base corners + footprint center.

### Execution & Supply ([`BlueprintBuildSkill`](common/src/main/java/com/example/companionmod/entity/skill/BlueprintBuildSkill.java), [`BuildRunner`](common/src/main/java/com/example/companionmod/build/BuildRunner.java))
- Sweeps bottom-to-top through [`BuildJob`](common/src/main/java/com/example/companionmod/entity/task/BuildJob.java), pulling needed blocks from the **41-slot companion bag** and nearby accessible containers (excluding other companions' storage protection rules) within 10 blocks.
- Checks claim/spawn protection per block via `PlayerActor.canModify`, uses real block-place sounds and game events, walks or hops onto scaffolds when blocked, and persists only the lightweight source + transforms in entity NBT so world reloads resume cleanly.

---

## Future Polish Ideas (Not Yet Implemented)
1. **In-game bounding-box capture tool:** Interactive corner1/corner2 selection screen to save in-world builds directly to `.nbt` schematics without using a vanilla Structure Block.
2. **Pre-build terrain clearing mode:** Explicit opt-in flag on blueprint placement to excavate obstructive blocks inside the footprint using `PlayerActor.destroyBlock` (dropping items instead of overwriting replaceable terrain).
3. **Multi-part compound builds:** Chaining multiple `.nbt` parts sequentially with shared origin/rotation metadata.
