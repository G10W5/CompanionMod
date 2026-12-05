package com.example.companionmod.entity;

import com.example.companionmod.command.CompanionCommand;
import com.example.companionmod.entity.actor.PlayerActor;
import com.example.companionmod.entity.ai.CompanionBuildGoal;
import com.example.companionmod.entity.ai.CompanionDoorAndGateGoal;
import com.example.companionmod.entity.ai.CompanionFarmGoal;
import com.example.companionmod.entity.ai.CompanionFollowGoal;
import com.example.companionmod.entity.ai.CompanionMeleeGoal;
import com.example.companionmod.entity.ai.CompanionFishGoal;
import com.example.companionmod.entity.ai.CompanionPatrolGoal;
import com.example.companionmod.entity.ai.CompanionPickupGoal;
import com.example.companionmod.entity.ai.CompanionPlantGoal;
import com.example.companionmod.entity.ai.CompanionSeekBlockGoal;
import com.example.companionmod.entity.ai.CompanionSitGoal;
import com.example.companionmod.entity.ai.CompanionSkillGoal;
import com.example.companionmod.entity.ai.CompanionTargetGoal;
import com.example.companionmod.entity.ai.CompanionWanderGoal;
import com.example.companionmod.entity.brain.BrainRules;
import com.example.companionmod.entity.brain.CompanionBrain;
import com.example.companionmod.entity.movement.CompanionLocomotion;
import com.example.companionmod.entity.movement.CompanionLookController;
import com.example.companionmod.entity.movement.CompanionNavigation;
import com.example.companionmod.entity.movement.MovementRules;
import com.example.companionmod.entity.movement.ObstacleSkills;
import com.example.companionmod.entity.plan.CompanionPlanner;
import com.example.companionmod.entity.skill.CompanionSkill;
import com.example.companionmod.entity.skill.CraftSkill;
import com.example.companionmod.entity.skill.EquipBestSkill;
import com.example.companionmod.entity.skill.SkillResult;
import com.example.companionmod.entity.skill.SleepSkill;
import com.example.companionmod.entity.skill.SmeltSkill;
import com.example.companionmod.entity.task.MineTask;
import com.example.companionmod.entity.task.BuildJob;
import com.example.companionmod.inventory.CompanionInventoryMenu;
import com.example.companionmod.world.CompanionChunkTickets;
import com.example.companionmod.world.MultiplayerRules;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import com.example.companionmod.world.CompanionRegistry;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Containers;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.equipment.Equippable;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * A player-shaped companion owned by one player.
 * State: MoveMode (what its legs do) x Stance (what it fights). Orders arrive through {@link #applyCommand}.
 * Everything gameplay-related runs server-side; synced data (MoveMode/Stance/Owner/Skin/Feminine/Speech/Injured/Food)
 * is read by the client renderer, HUD and goals.
 *
 * <p>Inventory: 41-slot player layout (0..8 hotbar, 9..35 main, 36..39 armor, 40 offhand) in one
 * {@link SimpleContainer}. Armor, selected hotbar slot, and offhand mirror onto equipment slots.</p>
 *
 * <p>Downed state: lethal damage converts into an injured crawl (Mojang's swimming pose). The companion cannot
 * act; the player revives it by holding left mouse button on it for 3 seconds. It bleeds out after 60 s.</p>
 */
public class CompanionEntity extends PathfinderMob implements com.example.companionmod.entity.plan.PlanActions {
    public enum MoveMode { FOLLOW, STAY, SIT, PATROL, WANDER }
    /** DEFENSIVE: fight what threatens owner/self. GUARD: also attack any hostile near the owner. PASSIVE: never start a fight. */
    public enum Stance { DEFENSIVE, GUARD, PASSIVE }

    private static final EntityDataAccessor<Integer> DATA_MOVE = SynchedEntityData.defineId(CompanionEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_STANCE = SynchedEntityData.defineId(CompanionEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<String> DATA_OWNER = SynchedEntityData.defineId(CompanionEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> DATA_SKIN = SynchedEntityData.defineId(CompanionEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Integer> DATA_FEMININE = SynchedEntityData.defineId(CompanionEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_PICKUP = SynchedEntityData.defineId(CompanionEntity.class, EntityDataSerializers.INT);
    /** Short progress text for the radial menu ("Wood 6/16"); empty when idle. Updated by the server every half second. */
    private static final EntityDataAccessor<String> DATA_TASK = SynchedEntityData.defineId(CompanionEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> DATA_SPEECH = SynchedEntityData.defineId(CompanionEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Integer> DATA_SPEECH_ID = SynchedEntityData.defineId(CompanionEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_INJURED = SynchedEntityData.defineId(CompanionEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Float> DATA_REVIVE = SynchedEntityData.defineId(CompanionEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Integer> DATA_INJURED_LEFT = SynchedEntityData.defineId(CompanionEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_FOOD = SynchedEntityData.defineId(CompanionEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_AUTONOMY = SynchedEntityData.defineId(CompanionEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_DRIVE = SynchedEntityData.defineId(CompanionEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_KEEP_CHUNKS = SynchedEntityData.defineId(CompanionEntity.class, EntityDataSerializers.INT);
    private static final MultiplayerRules.PerPlayerCooldown NON_OWNER_INTERACT_MSG = new MultiplayerRules.PerPlayerCooldown();
    private LivingEntity lastTargetSeen;      // combat chaining: our target as of the previous tick
    private int lastKillAt = -1000;           // when it died: chooseTarget chains to the next enemy for ~10 s

    public static void forgetNonOwnerThrottle(UUID player) { NON_OWNER_INTERACT_MSG.forget(player); }
    public static void forgetAllNonOwnerThrottles() { NON_OWNER_INTERACT_MSG.clear(); }

    /** Aliases the language model is likely to produce -> real block ids or family ids. */
    private static final Map<String, String> BLOCK_ALIASES = Map.ofEntries(
            Map.entry("diamond", "diamond_ore"), Map.entry("diamonds", "diamond_ore"),
            Map.entry("coal", "coal_ore"), Map.entry("iron", "iron_ore"),
            Map.entry("gold", "gold_ore"), Map.entry("copper", "copper_ore"),
            Map.entry("redstone", "redstone_ore"), Map.entry("lapis", "lapis_ore"),
            Map.entry("emerald", "emerald_ore"), Map.entry("quartz", "nether_quartz_ore"),
            Map.entry("netherite", "ancient_debris"), Map.entry("debris", "ancient_debris"),
            Map.entry("ancient_debris", "ancient_debris"), Map.entry("diamond_block", "diamond_block"),
            Map.entry("iron_block", "iron_block"), Map.entry("gold_block", "gold_block"),
            Map.entry("rock", "stone"), Map.entry("rocks", "stone"), Map.entry("cobble", "cobblestone"),
            Map.entry("soil", "dirt"), Map.entry("timber", "log"), Map.entry("lumber", "log"),
            Map.entry("tree", "log"), Map.entry("trees", "log"), Map.entry("trunk", "log"),
            Map.entry("wood_planks", "planks"), Map.entry("wooden_planks", "planks"));
    /** Not one block but a whole family: any log/wood, any planks, any leaves, any wool. */
    private static final Set<String> FAMILY_IDS = Set.of("log", "wood", "planks", "plank", "leaves", "wool");

    public static final EquipmentSlot[] ARMOR_SLOTS = { EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET };

    // 41-slot player layout: 0..8 hotbar, 9..35 main, 36..39 armor, 40 offhand.
    public static final int HOTBAR_START = CompanionInventoryMigration.HOTBAR_START;
    public static final int HOTBAR_SIZE  = CompanionInventoryMigration.HOTBAR_SIZE;
    public static final int MAIN_START   = CompanionInventoryMigration.MAIN_START;
    public static final int MAIN_SIZE    = CompanionInventoryMigration.MAIN_SIZE;
    public static final int INV_SIZE     = CompanionInventoryMigration.INV_SIZE;
    public static final int ARMOR_START  = CompanionInventoryMigration.ARMOR_START;
    public static final int OFFHAND_SLOT = CompanionInventoryMigration.OFFHAND_SLOT;
    public static final int SIZE         = CompanionInventoryMigration.SIZE;

    private UUID ownerUuid;
    private LivingEntity forcedTarget;
    private int forcedTargetUntil;
    // Persisted per-companion chunk ticket: keeps its own chunk ticking even while the owner is offline.
    private boolean keepChunkLoaded = true;
    // Autonomous roadblock recovery (see tick()): pause -> 5 s -> try another way, capped and budget-resetting.
    private int autoResumeAtTick = -1;
    private int autoResumeCount;
    private int lastMinedSeen = -1;
    // Backtrack strategy: while still paused the companion walks to his farthest RECENT position (last ~50 s
    // every 50t) before re-opening the job - the pathfinder regenerates the same unwalkable target from the
    // same spot, so attempt 2/4 = physical backtracking, attempt 1/3/5 = rotated heading (user: "he could
    // easily backtrack and yet he doesn't").
    private final java.util.Deque<BlockPos> recentTrail = new java.util.ArrayDeque<>();
    private MoveMode backtrackPrevMode;
    private int backtrackWalkUntil = -1;
    private String lastSpokenText = "";
    private long lastSpokenTime = 0;
    private int lastSpokenTick = -10000;

    private BlockPos anchor;                 // patrol / wander centre
    private int patrolIndex;

    // "go and find/mine this block" job (server side, saved with the entity)
    private final MineTask mineTask = new MineTask();
    // Assigned in registerGoals() - NOT a field initializer: registerGoals runs from the Mob constructor,
    // before this subclass's field initializers, so an initialized field would still be null there (this-escape).
    private com.example.companionmod.entity.ai.CompanionSeekBlockGoal seekGoal;
    // "pick this up from the ground" order (server side)
    private String pickupFilter = "";
    private boolean pickupWasEnabled;   // transient: was the user's pickup toggle on before the current order
    private boolean pickupRequested;

    // 41-slot player-layout inventory.
    private final SimpleContainer storage = new SimpleContainer(SIZE);

    // Player hunger / survival state.
    private final FoodData foodData = new FoodData();
    private float foodExhaustion;
    private int foodTickTimer;
    private int lastSyncedFood = 20;
    private double lastMoveX, lastMoveZ;
    private boolean moveTracked;
    private int crossDimTicks;

    // Downed / revive state.
    private boolean forceDeath;              // set when the revive timer runs out: this death is real
    private DamageSource injurySource;
    private long lastRevivePulse;
    private float reviveProgress;
    private int injuredLeftTicks;
    private static final int REVIVE_SECONDS = 60;
    private static final float REVIVE_TICKS = 3.0f * 20.0f;   // 3 s of holding left mouse

    // AI plan executor (the model never runs anything itself; it only returns validated plan data).
    private final CompanionPlanner planner = new CompanionPlanner();
    private final CompanionBrain brain = new CompanionBrain(this);
    private final CompanionLocomotion locomotion = new CompanionLocomotion(this);
    private CompanionLookController companionLook;
    private CompanionSkill activeSkill;
    private boolean activeSkillAutonomous;
    private SkillResult lastSkillResult;
    private boolean applyingPlanStep;
    private boolean registryChecked;

    // job state (time-boxed / schematic-driven behaviours)
    private long farmUntil, fishUntil, plantUntil;
    private String plantFilter = "";
    private String buildSchematic = "";
    private int selectedHotbarSlot = 0;        // 0..8: held main-hand slot
    private int hotbarBeforeEating = -1;
    private int targetSinceTick;               // when the current automatic target was acquired
    private long lastOuchTick;                 // hurt chatter throttle
    private long lastNoToolNudge;              // "give me a tool" throttle
    private long lastGoalInactiveLog;          // "task assigned but goal dormant" warning throttle
    private String lastPlanJson = "";          // last plan, so "continue" can resume it

    private static final EntityDimensions SWIMMING_DIMENSIONS =
            EntityDimensions.scalable(0.6f, 0.6f).withEyeHeight(0.4f);

    public CompanionEntity(EntityType<? extends CompanionEntity> type, Level level) {
        super(type, level);
        this.companionLook = new CompanionLookController(this);
        this.lookControl = this.companionLook;
        setPersistenceRequired();
        setPathfindingMalus(PathType.LAVA, -1.0f);
        setPathfindingMalus(PathType.FIRE, -1.0f);
        setPathfindingMalus(PathType.FIRE_IN_NEIGHBOR, 16.0f);
        setPathfindingMalus(PathType.DAMAGING, -1.0f);
        setPathfindingMalus(PathType.DAMAGING_IN_NEIGHBOR, 8.0f);
        setPathfindingMalus(PathType.POWDER_SNOW, 8.0f);
        setPathfindingMalus(PathType.WATER, 4.0f);
        setPathfindingMalus(PathType.WATER_BORDER, 0.0f);
        setPathfindingMalus(PathType.DOOR_WOOD_CLOSED, 0.0f);
        if (getNavigation() instanceof CompanionNavigation nav) {
            nav.setCanOpenDoors(true);
            nav.setCanFloat(true);
        }
    }

    public CompanionLookController companionLook() {
        if (companionLook == null) {
            companionLook = new CompanionLookController(this);
            this.lookControl = companionLook;
        }
        return companionLook;
    }

    public CompanionBrain brain() { return brain; }
    public boolean plannerActive() { return planner.active(); }
    public boolean hasExplicitActiveSkill() { return activeSkill != null && !activeSkillAutonomous; }
    public boolean isActiveSkillAutonomous() { return activeSkill != null && activeSkillAutonomous; }
    public boolean canStandUpSafely() { return wouldNotSuffocateAtTargetPose(Pose.STANDING); }

    public void startSkill(CompanionSkill skill) {
        if (skill == null || isInjured()) return;
        clearActiveSkill();
        this.activeSkill = skill;
        this.activeSkillAutonomous = false;
        getNavigation().stop();
    }

    public void startIdleSkill(CompanionSkill skill) {
        if (skill == null || isInjured() || activeSkill != null) return;
        this.activeSkill = skill;
        this.activeSkillAutonomous = true;
        getNavigation().stop();
    }

    public CompanionSkill activeSkill() { return activeSkill; }
    public SkillResult lastSkillResult() { return lastSkillResult; }

    public void clearActiveSkill() {
        if (activeSkill != null && level() instanceof ServerLevel sl) {
            activeSkill.stop(sl, this);
        }
        activeSkill = null;
        activeSkillAutonomous = false;
    }

    public void finishActiveSkill(SkillResult res) {
        CompanionSkill finished = this.activeSkill;
        boolean wasAuto = this.activeSkillAutonomous;
        this.lastSkillResult = res;
        this.activeSkill = null;
        this.activeSkillAutonomous = false;
        if (res == null) return;
        if (wasAuto) {
            brain.onIdleSkillFinished(finished, res);
            return;
        }
        if (res.succeeded() && !res.reason().isBlank()) {
            speak(res.reason());
        } else if (res.failed()) {
            String msg = switch (res.reason()) {
                case "unknown_recipe" -> "I don't know how to craft that.";
                case "missing_ingredients" -> "I don't have the materials to craft that.";
                case "need_crafting_table" -> "I need a crafting table nearby for that.";
                case "no_furnace" -> "I don't see a furnace nearby.";
                case "nothing_to_smelt" -> "I have nothing to smelt or cook.";
                case "no_fuel" -> "I'm out of fuel for the furnace.";
                case "furnace_busy" -> "The furnace is busy right now.";
                case "not_night" -> "I can only sleep at night or during a storm.";
                case "monsters_nearby" -> "I can't sleep now, there are monsters nearby.";
                case "bed_occupied", "no_bed" -> "I don't see a free bed nearby.";
                case "no_chest" -> "I don't see a chest nearby.";
                case "chest_full" -> "That chest is full.";
                case "bag_full" -> "My bag is full.";
                default -> "";
            };
            if (!msg.isBlank()) speak(msg);
        }
    }

    @Override
    protected EntityDimensions getDefaultDimensions(Pose pose) {
        if (pose == Pose.SWIMMING) return SWIMMING_DIMENSIONS;
        return super.getDefaultDimensions(pose);
    }

    @Override
    public void updateSwimming() {
        if (level().isClientSide()) return;
        if (isInjured() || isSleeping() || isSitting() || !isInWater()) {
            if (isSwimming()) setSwimming(false);
        }
    }

    @Override
    public void travel(Vec3 travelVector) {
        if (this.isSwimming() && !this.isPassenger()) {
            double lookY = this.getLookAngle().y;
            double lerp = lookY < -0.2 ? 0.085 : 0.06;
            if (lookY <= 0.0 || this.jumping
                    || !this.level().getFluidState(BlockPos.containing(this.getX(), this.getY() + 1.0 - 0.1, this.getZ())).isEmpty()) {
                Vec3 dm = this.getDeltaMovement();
                this.setDeltaMovement(dm.add(0.0, (lookY - dm.y) * lerp, 0.0));
            }
        }
        super.travel(travelVector);
    }

    @Override
    protected PathNavigation createNavigation(Level level) {
        return new CompanionNavigation(this, level);
    }

    @Override
    public int getMaxFallDistance() {
        return MovementRules.SAFE_FALL_DISTANCE;
    }

    public static AttributeSupplier.Builder createAttributes() {
        return PathfinderMob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 20.0)
                .add(Attributes.MOVEMENT_SPEED, 0.3)
                .add(Attributes.ATTACK_DAMAGE, 2.0)   // weapon modifiers add on top
                .add(Attributes.ATTACK_SPEED, 4.0)    // player base attack speed
                .add(Attributes.BLOCK_INTERACTION_RANGE, PlayerActor.BLOCK_REACH)
                .add(Attributes.ENTITY_INTERACTION_RANGE, 3.0)
                .add(Attributes.FOLLOW_RANGE, 32.0)
                .add(Attributes.ARMOR, 0.0);
    }

    // ------------------------------------------------------------------ goals

    @Override
    protected void registerGoals() {
        goalSelector.addGoal(1, new CompanionSitGoal(this));
        goalSelector.addGoal(1, new CompanionDoorAndGateGoal(this));
        goalSelector.addGoal(2, new CompanionMeleeGoal(this, 1.25, true));
        seekGoal = new com.example.companionmod.entity.ai.CompanionSeekBlockGoal(this);
        goalSelector.addGoal(2, seekGoal);                           // explicit "find diamonds" pre-empts walking
        goalSelector.addGoal(3, new CompanionSkillGoal(this));
        goalSelector.addGoal(3, new com.example.companionmod.entity.ai.CompanionBlueprintGoal(this));   // beats farm/wander/patrol (4)
        goalSelector.addGoal(3, new CompanionPickupGoal(this));      // explicit "pick this up" pre-empts walking
        goalSelector.addGoal(4, new CompanionFarmGoal(this));
        goalSelector.addGoal(4, new CompanionPlantGoal(this));        // time-boxed jobs (farm / fish / build)
        goalSelector.addGoal(4, new CompanionFishGoal(this));
        goalSelector.addGoal(4, new CompanionBuildGoal(this));
        goalSelector.addGoal(4, new CompanionPatrolGoal(this));
        goalSelector.addGoal(4, new CompanionWanderGoal(this));
        goalSelector.addGoal(5, new CompanionFollowGoal(this, 1.1, 4.0, 2.0, 24.0));
        targetSelector.addGoal(1, new CompanionTargetGoal(this));
    }

    // ------------------------------------------------------------------ synced + saved state

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(DATA_MOVE, MoveMode.FOLLOW.ordinal());
        builder.define(DATA_STANCE, Stance.DEFENSIVE.ordinal());
        builder.define(DATA_OWNER, "");
        builder.define(DATA_SKIN, "");
        builder.define(DATA_FEMININE, 0);
        builder.define(DATA_PICKUP, 0);
        builder.define(DATA_TASK, "");
        builder.define(DATA_SPEECH, "");
        builder.define(DATA_SPEECH_ID, 0);
        builder.define(DATA_INJURED, 0);
        builder.define(DATA_REVIVE, 0.0f);
        builder.define(DATA_INJURED_LEFT, 0);
        builder.define(DATA_FOOD, 20);
        builder.define(DATA_AUTONOMY, 0);
        builder.define(DATA_DRIVE, BrainRules.Drive.STANDBY.ordinal());
        builder.define(DATA_KEEP_CHUNKS, 1);
    }

    @Override
    protected void addAdditionalSaveData(ValueOutput out) { // 26.1-CHECK: ValueOutput/ValueInput replaced CompoundTag in 1.21.6
        super.addAdditionalSaveData(out);
        out.putInt("MoveMode", moveMode().ordinal());
        out.putInt("Stance", stance().ordinal());
        if (ownerUuid != null) out.putString("Owner", ownerUuid.toString());
        out.putString("Skin", skin());
        out.putBoolean("Feminine", isFeminine());
        out.putBoolean("Pickup", isPickupEnabled());
        out.putString("PickupFilter", pickupFilter);
        mineTask.save(out);
        blueprint.save(out);
        out.putInt("StorageVersion", CompanionInventoryMigration.CURRENT_VERSION);
        out.putInt("SelectedSlot", selectedHotbarSlot);
        out.store("Storage", ItemStack.OPTIONAL_CODEC.listOf(), storage.getItems());
        foodData.addAdditionalSaveData(out);
        out.putFloat("FoodExhaustion", foodExhaustion);
        out.putInt("FoodTickTimer", foodTickTimer);
        out.putBoolean("KeepChunkLoaded", keepChunkLoaded);
        out.putBoolean("Autonomy", isAutonomyEnabled());
        out.putBoolean("Injured", isInjured());
        out.putInt("InjuredLeft", injuredLeftTicks);
        out.putFloat("Revive", reviveProgress);
        if (anchor != null) out.putIntArray("Anchor", new int[]{anchor.getX(), anchor.getY(), anchor.getZ()});
    }

    @Override
    protected void readAdditionalSaveData(ValueInput in) {
        super.readAdditionalSaveData(in);
        setMoveMode(MoveMode.values()[Math.floorMod(in.getIntOr("MoveMode", 0), MoveMode.values().length)]);
        setStance(Stance.values()[Math.floorMod(in.getIntOr("Stance", 0), Stance.values().length)]);
        String o = in.getStringOr("Owner", "");
        if (!o.isEmpty()) {
            try { setOwner(UUID.fromString(o)); } catch (IllegalArgumentException ignored) { }
        }
        setSkin(in.getStringOr("Skin", ""));
        setFeminine(in.getBooleanOr("Feminine", false));
        setPickupEnabled(in.getBooleanOr("Pickup", false));
        pickupFilter = in.getStringOr("PickupFilter", "");
        mineTask.load(in);
        blueprint.load(in);
        int storageVersion = in.getIntOr("StorageVersion", 1);
        in.read("Storage", ItemStack.OPTIONAL_CODEC.listOf()).ifPresent(list -> {
            List<ItemStack> migrated = CompanionInventoryMigration.migrate(list, storageVersion, ItemStack.EMPTY);
            for (int i = 0; i < SIZE; i++) {
                storage.setItem(i, migrated.get(i));
            }
        });
        selectedHotbarSlot = Math.floorMod(in.getIntOr("SelectedSlot", 0), HOTBAR_SIZE);
        foodData.readAdditionalSaveData(in);
        foodExhaustion = Math.max(0.0f, in.getFloatOr("FoodExhaustion", 0.0f));
        foodTickTimer = Math.max(0, in.getIntOr("FoodTickTimer", 0));
        lastSyncedFood = foodData.getFoodLevel();
        entityData.set(DATA_FOOD, lastSyncedFood);
        setKeepChunkLoaded(in.getBooleanOr("KeepChunkLoaded", true));
        setAutonomyEnabled(in.getBooleanOr("Autonomy", false));
        boolean injured = in.getBooleanOr("Injured", false);
        injuredLeftTicks = in.getIntOr("InjuredLeft", 0);
        reviveProgress = in.getFloatOr("Revive", 0.0f);
        if (injured) {
            entityData.set(DATA_INJURED, 1);
            entityData.set(DATA_REVIVE, reviveProgress);
            entityData.set(DATA_INJURED_LEFT, injuredLeftTicks);
            setPose(Pose.SWIMMING);
        }
        int[] a = in.getIntArray("Anchor").orElse(new int[0]);
        if (a.length == 3) anchor = new BlockPos(a[0], a[1], a[2]);
        refreshEquipment();
    }

    public boolean isAutonomyEnabled() { return entityData.get(DATA_AUTONOMY) != 0; }
    public void setAutonomyEnabled(boolean value) { entityData.set(DATA_AUTONOMY, value ? 1 : 0); }

    public void setKeepChunkLoaded(boolean value) {
        this.keepChunkLoaded = value;
        entityData.set(DATA_KEEP_CHUNKS, value ? 1 : 0);
    }

    public BrainRules.Drive currentDrive() {
        BrainRules.Drive[] values = BrainRules.Drive.values();
        return values[Math.floorMod(entityData.get(DATA_DRIVE), values.length)];
    }

    public void syncBrainDrive(BrainRules.Drive drive) {
        if (drive != null && entityData.get(DATA_DRIVE) != drive.ordinal()) {
            entityData.set(DATA_DRIVE, drive.ordinal());
        }
    }

    public int foodLevel() { return entityData.get(DATA_FOOD); }
    public FoodData foodData() { return foodData; }
    public void addFoodExhaustion(float amount) {
        if (!level().isClientSide() && amount > 0f) {
            foodExhaustion = Math.min(40.0f, foodExhaustion + amount);
        }
    }

    public int selectedHotbarSlot() { return selectedHotbarSlot; }
    public void setSelectedHotbarSlot(int slot) {
        selectedHotbarSlot = Math.floorMod(slot, HOTBAR_SIZE);
        if (!level().isClientSide()) refreshEquipment();
    }
    public ItemStack getSelectedHotbarStack() { return storage.getItem(selectedHotbarSlot); }
    public void setSelectedHotbarStack(ItemStack stack) {
        storage.setItem(selectedHotbarSlot, stack == null ? ItemStack.EMPTY : stack);
        storage.setChanged();
        if (!level().isClientSide() && !isUsingItem()) {
            setItemSlot(EquipmentSlot.MAINHAND, getSelectedHotbarStack().copy());
        }
    }

    /** Ensures {@code sourceSlot} (0..35) sits in the hotbar and selects it, swapping safely if in main storage. */
    public int selectOrSwapToHotbar(int sourceSlot) {
        if (sourceSlot < 0 || sourceSlot >= INV_SIZE) return selectedHotbarSlot;
        if (sourceSlot < HOTBAR_SIZE) {
            selectedHotbarSlot = sourceSlot;
            refreshEquipment();
            return sourceSlot;
        }
        int target = -1;
        for (int i = 0; i < HOTBAR_SIZE; i++) {
            if (storage.getItem(i).isEmpty()) { target = i; break; }
        }
        if (target < 0) target = HOTBAR_SIZE - 1;
        ItemStack displaced = storage.getItem(target);
        storage.setItem(target, storage.getItem(sourceSlot));
        storage.setItem(sourceSlot, displaced);
        storage.setChanged();
        selectedHotbarSlot = target;
        refreshEquipment();
        return target;
    }

    public MoveMode moveMode() { return MoveMode.values()[entityData.get(DATA_MOVE)]; }
    public Stance stance() { return Stance.values()[entityData.get(DATA_STANCE)]; }
    public void setMoveMode(MoveMode m) { entityData.set(DATA_MOVE, m.ordinal()); }
    public void setStance(Stance s) { entityData.set(DATA_STANCE, s.ordinal()); }
    public boolean isSitting() { return moveMode() == MoveMode.SIT; }

    public String skin() { return entityData.get(DATA_SKIN); }
    /** Accepts "", "owner", "default" or a plain Minecraft name; anything else is ignored (every nearby client would look it up). */
    public void setSkin(String skin) {
        String s = skin == null ? "" : skin.trim();
        boolean ok = s.isEmpty() || s.equalsIgnoreCase("owner") || s.equalsIgnoreCase("default") || s.matches("[A-Za-z0-9_]{1,16}");
        if (ok) entityData.set(DATA_SKIN, s);
    }
    public boolean isFeminine() { return entityData.get(DATA_FEMININE) != 0; }
    public void setFeminine(boolean value) { entityData.set(DATA_FEMININE, value ? 1 : 0); }
    public boolean isPickupEnabled() { return entityData.get(DATA_PICKUP) != 0; }
    public void setPickupEnabled(boolean value) { entityData.set(DATA_PICKUP, value ? 1 : 0); }

    public String speech() { return entityData.get(DATA_SPEECH); }
    public int speechId() { return entityData.get(DATA_SPEECH_ID); }

    public boolean isInjured() { return entityData.get(DATA_INJURED) != 0; }
    public float reviveProgress() { return entityData.get(DATA_REVIVE); }
    public int injuredLeftTicks() { return entityData.get(DATA_INJURED_LEFT); }

    public MineTask mineTask() { return mineTask; }

    public long farmUntil() { return farmUntil; }
    public long plantUntil() { return plantUntil; }
    public String plantFilter() { return plantFilter; }
    public void endPlant() { plantUntil = 0; plantFilter = ""; }
    public String taskText() { return entityData.get(DATA_TASK); }
    /** Called by work goals whenever they make real progress, so a timed AI plan step is not cut off mid-job. */
    public void noteMiningProgress() { planner.extendDeadline(tickCount, 600); }
    public long fishUntil() { return fishUntil; }
    public String buildSchematic() { return buildSchematic; }
    /** Clears the current build job (called by the build goal when it finishes). */
    public void clearBuild() { buildSchematic = ""; }

    // ------------------------------------------------------------------ blueprint build job

    private final BuildJob blueprint = new BuildJob();      // "build this design" job, saved with the entity

    public BuildJob blueprint() { return blueprint; }

    public void startBlueprint(String label, String type, String data, BlockPos corner, int turns, boolean mirror, String subs) {
        clearSeekBlock();
        blueprint.start(label, type, data, corner.getX(), corner.getY(), corner.getZ(), turns, mirror, subs);
        setAnchor(corner);
        speak("Building " + label + ".");
    }

    public void cancelBlueprint() { blueprint.cancel(); getNavigation().stop(); }

    public String seekBlock() { return mineTask.exists() ? mineTask.blockId : ""; }
    /** Starts (or restarts) a mining job; a blank id cancels it. Re-issuing the SAME id never resets progress. */
    public void setSeekBlock(String blockId) {
        if (blockId == null || blockId.isBlank()) {
            mineTask.finish();
        } else if (mineTask.exists() && mineTask.blockId.equals(blockId)) {
            // The model/plans re-issue the same order constantly; restarting reset mined to 0 every time,
            // so the job could never finish and the companion looked obsessed (always iron, never done).
            mineTask.resume();
        } else {
            boolean nether = level().dimension() == net.minecraft.world.level.Level.NETHER;
            mineTask.begin(blockId, nether, getDirection().get2DDataValue());
            autoResumeCount = 0;                         // a brand-new job starts with a fresh autonomy budget
        }
    }
    public void clearSeekBlock() { mineTask.finish(); }

    public String pickupFilter() { return pickupFilter == null ? "" : pickupFilter; }
    public boolean isPickupRequested() { return pickupRequested; }

    public BlockPos anchor() { return anchor == null ? blockPosition() : anchor; }
    public void setAnchor(BlockPos pos) { anchor = pos; }
    public int patrolIndex() { return patrolIndex; }
    public void setPatrolIndex(int i) { patrolIndex = i; }

    public SimpleContainer storage() { return storage; }

    public UUID getOwnerUuid() { return ownerUuid; }
    public void setOwner(UUID uuid) { ownerUuid = uuid; entityData.set(DATA_OWNER, uuid == null ? "" : uuid.toString()); }
    /** Works on both sides (the synced string), used by the client to find "my" companion. */
    public boolean isOwnedBy(String uuidString) { return !uuidString.isEmpty() && uuidString.equals(entityData.get(DATA_OWNER)); }
    public Player getOwner() { return ownerUuid == null ? null : level().getPlayerByUUID(ownerUuid); }
    public ServerPlayer getOnlineOwner() {
        if (ownerUuid == null || !(level() instanceof ServerLevel sl) || sl.getServer() == null) return null;
        return sl.getServer().getPlayerList().getPlayer(ownerUuid);
    }
    public boolean isOwner(Player p) {
        if (p == null) return false;
        if (ownerUuid != null) return ownerUuid.equals(p.getUUID());
        return level().isClientSide() && isOwnedBy(p.getStringUUID());
    }

    // ------------------------------------------------------------------ orders

    public void applyCommand(CompanionCommand cmd, ServerPlayer from) {
        applyCommand(cmd, from, "");
    }

    public void applyCommand(CompanionCommand cmd, ServerPlayer from, String target) {
        if (from != null && !MultiplayerRules.canControlCompanion(
                from.getUUID(), ownerUuid, from.isAlive(), from.isSpectator())) {
            return;
        }
        // An EXPLICIT player order re-funds the autonomous roadblock budget (plan steps keep it: they are
        // the companion's own initiative, not confirmation).
        if (from != null && !applyingPlanStep) autoResumeCount = 0;
        if (!applyingPlanStep && cmd.interruptsPlanning()) {
            // One explicit intent at a time: a manual order pauses the AI plan (STOP forgets it entirely).
            planner.notePlayerOrder(tickCount);
            if (from != null) brain.onExplicitOrder();
        }
        switch (cmd) {
            case FOLLOW -> { clearSeekBlock(); clearActiveSkill(); if (isSleeping()) stopSleeping(); setMoveMode(MoveMode.FOLLOW); }
            case STAY, WAIT -> { clearSeekBlock(); clearActiveSkill(); if (isSleeping()) stopSleeping(); setMoveMode(MoveMode.STAY); setAnchor(blockPosition()); getNavigation().stop(); }
            case SIT -> { clearSeekBlock(); clearActiveSkill(); if (isSleeping()) stopSleeping(); setMoveMode(MoveMode.SIT); getNavigation().stop(); setTarget(null); }
            case STAND -> { if (isSleeping()) stopSleeping(); if (isSitting()) setMoveMode(MoveMode.FOLLOW); }
            case PATROL -> {
                clearSeekBlock();
                clearActiveSkill();
                if (isSleeping()) stopSleeping();
                setMoveMode(MoveMode.PATROL);
                setAnchor(from == null ? blockPosition() : from.blockPosition());
                setPatrolIndex(0);
            }
            case WANDER, EXPLORE, SCOUT -> {
                clearSeekBlock();
                clearActiveSkill();
                if (isSleeping()) stopSleeping();
                setMoveMode(MoveMode.WANDER);
                setAnchor(from == null ? blockPosition() : from.blockPosition());
            }
            case ATTACK, FIGHT, HUNT -> {
                clearSeekBlock();
                clearActiveSkill();
                if (isSleeping()) stopSleeping();
                if (isSitting()) setMoveMode(MoveMode.FOLLOW);
                if (stance() == Stance.PASSIVE) setStance(Stance.DEFENSIVE);
                LivingEntity t = findTarget(from, target);
                if (t == null) t = from == null ? null : pickAttackTarget(from);
                if (t != null) { forcedTarget = t; forcedTargetUntil = tickCount + 600; setTarget(t); }
            }
            case GUARD, DEFEND -> { if (isSitting()) setMoveMode(MoveMode.FOLLOW); setStance(Stance.GUARD); }
            case DEFENSIVE -> { setStance(Stance.DEFENSIVE); forcedTarget = null; setTarget(null); }
            case PASSIVE -> { setStance(Stance.PASSIVE); forcedTarget = null; setTarget(null); getNavigation().stop(); }
            case COME -> {
                if (isInjured()) break;
                clearSeekBlock();
                clearActiveSkill();
                if (isSleeping()) stopSleeping();
                if (isSitting()) setMoveMode(MoveMode.FOLLOW);
                if (from != null) {
                    if (!applyingPlanStep) {
                        if (from.level() != level()) {
                            teleportToOwnerDimension(from);
                        } else {
                            teleportNear(from);
                            setAnchor(blockPosition());
                            if (moveMode() == MoveMode.PATROL || moveMode() == MoveMode.WANDER) {
                                setMoveMode(MoveMode.FOLLOW);
                            }
                        }
                    } else {
                        if (from.level() != level()) teleportToOwnerDimension(from);
                        else if (distanceToSqr(from) < 48 * 48) setMoveMode(MoveMode.FOLLOW);
                        else {
                            teleportNear(from);
                            setAnchor(blockPosition());
                        }
                    }
                }
            }
            case RETREAT, FLEE -> {
                clearSeekBlock();
                clearActiveSkill();
                if (isSleeping()) stopSleeping();
                setStance(Stance.PASSIVE);
                forcedTarget = null;
                setTarget(null);
                setMoveMode(MoveMode.FOLLOW);
            }
            case STOP -> { hardStop(); speak("Stopped."); }
            case CHUNKS -> {
                // Settings toggle (also voicable): keep the companion's own chunk loaded even while offline.
                String f = target == null ? "" : target.trim().toLowerCase(java.util.Locale.ROOT);
                if (f.equals("off") || f.equals("false") || f.equals("0") || f.equals("disable")) setKeepChunkLoaded(false);
                else if (f.equals("on") || f.equals("true") || f.equals("1") || f.equals("enable")) setKeepChunkLoaded(true);
                else setKeepChunkLoaded(!forceChunks());
                if (level() instanceof ServerLevel sl) {
                    if (forceChunks()) CompanionChunkTickets.update(sl, getUUID(), chunkPosition());
                    else CompanionChunkTickets.releaseOrPurge(sl, getUUID(), chunkPosition());
                }
            }
            case AUTONOMY -> {
                String f = target == null ? "" : target.trim().toLowerCase(java.util.Locale.ROOT);
                if (f.equals("off") || f.equals("false") || f.equals("0") || f.equals("disable")) setAutonomyEnabled(false);
                else if (f.equals("on") || f.equals("true") || f.equals("1") || f.equals("enable")) setAutonomyEnabled(true);
                else setAutonomyEnabled(!isAutonomyEnabled());
                if (!isAutonomyEnabled() && isActiveSkillAutonomous() && moveMode() == MoveMode.STAY) {
                    clearActiveSkill();
                }
            }
            case INVENTORY -> { if (from != null) openInventory(from); }
            case HEAL -> {
                if (!tryStartEating(true)) {
                    speak(foodData.needsFood() || getHealth() < getMaxHealth()
                            ? "I don't have any food to heal up."
                            : "I'm already full and healthy.");
                }
            }
            case EQUIP -> {
                String raw = target == null ? "" : target.trim();
                if (raw.isEmpty() || raw.equalsIgnoreCase("best") || raw.equalsIgnoreCase("armor") || raw.equalsIgnoreCase("gear")) {
                    clearSeekBlock();
                    if (isSleeping()) stopSleeping();
                    startSkill(new EquipBestSkill());
                } else {
                    equipByName(raw);
                }
            }
            case CRAFT -> {
                clearSeekBlock();
                if (isSleeping()) stopSleeping();
                setAnchor(blockPosition());
                startSkill(new CraftSkill(target, 1));
            }
            case SMELT, COOK -> {
                clearSeekBlock();
                if (isSleeping()) stopSleeping();
                setAnchor(blockPosition());
                startSkill(new SmeltSkill(target));
            }
            case SLEEP -> {
                clearSeekBlock();
                startSkill(new SleepSkill());
            }
            case WAKE -> {
                if (isSleeping()) stopSleeping();
                clearActiveSkill();
                speak("I'm awake.");
            }
            // "pick up this bone" -> walk to the dropped item and store it. "collect wood" (a block, and nothing
            // matching is lying around) -> go mine it instead. Never opens the inventory.
            case PICKUP, LOOT, TAKE -> {
                clearActiveSkill();
                if (isSleeping()) stopSleeping();
                String filter = target == null ? "" : target.trim();
                String id = normalizeBlockId(filter);
                if (!id.isBlank() && !isPlantId(id) && !anyMatchingDrops(filter)) {   // saplings/flowers are items to pick up, never blocks to break
                    clearSeekBlock();
                    setSeekBlock(id);
                    setAnchor(blockPosition());
                    getNavigation().stop();
                    speak("Looking for " + prettyBlockId(id) + ".");
                } else requestPickup(filter);
            }
            case DROP, GIVE -> dropOneItem();
            // "find diamonds / coal" -> walk to the nearest matching block and mine it.
            case SEEK_BLOCK, MINE, FIND, SEEK, SEARCH -> {
                clearActiveSkill();
                if (isSleeping()) stopSleeping();
                // Optional amount suffix from the Find & Mine screen: "iron_ore:12" -> mine 12 of them.
                // Only splits when the part after the LAST ':' is pure digits, so namespaced ids like
                // "aether:zanite_ore" pass through untouched. Blank amount = default want (16, diamonds 6).
                String raw = target == null ? "" : target.trim();
                int wantOverride = 0;
                int c = raw.lastIndexOf(':');
                if (c > 0 && c + 1 < raw.length()) {
                    String tail = raw.substring(c + 1);
                    boolean digits = !tail.isEmpty();
                    for (int i = 0; i < tail.length(); i++) if (!Character.isDigit(tail.charAt(i))) { digits = false; break; }
                    if (digits) {
                        try { wantOverride = Math.max(1, Math.min(64, Integer.parseInt(tail))); } catch (NumberFormatException ignored) { }
                        raw = raw.substring(0, c);
                    }
                }
                String id = normalizeBlockId(raw);
                if (id.isBlank()) {
                    // Not a block (or no target): fall back to scouting around instead of doing nothing.
                    setMoveMode(MoveMode.WANDER);
                    setAnchor(blockPosition());
                    speak(raw.isBlank()
                            ? "What should I look for?"
                            : "I don't know where to find " + raw + ". I'll scout around.");
                } else {
                    clearSeekBlock();
                    setSeekBlock(id);
                    if (wantOverride > 0) mineTask.want = wantOverride;
                    setAnchor(blockPosition());
                    getNavigation().stop();
                    speak("Looking for " + (wantOverride > 0 ? wantOverride + " " : "") + prettyBlockId(id) + ".");
                }
            }
            case SET_NAME -> {
                String n = sanitizeName(target);
                if (!n.isBlank()) {
                    setCustomName(Component.literal(n));
                    setCustomNameVisible(false);
                }
            }
            case SET_SKIN -> setSkin(target == null ? "" : target.trim());
            case FEMININE -> setFeminine(true);
            case MASCULINE -> setFeminine(false);
            case REVIVE -> {
                // Must be the owner, injured, alive, same dimension, non-spectator, and next to the body.
                if (from != null && MultiplayerRules.canRevive(
                        from.getUUID(), ownerUuid, isInjured(), isAlive(),
                        from.level() == level(), from.distanceToSqr(this), from.isSpectator())) {
                    revivePulse();
                }
            }
            case PLAN -> { lastPlanJson = target == null ? "" : target; planner.accept(target, this, tickCount); }
            case CONTINUE -> {
                // Resume whatever was interrupted: a paused AI plan first, then a stuck/paused mining job,
                // then (last resort) the last plan JSON the model gave us.
                if (planner.resume(tickCount)) speak("Continuing the plan.");
                else if (blueprint.exists() && blueprint.paused) { blueprint.resume(); speak("Back to building."); }
                else if (mineTask().running() || mineTask().resume()) speak("Back to work.");
                else if (!lastPlanJson.isBlank() && planner.accept(lastPlanJson, this, tickCount)) speak("Restarting the plan.");
                else speak("There is nothing to continue.");
            }
            case PLANT -> {
                clearSeekBlock();
                clearActiveSkill();
                if (isSleeping()) stopSleeping();
                plantFilter = target == null ? "" : target.toLowerCase(Locale.ROOT).trim().replace("minecraft:", "")
                        .replace(' ', '_').replace("saplings", "sapling");
                plantUntil = level().getGameTime() + 1200;
                setAnchor(blockPosition());
                getNavigation().stop();
            }
            case SURFACE -> {
                clearSeekBlock();
                clearActiveSkill();
                if (isSleeping()) stopSleeping();
                mineTask.beginSurface(getDirection().get2DDataValue());
                setAnchor(blockPosition());
                getNavigation().stop();
                speak("Digging up.");
            }
            case FARM -> {
                clearSeekBlock();      // a running mine task has HIGHER goal priority: without this it starved every job order
                clearActiveSkill();
                if (isSleeping()) stopSleeping();
                farmUntil = level().getGameTime() + 600; setAnchor(blockPosition()); speak("Farming.");
            }
            case FISH -> {
                clearSeekBlock();
                clearActiveSkill();
                if (isSleeping()) stopSleeping();
                fishUntil = level().getGameTime() + 600; setAnchor(blockPosition()); speak("Going fishing.");
            }
            case BUILD -> {
                clearActiveSkill();
                if (isSleeping()) stopSleeping();
                String raw = target == null ? "" : target.trim();
                String name = raw.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_\\-]", "_");
                if (raw.isEmpty()) speak("Build what? Describe it, or open Work > Build.");
                else if (from != null && com.example.companionmod.world.BuildManager.startFromText(from, raw)) {
                    clearSeekBlock();
                    speak("Let me plan that.");
                } else { clearSeekBlock(); buildSchematic = name; setAnchor(blockPosition()); speak("Building " + name + "."); }
            }
            case REMEMBER, FORGET -> { /* handled client-side by CompanionMemory */ }
            default -> { }
        }
    }

    /** Opens the companion's 41-slot inventory if called by its nearby alive owner. */
    public void openInventory(ServerPlayer player) {
        if (player == null || !isOwner(player)) return;
        if (!MultiplayerRules.canOpenOrKeepMenu(
                player.getUUID(), ownerUuid, isAlive() && !isRemoved(),
                player.level() == level(), player.distanceToSqr(this), player.isSpectator())) {
            player.sendOverlayMessage(Component.literal("Move closer to open your companion's inventory."));
            return;
        }
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new CompanionInventoryMenu(id, inv, this),
                Component.literal(getName().getString() + "'s Inventory")));
    }

    /**
     * Emergency stop: cancel every kind of queued or time-boxed work, clear combat, and hold this spot.
     * Unlike STAY, this also forgets the last plan, so CONTINUE cannot bring the cancelled work back.
     */
    public void hardStop() {
        planner.cancel();
        lastPlanJson = "";
        clearSeekBlock();
        clearActiveSkill();
        if (isSleeping()) stopSleeping();
        finishPickup(false);
        farmUntil = 0;
        plantUntil = 0;
        fishUntil = 0;
        clearBuild();
        blueprint.pause();      // STOP pauses the build (blocks stay); "continue" resumes; /cbuild cancel discards
        forcedTarget = null;
        forcedTargetUntil = 0;
        setStance(Stance.PASSIVE);
        setTarget(null);
        getNavigation().stop();
        setMoveMode(MoveMode.STAY);
        setAnchor(blockPosition());
    }

    /**
     * Floating subtitle above the companion's head. The text is synced (never the entity's real name),
     * so the client renderer can animate it rising and fading while the name tag stays untouched.
     */
    public void speak(String text) {
        if (!(level() instanceof ServerLevel)) return;
        if (text == null || text.isBlank()) return;
        this.lastSpokenText = text;
        this.lastSpokenTime = System.currentTimeMillis();
        this.lastSpokenTick = tickCount;
        entityData.set(DATA_SPEECH, text);
        entityData.set(DATA_SPEECH_ID, entityData.get(DATA_SPEECH_ID) + 1);
    }

    public String lastSpokenText() { return lastSpokenText; }
    public int lastSpokenTick() { return lastSpokenTick; }

    // ------------------------------------------------------------------ inventory

    /** True when the dropped item is what the player asked for (empty filter = anything). */
    public boolean matchesPickup(ItemEntity item) {
        return item != null && itemMatchesFilter(pickupFilter(), item.getItem());
    }

    /** Explicit "pick this up" order: walk to the matching dropped item instead of opening the inventory. */
    public void requestPickup(String filter) {
        pickupWasEnabled = isPickupEnabled();          // remember the user's own toggle: an order must not clobber it
        pickupFilter = filter == null ? "" : filter.trim();
        pickupRequested = true;
        setPickupEnabled(true);
        getNavigation().stop();
    }

    /** Ends an explicit pickup order; {@code storedAny} controls whether the companion confirms out loud. */
    public void finishPickup(boolean storedAny) {
        if (pickupRequested && storedAny) {
            speak(pickupFilter.isBlank() ? "Picked up the items."
                    : "Picked up " + pickupFilter.replace('_', ' ') + ".");
        }
        pickupRequested = false;
        pickupFilter = "";
        // Old behaviour force-disabled pickup after EVERY order - so one explicit "pick this up" silently
        // killed the player's standing pickup toggle and items stopped being collected ("sometimes doesn't
        // pick up items"). Only turn it off when it was off before the order.
        if (!pickupWasEnabled) setPickupEnabled(false);
        pickupWasEnabled = false;
    }

    /** True when a dropped item matching the words is on the ground nearby (so "collect" should loot, not mine). */
    private boolean anyMatchingDrops(String filter) {
        if (filter == null || filter.isBlank()) return true;      // bare "pick up" = ground sweep
        for (ItemEntity e : level().getEntitiesOfClass(ItemEntity.class, getBoundingBox().inflate(16),
                x -> x.isAlive() && !x.getItem().isEmpty())) {
            if (itemMatchesFilter(filter, e.getItem())) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ lenient item matching (voice = wheel)

    /**
     * One shared, STT-forgiving matcher for every item filter so a voice order ("pick up golden carrots")
     * finds exactly what the radial wheel's unfiltered pick finds. Lowercase, spaces/dashes become
     * separators, filler words ("pick up some the...") are dropped, plural endings are relaxed, and each
     * remaining word must appear somewhere in the item id ("golden_carrot") or hover name ("Golden Carrot").
     */
    public static boolean itemMatchesFilter(String filter, ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        if (filter == null || filter.isBlank()) return true;
        List<String> tokens = filterTokens(filter);
        if (tokens.isEmpty()) return true;
        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
        String name = stack.getHoverName().getString().toLowerCase(Locale.ROOT);
        for (String token : tokens) {
            if (!wordIn(id, token) && !wordIn(name, token)) return false;
        }
        return true;
    }

    /** Lowercase word tokens of a filter, with filler/command words stripped wherever they appear. */
    private static List<String> filterTokens(String filter) {
        List<String> out = new ArrayList<>();
        for (String raw : filter.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
            if (raw.isBlank() || FILLER_WORDS.contains(raw)) continue;   // "pick up some golden carrots" -> "golden carrots"
            out.add(raw);
        }
        return out;
    }

    private static final Set<String> FILLER_WORDS = Set.of(
            "a", "an", "the", "some", "any", "all", "that", "this", "those", "these", "it", "its", "my", "me",
            "pick", "up", "please", "get", "got", "grab", "take", "takes", "bring", "collect", "loot");

    /** Words that mean "anything usable" when they stand alone. */
    private static final Set<String> FAMILY_WORDS = Set.of(
            "weapon", "tool", "gear", "equipment", "something", "item");

    /** Whole-word or contained match, tolerant of plural endings ("carrots" finds "golden_carrot"). */
    private static boolean wordIn(String haystack, String token) {
        if (haystack.isBlank() || token.isBlank()) return false;
        if (haystack.contains(token)) return true;
        if (token.endsWith("ies") && token.length() > 4
                && haystack.contains(token.substring(0, token.length() - 3) + "y")) return true; // berries -> berry
        if (token.endsWith("s") && token.length() > 3
                && haystack.contains(token.substring(0, token.length() - 1))) return true;       // carrots -> carrot
        return false;
    }

    /**
     * Stores a stack using player-inventory rules: empty matching armor slot first, empty offhand for
     * shields, then stack across hotbar + main inventory, then empty hotbar, then empty main slots.
     */
    public ItemStack store(ItemStack stack) {
        if (stack.isEmpty()) return stack;
        ItemStack rest = stack.copy();
        EquipmentSlot armorSlot = armorSlotFor(rest);
        if (armorSlot != null) {
            int idx = ARMOR_START + armorSlotIndex(armorSlot);
            if (storage.getItem(idx).isEmpty()) {
                storage.setItem(idx, rest.split(rest.getCount()));
                storage.setChanged();
                refreshEquipment();
                return ItemStack.EMPTY;
            }
        }
        if (rest.is(Items.SHIELD) && storage.getItem(OFFHAND_SLOT).isEmpty()) {
            storage.setItem(OFFHAND_SLOT, rest.split(rest.getCount()));
            storage.setChanged();
            refreshEquipment();
            return ItemStack.EMPTY;
        }
        ItemStack left = insertInventory(rest);
        storage.setChanged();
        refreshEquipment();
        return left;
    }

    private ItemStack insertInventory(ItemStack stack) {
        ItemStack rest = stack.copy();
        for (int i = 0; i < INV_SIZE && !rest.isEmpty(); i++) {
            ItemStack in = storage.getItem(i);
            if (!in.isEmpty() && ItemStack.isSameItemSameComponents(in, rest)) {
                int space = Math.min(in.getMaxStackSize(), storage.getMaxStackSize()) - in.getCount();
                if (space > 0) {
                    int count = Math.min(space, rest.getCount());
                    in.grow(count);
                    rest.shrink(count);
                }
            }
        }
        for (int i = HOTBAR_START; i < HOTBAR_START + HOTBAR_SIZE && !rest.isEmpty(); i++) {
            if (storage.getItem(i).isEmpty()) {
                int count = Math.min(rest.getCount(), rest.getMaxStackSize());
                storage.setItem(i, rest.split(count));
            }
        }
        for (int i = MAIN_START; i < MAIN_START + MAIN_SIZE && !rest.isEmpty(); i++) {
            if (storage.getItem(i).isEmpty()) {
                int count = Math.min(rest.getCount(), rest.getMaxStackSize());
                storage.setItem(i, rest.split(count));
            }
        }
        return rest;
    }

    /** Sweeps up dropped items around the companion (used by LOOT and the seek goal's mining). */
    public void collectNearbyItems() {
        if (!(level() instanceof ServerLevel)) return;
        List<ItemEntity> items = level().getEntitiesOfClass(ItemEntity.class, getBoundingBox().inflate(10),
                e -> e.isAlive() && !e.getItem().isEmpty() && matchesPickup(e));
        for (ItemEntity item : items) storeItem(item);
    }

    /** Stores a single dropped item; returns true when the whole stack fitted. */
    public boolean storeItem(ItemEntity item) {
        if (item == null || item.getItem().isEmpty()) return false;
        ItemStack rest = store(item.getItem());
        if (rest.isEmpty()) { item.discard(); return true; }
        item.setItem(rest);
        return false;
    }

    private void dropOneItem() {
        for (int i = 0; i < storage.getContainerSize(); i++) {
            ItemStack stack = storage.getItem(i);
            if (stack.isEmpty()) continue;
            ItemStack one = storage.removeItem(i, 1);
            ItemEntity drop = new ItemEntity(level(), getX(), getY() + 1.1, getZ(), one);
            drop.setDeltaMovement(random.nextGaussian() * 0.08, 0.25, random.nextGaussian() * 0.08);
            level().addFreshEntity(drop);
            return;
        }
    }

    /** Mirrors armor, the selected hotbar slot, and offhand onto real equipment slots. */
    public void refreshEquipment() {
        if (level().isClientSide()) return;
        for (int i = 0; i < ARMOR_SLOTS.length; i++) {
            EquipmentSlot slot = ARMOR_SLOTS[i];
            ItemStack want = storage.getItem(ARMOR_START + i);
            ItemStack current = getItemBySlot(slot);
            if (!want.isEmpty() && isValidArmor(want, slot)) {
                if (!ItemStack.matches(current, want)) setItemSlot(slot, want.copy());
            } else if (!current.isEmpty()) setItemSlot(slot, ItemStack.EMPTY);
        }
        // Never replace hand stacks mid-use, or LivingEntity.completeUsingItem() cancels eating.
        if (!isUsingItem()) {
            ItemStack main = storage.getItem(Math.floorMod(selectedHotbarSlot, HOTBAR_SIZE));
            if (!ItemStack.matches(getMainHandItem(), main)) setItemSlot(EquipmentSlot.MAINHAND, main.copy());
            ItemStack off = storage.getItem(OFFHAND_SLOT);
            if (!ItemStack.matches(getOffhandItem(), off)) setItemSlot(EquipmentSlot.OFFHAND, off.copy());
        }
    }

    private static int armorSlotIndex(EquipmentSlot slot) {
        return switch (slot) {
            case HEAD -> 0;
            case CHEST -> 1;
            case LEGS -> 2;
            case FEET -> 3;
            default -> -1;
        };
    }

    private static EquipmentSlot armorSlotFor(ItemStack stack) {
        Equippable e = stack.get(net.minecraft.core.component.DataComponents.EQUIPPABLE);
        if (e == null) return null;
        return switch (e.slot()) {
            case HEAD, CHEST, LEGS, FEET -> e.slot();
            default -> null;
        };
    }

    private static boolean isValidArmor(ItemStack stack, EquipmentSlot slot) {
        Equippable e = stack.get(net.minecraft.core.component.DataComponents.EQUIPPABLE);
        return e != null && e.slot() == slot;
    }

    private static boolean isTool(ItemStack stack) {
        return CompanionTools.isDedicatedTool(stack);
    }

    // ------------------------------------------------------------------ injured / revive

    /** Lethal damage converts into the downed state instead of death (first time only). */
    private void injure(DamageSource source) {
        stopUsingItem();
        hotbarBeforeEating = -1;
        this.injurySource = source;
        this.injuredLeftTicks = 20 * REVIVE_SECONDS;
        this.reviveProgress = 0f;
        this.lastRevivePulse = 0;
        entityData.set(DATA_INJURED, 1);
        entityData.set(DATA_REVIVE, 0f);
        entityData.set(DATA_INJURED_LEFT, injuredLeftTicks);
        setHealth(1.0f);
        forcedTarget = null;
        setTarget(null);
        clearSeekBlock();
        clearActiveSkill();
        if (isSleeping()) stopSleeping();
        pickupRequested = false;
        pickupFilter = "";
        setPickupEnabled(false);
        if (isSitting()) setMoveMode(MoveMode.STAY);
        getNavigation().stop();
        speak("I'm down! Hold right click on me to revive me!");
        makeMobsForgetMe();
    }

    /** Called from the REVIVE order while the player holds right mouse button on the companion. */
    public void revivePulse() {
        if (!isInjured() || isDeadOrDying()) return;
        lastRevivePulse = System.currentTimeMillis();
    }

    /** Revives the companion (used by the revive command for testing and by the revive timer). */
    public void revive() {
        if (isDeadOrDying() || isRemoved()) return;   // reviving a fully-died body corrupted the death state and crashed
        entityData.set(DATA_INJURED, 0);
        entityData.set(DATA_REVIVE, 0f);
        entityData.set(DATA_INJURED_LEFT, 0);
        reviveProgress = 0f;
        setHealth(getMaxHealth());
        if (foodData.getFoodLevel() < 6) {
            foodData.setFoodLevel(6);
            lastSyncedFood = 6;
            entityData.set(DATA_FOOD, 6);
        }
        setPose(Pose.STANDING);
        speak("Thanks, I'm back on my feet!");
    }

    /** The 60 s revive window ran out: drop the gear and really die. */
    private void bleedOut() {
        if (forceDeath || isRemoved()) return;      // never re-enter: a half-committed death used to re-run die() every tick
        speak("I'm fading...");
        dropStorageAndClear();
        forceDeath = true;
        // Downed flow is OVER: clearing the flag stops the per-tick injured branch (which re-entered
        // bleedOut forever) and disables revive input on the client and server.
        entityData.set(DATA_INJURED, 0);
        entityData.set(DATA_REVIVE, 0f);
        entityData.set(DATA_INJURED_LEFT, 0);
        reviveProgress = 0f;
        injuredLeftTicks = 0;
        setHealth(0f);                             // real death: isAlive()==false -> vanilla tickDeath advances and removes us
        die(injurySource != null ? injurySource : level().damageSources().generic());
    }

    public boolean isReviving() {
        return isInjured() && System.currentTimeMillis() - lastRevivePulse < 700;
    }

    // ------------------------------------------------------------------ PlanActions (AI plan execution)

    /** Accepts a plan (JSON from the client or a subcommand). Returns true if a plan was started. */
    public boolean plan(String json) {
        return planner.accept(json, this, tickCount);
    }

    @Override public Player planOwner() { return getOwner(); }

    @Override
    public void planCommand(CompanionCommand cmd, String arg) {
        applyingPlanStep = true;
        try {
            ServerPlayer owner = getOwner() instanceof ServerPlayer sp ? sp : null;
            applyCommand(cmd, owner, arg);
        } finally {
            applyingPlanStep = false;
        }
    }

    @Override public void planSay(String text) { speak(text); }
    @Override public boolean planSeekActive() { return !seekBlock().isBlank(); }
    /** Explicit amount from the goal text ("bring me 12 iron ore"): overrides the default 16 (diamonds 6). */
    @Override public void planSeekCount(int count) { if (count > 0) mineTask.want = Math.min(64, count); }
    @Override public boolean planPlantActive() { return plantUntil > level().getGameTime(); }
    @Override public boolean planSkillActive() { return activeSkill != null; }
    @Override public boolean planPickupActive() { return isPickupRequested() || isPickupEnabled(); }
    @Override public boolean planFighting() { LivingEntity t = getTarget(); return t != null && t.isAlive(); }
    @Override public boolean planPaused() { return BrainRules.shouldPausePlanForDrive(brain.currentDrive()); }
    @Override public boolean planPlayerHold() { return isSitting() || moveMode() == MoveMode.STAY; }

    // ------------------------------------------------------------------ targeting (called by CompanionTargetGoal)

    public boolean canAttackEntity(LivingEntity e, Player owner) {
        if (e == null || !e.isAlive()) return false;
        boolean targetIsSelf = e == this;
        boolean targetIsOwner = e == owner || (ownerUuid != null && ownerUuid.equals(e.getUUID()));
        boolean targetIsCompanion = e instanceof CompanionEntity;
        boolean targetIsPlayer = e instanceof Player;
        boolean creativeOrSpectator = e instanceof Player p && (p.isCreative() || p.isSpectator());
        boolean pvpEnabled = level() instanceof ServerLevel sl
                && Boolean.TRUE.equals(sl.getGameRules().get(GameRules.PVP));
        ServerPlayer serverOwner = getOnlineOwner();

        boolean ownedByOwner = false;
        boolean tamedByOther = false;
        boolean ownerCanHarmTarget = false;

        if (e instanceof OwnableEntity ownable) {
            var ref = ownable.getOwnerReference();
            if (ref != null) {
                UUID petOwner = ref.getUUID();
                if (ownerUuid != null && ownerUuid.equals(petOwner)) {
                    ownedByOwner = true;
                } else if (petOwner != null) {
                    tamedByOther = true;
                    if (pvpEnabled && serverOwner != null && level() instanceof ServerLevel sl && sl.getServer() != null) {
                        ServerPlayer otherOwner = sl.getServer().getPlayerList().getPlayer(petOwner);
                        ownerCanHarmTarget = otherOwner != null && serverOwner.canHarmPlayer(otherOwner);
                    }
                }
            }
        }
        if (e instanceof ServerPlayer sp && pvpEnabled && serverOwner != null) {
            ownerCanHarmTarget = serverOwner.canHarmPlayer(sp);
        }

        return MultiplayerRules.canCompanionTargetEntity(
                targetIsSelf, targetIsOwner, targetIsCompanion, targetIsPlayer,
                creativeOrSpectator, ownedByOwner, tamedByOther, pvpEnabled, ownerCanHarmTarget);
    }

    public boolean isValidTarget(LivingEntity e, Player owner) {
        return e instanceof Enemy && canAttackEntity(e, owner);
    }

    /** Resolves "attack this creeper" style orders. Accepts a mob name, entity id, or "nearest". */
    private LivingEntity findTarget(Player owner, String rawTarget) {
        if (owner == null) return null;
        String wanted = rawTarget == null ? "" : rawTarget.toLowerCase(Locale.ROOT).trim()
                .replace("the ", "").replace("a ", "").replace("an ", "").trim();
        if (wanted.isEmpty() || wanted.equals("nearest") || wanted.equals("closest") || wanted.equals("enemy"))
            return pickAttackTarget(owner);

        double radius = 40.0;
        List<LivingEntity> candidates = level().getEntitiesOfClass(LivingEntity.class,
                owner.getBoundingBox().inflate(radius), e -> canAttackEntity(e, owner));
        LivingEntity best = null;
        double bestD = Double.MAX_VALUE;
        for (LivingEntity e : candidates) {
            String id = EntityType.getKey(e.getType()).getPath();
            String typeName = e.getType().getDescription().getString().toLowerCase(Locale.ROOT);
            String customName = e.getName().getString().toLowerCase(Locale.ROOT);
            boolean match = wanted.equals(id) || wanted.equals(typeName)
                    || typeName.contains(wanted) || id.contains(wanted) || customName.contains(wanted);
            if (!match) continue;
            double d = owner.distanceToSqr(e);
            if (d < bestD) { bestD = d; best = e; }
        }
        return best;
    }

    /** Picks what to fight right now, or null. Order: explicit order > who hurt owner > what owner hit > who hurt me > nearby threats. */
    public LivingEntity chooseTarget() {
        Player owner = getOwner();
        if (isSitting() || stance() == Stance.PASSIVE || isInjured()) return null;
        if (forcedTarget != null && (!forcedTarget.isAlive() || tickCount > forcedTargetUntil)) forcedTarget = null;
        if (forcedTarget != null) return forcedTarget;
        // Combat chaining: right after a kill keep fighting instead of walking back to the owner first.
        boolean combatChain = tickCount - lastKillAt < 200;
        if (owner != null) {
            LivingEntity a = owner.getLastHurtByMob();
            if (a != null && owner.tickCount - owner.getLastHurtByMobTimestamp() < 200 && isValidTarget(a, owner) && visibleOrAggro(a, owner)) return a;
            LivingEntity b = owner.getLastHurtMob();
            // Explicit hit = order to help: no LOS/aggro requirement (creepers and other calm mobs never
            // retaliate, which made "I hit it, you help" silently fail), just a sane chase range.
            if (b != null && owner.tickCount - owner.getLastHurtMobTimestamp() < 200
                    && isValidTarget(b, owner) && owner.distanceToSqr(b) < 30 * 30) return b;
        }
        LivingEntity c = getLastHurtByMob();
        if (c != null && canAttackEntity(c, owner) && !(c instanceof Player) && visibleOrAggro(c, owner)) return c;

        boolean mining = mineTask().running();
        // While a mining job is running, only an adjacent threat interrupts it (a far zombie must not stall the dig).
        double r = mining ? 4 : (combatChain ? 24 : (stance() == Stance.GUARD ? 16 : 6));
        var centre = combatChain ? this
                : ((owner != null && moveMode() == MoveMode.FOLLOW) ? owner : this);
        List<LivingEntity> near = level().getEntitiesOfClass(LivingEntity.class, centre.getBoundingBox().inflate(r),
                e -> isValidTarget(e, owner) && distanceToSqr(e) < (mining ? 8 * 8 : 28 * 28));
        LivingEntity best = null;
        double bestD = Double.MAX_VALUE;
        for (LivingEntity e : near) {
            Mob asMob = e instanceof Mob m ? m : null;
            // DEFENSIVE only reacts to mobs that are actually coming for us or the owner - unless we just
            // killed something and the next hostile is standing right there (chain the fight).
            if (stance() == Stance.DEFENSIVE && !combatChain && asMob != null && asMob.getTarget() != owner && asMob.getTarget() != this) continue;
            // No attacking through walls: a mob we cannot see only counts if it is already fighting the owner,
            // or (when aggressive) fighting the companion itself. Everything else must be visible. Closer wins.
            if (!getSensing().hasLineOfSight(e)) {
                boolean aggroOnOwner = owner != null && asMob != null && asMob.getTarget() == owner;
                boolean aggroOnSelf = asMob != null && asMob.getTarget() == this;
                if (!aggroOnOwner && !(aggroOnSelf && stance() == Stance.GUARD)) continue;
            }
            double d = distanceToSqr(e);
            if (d < bestD) { bestD = d; best = e; }
        }
        return best;
    }

    /** Wall-hack gate: a mob we cannot see only counts when it is already fighting the companion or the owner. */
    private boolean visibleOrAggro(LivingEntity e, Player owner) {
        if (getSensing().hasLineOfSight(e)) return true;
        if (e instanceof Mob m) return m.getTarget() == this || (owner != null && m.getTarget() == owner);
        return false;
    }

    /** True for the target the player explicitly ordered (kept through walls while it stays reachable). */
    public boolean isForced(LivingEntity e) { return e != null && e == forcedTarget; }

    /** Enemy the owner is looking at, else the enemy nearest to the owner. */
    private LivingEntity pickAttackTarget(Player owner) {
        List<LivingEntity> enemies = level().getEntitiesOfClass(LivingEntity.class, owner.getBoundingBox().inflate(24), e -> isValidTarget(e, owner));
        Vec3 eye = owner.getEyePosition(), look = owner.getLookAngle();
        LivingEntity best = null;
        double bestDot = 0.93;
        for (LivingEntity e : enemies) {
            double dot = look.dot(e.getEyePosition().subtract(eye).normalize());
            if (dot > bestDot) { bestDot = dot; best = e; }
        }
        if (best != null) return best;
        double bestD = Double.MAX_VALUE;
        for (LivingEntity e : enemies) { double d = owner.distanceToSqr(e); if (d < bestD) { bestD = d; best = e; } }
        return best;
    }

    @Override
    public void setTarget(LivingEntity target) {
        if (target != null && target != getTarget()) {
            targetSinceTick = tickCount;
            if (!level().isClientSide()) equipBestWeapon();
        }
        super.setTarget(target);
    }

    private void equipBestWeapon() {
        if (isUsingItem()) return;
        int sword = CompanionTools.bestSwordIndex(storage);
        if (sword >= 0) selectOrSwapToHotbar(sword);
    }

    /**
     * Hostile mobs only smell players by default. The companion claims monsters that it can see and that have
     * no target yet. In GUARD mode it also STEALS monsters that already picked the owner when it stands closer
     * than the owner - "guarding" must mean the guard takes the hits, and that is exactly why the old version
     * (no-target claims only, every 2 s) let every aggro'd zombie walk straight past the companion to the player.
     * Their own retargeting still wins whenever a fight changes, and a downed/resting companion is left alone.
     */
    public void aggroMonsters() {
        if (isInjured() || isSitting() || stance() == Stance.PASSIVE) return;
        if (!(level() instanceof ServerLevel level)) return;
        Player owner = getOwner();
        boolean guard = stance() == Stance.GUARD || stance() == Stance.DEFENSIVE;
        int claimed = 0;
        for (Monster m : level.getEntitiesOfClass(Monster.class, getBoundingBox().inflate(16), e -> e.isAlive())) {
            LivingEntity cur = m.getTarget();
            boolean claim;
            if (cur == null) {
                // LOS-gated claims missed the point-blank corner case (zombie standing beside the companion
                // around a tunnel corner, caching a FALSE line of sight, standing there 'chilling' - user
                // screenshot). Within 4 blocks a monster doesn't need line of sight to aggro; it will path.
                claim = distanceToSqr(m) < 16 || m.getSensing().hasLineOfSight(this);
            } else if (cur == this) {
                claim = false;
            } else if (guard && owner != null && cur == owner) {
                // GUARD = INTERCEPT: the old "only when closer than the owner" rule failed whenever the owner
                // stood near their guarding companion (the usual case!) - mobs kept chasing the owner and
                // 'refused to attack the companion' (user report). GUARD now always takes over the owner's
                // attackers; DEFENSIVE keeps the distance rule (joins only when closer).
                claim = stance() == Stance.GUARD || distanceToSqr(m) < owner.distanceToSqr(m);
            } else {
                // Stale far target: only steal if allowed by multiplayer aggro rules (never ping-pong companions or steal close fights).
                claim = MultiplayerRules.shouldClaimMonsterTarget(
                        cur == this,
                        owner != null && cur == owner,
                        cur instanceof CompanionEntity,
                        cur instanceof Player,
                        stance() == Stance.GUARD,
                        distanceToSqr(m),
                        cur.distanceToSqr(m));
            }
            if (!claim) continue;
            m.setTarget(this);
            if (++claimed >= 6) break;            // never pull a whole cave onto the companion in one pass
        }
    }

    /** Settings state (client reads synced entity data; server syncs via CHUNKS command). */
    public boolean forceChunks() { return entityData.get(DATA_KEEP_CHUNKS) != 0; }

    public void refreshChunkTicket() { updateChunkTicket(); }

    /** Keeps the companion's chunk entity-ticking via a persisted custom TicketType. */
    private void updateChunkTicket() {
        if (!(level() instanceof ServerLevel level)) return;
        if (keepChunkLoaded) CompanionChunkTickets.update(level, getUUID(), chunkPosition());
        else CompanionChunkTickets.releaseOrPurge(level, getUUID(), chunkPosition());
    }

    /** Farthest recent trail position at least 5 blocks away: the 'backtrack' destination, or null. */
    private BlockPos farthestTrailBack() {
        BlockPos best = null;
        double bestD = 25.0;
        for (BlockPos p : recentTrail) {
            double d = distanceToSqr(Vec3.atCenterOf(p));
            if (d >= bestD) { bestD = d; best = p; }
        }
        return best;
    }

    /** Autonomous recovery: re-open the paused job with fresh transient state and a rotated heading. */
    private void autoResumeOtherWay(String line) {
        mineTask.resume();
        mineTask.serial++;                                              // goal drops stale walks/breaks/counters
        mineTask.dirData = Direction.from2DDataValue(mineTask.dirData).getClockWise().get2DDataValue();
        speak(line);
    }

    @Override
    public void remove(net.minecraft.world.entity.Entity.RemovalReason reason) {
        // Release ONLY on permanent removal or dimension change; UNLOADED_TO_CHUNK preserves the persisted ticket.
        if ((reason.shouldDestroy() || reason == RemovalReason.CHANGED_DIMENSION)
                && level() instanceof ServerLevel sl) {
            CompanionChunkTickets.releaseOrPurge(sl, getUUID(), chunkPosition());
        }
        super.remove(reason);
    }

    /** Uses block tags plus actual destroy speed, then immediately syncs the held stack. */
    public void equipBestToolFor(net.minecraft.world.level.block.state.BlockState state) {
        if (isUsingItem()) return;
        int bestSlot = CompanionTools.bestToolIndex(storage, state);
        if (bestSlot < 0) {
            for (int i = 0; i < HOTBAR_SIZE; i++) {
                if (storage.getItem(i).isEmpty()) { setSelectedHotbarSlot(i); break; }
            }
            // Bare-hand mining is ~10x slower: nudge the player to put a tool in the bag (throttled).
            if (state.getDestroySpeed(level(), blockPosition()) > 1.0f && tickCount - lastNoToolNudge > 6000) {
                lastNoToolNudge = tickCount;
                String tool = state.is(net.minecraft.tags.BlockTags.MINEABLE_WITH_PICKAXE) ? "pickaxe"
                        : state.is(net.minecraft.tags.BlockTags.MINEABLE_WITH_SHOVEL) ? "shovel"
                        : state.is(net.minecraft.tags.BlockTags.MINEABLE_WITH_AXE) ? "axe" : "tool";
                speak("Mining bare-handed is slow - give me a " + tool + " in my bag.");
            }
            return;
        }
        selectOrSwapToHotbar(bestSlot);
    }

    /** Whether the inventory or offhand still holds at least one torch. */
    public boolean hasTorches() {
        if (storage.getItem(OFFHAND_SLOT).is(Items.TORCH)) return true;
        for (int i = 0; i < INV_SIZE; i++) {
            if (storage.getItem(i).is(Items.TORCH)) return true;
        }
        return false;
    }

    /** Places a torch from the inventory at a free adjacent floor cell using real player placement rules. */
    public boolean placeTorch() {
        if (!(level() instanceof ServerLevel level)) return false;
        if (level.getMaxLocalRawBrightness(blockPosition()) >= 9) return false;   // bright enough already
        int slot = storage.getItem(OFFHAND_SLOT).is(Items.TORCH) ? OFFHAND_SLOT : -1;
        if (slot < 0) {
            for (int i = 0; i < INV_SIZE; i++) {
                if (storage.getItem(i).is(Items.TORCH)) { slot = i; break; }
            }
        }
        if (slot < 0) return false;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                BlockPos torchPos = blockPosition().offset(dx, 0, dz);
                BlockPos floor = torchPos.below();
                if (!level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)) continue;
                if (!level.getBlockState(torchPos).isAir() || !level.getBlockState(torchPos.above()).isAir()) continue;
                if (PlayerActor.placeBlockFromSlot(level, this, slot, torchPos)) return true;
            }
        }
        return false;
    }

    /** "equip pickaxe" -> holds the best matching item from hotbar first, then main inventory. */
    private void equipByName(String raw) {
        String want = raw == null ? "" : raw.toLowerCase(Locale.ROOT).trim().replaceAll("[^a-z0-9]+", " ").trim();
        List<String> tokens = new ArrayList<>();
        for (String w : want.split(" ")) {
            if (w.isBlank() || w.equals("my") || w.equals("the") || w.equals("a") || w.equals("an")
                    || w.equals("some") || w.equals("any")) continue;
            tokens.add(w);
        }
        boolean catchAll = tokens.isEmpty() || (tokens.size() == 1 && FAMILY_WORDS.contains(tokens.get(0)));
        int slot = pickEquippable(HOTBAR_START, HOTBAR_SIZE, tokens, catchAll);
        if (slot < 0) slot = pickEquippable(MAIN_START, MAIN_SIZE, tokens, catchAll);
        if (slot >= 0) {
            int held = selectOrSwapToHotbar(slot);
            speak("Equipped the " + storage.getItem(held).getHoverName().getString() + ".");
        } else {
            sayNoTool(want);
        }
    }

    /** Scores every candidate: an exact word match beats a substring match; synonyms keep fuzzy STT working. */
    private int pickEquippable(int from, int count, List<String> tokens, boolean catchAll) {
        int best = -1, bestScore = 0;
        for (int i = 0; i < count; i++) {
            ItemStack s = storage.getItem(from + i);
            if (s.isEmpty()) continue;
            if (catchAll) return from + i;                  // generic "equip": first non-empty slot
            String id = BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
            String name = s.getHoverName().getString().toLowerCase(Locale.ROOT);
            int score = 0;
            for (String t : tokens) {
                int sc = Math.max(idWordScore(id, t), nameWordScore(name, t));
                if (sc == 0) sc = synonymIn(id, t) ? 1 : 0;
                score = Math.max(score, sc);
            }
            if (score > bestScore) { bestScore = score; best = from + i; }
        }
        return bestScore > 0 ? best : -1;
    }

    /** 3 when the token is a whole word in the id ("axe" matches "iron_axe" but not "pickaxe"), 1 on a bare substring. */
    private static int idWordScore(String haystack, String token) {
        for (String w : haystack.split("[^a-z0-9]+")) if (w.equals(token)) return 3;
        return haystack.contains(token) ? 1 : 0;
    }

    /** Same for the displayed name; a name word match scores slightly under an id word match. */
    private static int nameWordScore(String haystack, String token) {
        for (String w : haystack.split("[^a-z0-9]+")) if (w.equals(token)) return 2;
        return haystack.contains(token) ? 1 : 0;
    }

    /** Family keywords: "axe" shouldn't grab a pickaxe, but "weapon" covers swords, axes and tridents. */
    private static boolean synonymIn(String id, String token) {
        if (token.startsWith("pick")) return id.contains("pickaxe");
        if (token.equals("shovel") || token.equals("spade")) return id.contains("shovel");
        if (token.equals("hatchet")) return id.contains("axe");
        if (token.equals("weapon") || token.equals("blade") || token.equals("arms"))
            return id.contains("sword") || id.contains("axe") || id.contains("trident") || id.contains("mace");
        if (token.equals("hoe") || token.equals("hoes")) return id.contains("hoe");
        return false;
    }

    private void sayNoTool(String want) {
        speak(want.isBlank() ? "My bag has no tools." : "I don't have " + want.replace('_', ' ') + " in my bag.");
    }

    // ------------------------------------------------------------------ block seeking helpers

    /** Converts "some wood", "diamonds", "oak planks"... into a block id (or family id), or "" when unknown. */
    public static String normalizeBlockId(String raw) {
        if (raw == null) return "";
        String s = raw.toLowerCase(Locale.ROOT).trim().replace(' ', '_').replace('-', '_');
        s = s.replaceAll("^(some|any|all|a|an|the|me|my|of|_)+", "");
        int ns = s.indexOf(':');
        if (ns >= 0) s = s.substring(ns + 1);                    // any namespace: a bare path resolves in every namespace
        s = BLOCK_ALIASES.getOrDefault(s, s);
        if (isBlock(s)) return s;
        if (s.endsWith("s") && s.length() > 3) {                 // plurals: stones -> stone, logs -> log
            String t = s.substring(0, s.length() - 1);
            if (isBlock(t) || FAMILY_IDS.contains(t)) return t;
        }
        return FAMILY_IDS.contains(s) ? s : "";
    }

    /** True for any registered block id - vanilla or modded. A bare path ("zanite_ore") is matched in EVERY
     *  namespace: Identifier.tryParse defaults an unqualified name to minecraft, which would miss aether's. */
    private static boolean isBlock(String id) {
        if (id == null || id.isEmpty()) return false;
        if (id.indexOf(':') >= 0) {
            Identifier loc = Identifier.tryParse(id);
            return loc != null && BuiltInRegistries.BLOCK.containsKey(loc);
        }
        Identifier vanilla = Identifier.tryParse("minecraft:" + id);
        if (vanilla != null && BuiltInRegistries.BLOCK.containsKey(vanilla)) return true;
        for (Identifier loc : BuiltInRegistries.BLOCK.keySet()) {
            if (loc.getPath().equals(id)) return true;
        }
        return false;
    }

    public static String prettyBlockId(String id) {
        if (id == null || id.isBlank()) return "that block";
        String s = id;
        int ns = s.indexOf(':');
        if (ns >= 0) s = s.substring(ns + 1);
        return switch (s) {
            case "log", "wood" -> "wood";
            case "planks", "plank" -> "planks";
            case "leaves" -> "leaves";
            case "wool" -> "wool";
            default -> {
                if (s.startsWith("deepslate_")) s = s.substring(10);
                yield s.replace('_', ' ');
            }
        };
    }

    // ------------------------------------------------------------------ movement helpers

    /** Puts the companion on a free, solid, dry spot near {@code to}. Falls back to the exact owner position. */
    public void teleportNear(LivingEntity to) {
        Vec3 from = position();
        BlockPos base = to.blockPosition();
        ServerLevel sl = level() instanceof ServerLevel s ? s : null;
        for (int dy : new int[]{0, 1, -1}) {
            for (int i = 0; i < 8; i++) {
                int dx = random.nextIntBetweenInclusive(-3, 3), dz = random.nextIntBetweenInclusive(-3, 3);
                if (Math.abs(dx) < 2 && Math.abs(dz) < 2) continue;
                BlockPos p = base.offset(dx, dy, dz);
                if (!level().getFluidState(p).isEmpty() || !level().getFluidState(p.below()).isEmpty()) continue;
                if (!level().getBlockState(p.below()).isFaceSturdy(level(), p.below(), Direction.UP)) continue;
                if (sl != null && ObstacleSkills.isHazardFloor(sl, p.below())) continue;
                if (!level().noCollision(this, getBoundingBox().move(p.getX() + 0.5 - getX(), p.getY() - getY(), p.getZ() + 0.5 - getZ()))) continue;
                setPos(p.getX() + 0.5, p.getY(), p.getZ() + 0.5);
                afterTeleport(from);
                return;
            }
        }
        setPos(to.getX(), to.getY(), to.getZ());
        afterTeleport(from);
    }

    /** Cross-dimension catch-up teleport to {@code owner}. */
    public void teleportToOwnerDimension(ServerPlayer owner) {
        if (owner == null || !(owner.level() instanceof ServerLevel dest)) return;
        Vec3 spot = owner.position();
        BlockPos base = owner.blockPosition();
        outer:
        for (int dy : new int[]{0, 1, -1}) {
            for (int i = 0; i < 8; i++) {
                int dx = random.nextIntBetweenInclusive(-3, 3), dz = random.nextIntBetweenInclusive(-3, 3);
                if (Math.abs(dx) < 2 && Math.abs(dz) < 2) continue;
                BlockPos p = base.offset(dx, dy, dz);
                if (!dest.getFluidState(p).isEmpty() || !dest.getFluidState(p.below()).isEmpty()) continue;
                if (!dest.getBlockState(p.below()).isFaceSturdy(dest, p.below(), Direction.UP)) continue;
                if (ObstacleSkills.isHazardFloor(dest, p.below())) continue;
                if (!dest.noCollision(this, getBoundingBox().move(p.getX() + 0.5 - getX(), p.getY() - getY(), p.getZ() + 0.5 - getZ()))) continue;
                spot = new Vec3(p.getX() + 0.5, p.getY(), p.getZ() + 0.5);
                break outer;
            }
        }
        if (level() instanceof ServerLevel sl) {
            CompanionChunkTickets.releaseOrPurge(sl, getUUID(), chunkPosition());
        }
        getNavigation().stop();
        resetFallDistance();
        Entity moved = this.teleport(new TeleportTransition(dest, spot, Vec3.ZERO, getYRot(), getXRot(), TeleportTransition.DO_NOTHING));
        if (moved instanceof CompanionEntity c && c.level() instanceof ServerLevel newLevel) {
            c.setAnchor(c.blockPosition());
            if (c.ownerUuid != null) {
                CompanionRegistry.set(newLevel.getServer(), c.ownerUuid, c.getUUID());
                com.example.companionmod.registry.ModContent.clearLookupMiss(c.ownerUuid);
            }
            if (c.keepChunkLoaded) {
                CompanionChunkTickets.update(newLevel, c.getUUID(), c.chunkPosition());
            }
        }
    }

    /** Shared tail of a teleport: stop pathing, reset fall damage, and play the enderman poof at both ends. */
    private void afterTeleport(Vec3 from) {
        getNavigation().stop();
        resetFallDistance();
        if (!(level() instanceof ServerLevel server)) return;
        Vec3 to = position();
        server.playSound(null, from.x, from.y, from.z, SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.9f, 1.0f);
        server.playSound(null, to.x, to.y, to.z, SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.9f, 1.2f);
        server.sendParticles(ParticleTypes.PORTAL, from.x, from.y + 0.9, from.z, 24, 0.3, 0.6, 0.3, 0.15);
        server.sendParticles(ParticleTypes.PORTAL, to.x, to.y + 0.9, to.z, 24, 0.3, 0.6, 0.3, 0.15);
    }

    // ------------------------------------------------------------------ hunger, eating, combat rules

    public int attackCooldownTicks() {
        return HungerRules.attackCooldownTicks(getAttributeValue(Attributes.ATTACK_SPEED));
    }

    @Override
    public void jumpFromGround() {
        super.jumpFromGround();
        addFoodExhaustion(isSprinting() ? 0.2f : 0.05f);
    }

    @Override
    public boolean doHurtTarget(ServerLevel level, Entity target) {
        boolean hit = super.doHurtTarget(level, target);
        if (hit) {
            addFoodExhaustion(0.1f);
            ItemStack main = getMainHandItem();
            storage.setItem(Math.floorMod(selectedHotbarSlot, HOTBAR_SIZE), main.isEmpty() ? ItemStack.EMPTY : main.copy());
            storage.setChanged();
        }
        return hit;
    }

    private void tickHunger(ServerLevel level) {
        if (!moveTracked) {
            lastMoveX = getX();
            lastMoveZ = getZ();
            moveTracked = true;
        } else {
            double dx = getX() - lastMoveX, dz = getZ() - lastMoveZ;
            lastMoveX = getX();
            lastMoveZ = getZ();
            float dist = (float) Math.sqrt(dx * dx + dz * dz);
            if (dist > 0.01f && dist < 4.0f) {
                if (isInWater()) addFoodExhaustion(0.01f * dist);
                else if (isSprinting()) addFoodExhaustion(0.1f * dist);
            }
        }
        if (isInjured() || isDeadOrDying()) return;

        HungerRules.DifficultyMode diff = switch (level.getDifficulty()) {
            case PEACEFUL -> HungerRules.DifficultyMode.PEACEFUL;
            case EASY -> HungerRules.DifficultyMode.EASY;
            case NORMAL -> HungerRules.DifficultyMode.NORMAL;
            case HARD -> HungerRules.DifficultyMode.HARD;
        };
        boolean natRegen = Boolean.TRUE.equals(level.getGameRules().get(GameRules.NATURAL_HEALTH_REGENERATION));
        HungerRules.TickResult res = HungerRules.step(new HungerRules.TickInput(
                foodData.getFoodLevel(), foodData.getSaturationLevel(), foodExhaustion, foodTickTimer,
                getHealth(), getMaxHealth(), natRegen, diff));

        foodData.setFoodLevel(res.foodLevel());
        foodData.setSaturation(res.saturation());
        foodExhaustion = res.exhaustion();
        foodTickTimer = res.tickTimer();
        if (res.healAmount() > 0f) heal(res.healAmount());
        if (res.starveDamage() > 0f) hurtServer(level, level.damageSources().starve(), res.starveDamage());

        if (res.foodLevel() != lastSyncedFood) {
            lastSyncedFood = res.foodLevel();
            entityData.set(DATA_FOOD, lastSyncedFood);
        }
    }

    public boolean tryStartEating(boolean manual) {
        if (isInjured() || isUsingItem()) return false;
        int slot = CompanionTools.bestFoodIndex(storage, foodData.getFoodLevel() <= 6 || manual);
        if (slot < 0) return false;
        ItemStack foodStack = storage.getItem(slot);
        FoodProperties fp = foodStack.get(DataComponents.FOOD);
        if (fp == null) return false;
        if (!foodData.needsFood() && !fp.canAlwaysEat()) return false;

        if (slot == OFFHAND_SLOT) {
            hotbarBeforeEating = -1;
            setItemSlot(EquipmentSlot.OFFHAND, foodStack.copy());
            startUsingItem(InteractionHand.OFF_HAND);
        } else {
            hotbarBeforeEating = selectedHotbarSlot;
            selectOrSwapToHotbar(slot);
            setItemSlot(EquipmentSlot.MAINHAND, storage.getItem(selectedHotbarSlot).copy());
            startUsingItem(InteractionHand.MAIN_HAND);
        }
        return true;
    }

    @Override
    protected void completeUsingItem() {
        InteractionHand hand = getUsedItemHand();
        ItemStack before = getUseItem();
        FoodProperties fp = before.isEmpty() ? null : before.get(DataComponents.FOOD);
        super.completeUsingItem();
        if (level().isClientSide()) return;
        if (fp != null) {
            foodData.eat(fp);
            lastSyncedFood = foodData.getFoodLevel();
            entityData.set(DATA_FOOD, lastSyncedFood);
        }
        ItemStack after = getItemInHand(hand);
        int targetSlot = hand == InteractionHand.OFF_HAND ? OFFHAND_SLOT : Math.floorMod(selectedHotbarSlot, HOTBAR_SIZE);
        storage.setItem(targetSlot, after.isEmpty() ? ItemStack.EMPTY : after.copy());
        storage.setChanged();
        if (hotbarBeforeEating >= 0 && hand == InteractionHand.MAIN_HAND) {
            int restore = hotbarBeforeEating;
            hotbarBeforeEating = -1;
            setSelectedHotbarSlot(restore);
        } else {
            refreshEquipment();
        }
    }

    // ------------------------------------------------------------------ vanilla hooks

    @Override
    public void tick() {
        super.tick();
        // 26.1-CHECK: vanilla only advances the swing clock from Player.tick - LivingEntity.updateSwingTime has
        // no mob caller - so a mob's attackAnim stays 0 and HumanoidModel.setupAttackAnimation early-returns
        // (if attackTime <= 0): every swing() we broadcast arrived, but nothing ever played it. Players advance
        // the clock every tick; do the same here, BEFORE the client early-out (the client is what renders it).
        updateSwingTime();
        if (level().isClientSide()) return;
        if (!registryChecked || tickCount % 100 == 0) {
            registryChecked = true;
            if (!claimRegistry()) return;       // stale duplicate: it dropped its bag and removed itself
        }
        if (tickCount % 10 == 0) refreshTaskText();
        if (tickCount % 5 == 0 && getOwner() instanceof ServerPlayer sp) {
            com.example.companionmod.world.BuildManager.tick(sp);   // aim-following preview outline while a design is pending
        }
        // Combat chaining bookkeeping: when our target dies, open a window in which chooseTarget keeps
        // picking the next nearby hostile (wider radius, no "must be attacking us" filter) instead of
        // wandering back to the owner between kills.
        if (lastTargetSeen != null) {
            if (!lastTargetSeen.isAlive()) lastKillAt = tickCount;
            lastTargetSeen = null;
        }
        LivingEntity nowTarget = getTarget();
        if (nowTarget != null && nowTarget.isAlive()) lastTargetSeen = nowTarget;
        if (isSitting()) {
            getNavigation().stop();
        }
        if (level() instanceof ServerLevel sl) {
            if (isSleeping() && sl.isBrightOutside() && !sl.isThundering()) {
                stopSleeping();
            }
            tickHunger(sl);
            brain.tick(sl);
            locomotion.tick(sl);
            if (tickCount == 1 || tickCount % 20 == 0) updateChunkTicket();
            // Cross-dimension catch-up teleport (only when following and idle from mining/building/explicit skills).
            if (moveMode() == MoveMode.FOLLOW && !isInjured() && !isSitting()
                    && !mineTask.running() && !blueprint.running() && !hasExplicitActiveSkill() && ownerUuid != null) {
                ServerPlayer onlineOwner = sl.getServer().getPlayerList().getPlayer(ownerUuid);
                if (onlineOwner != null && onlineOwner.level() != sl && onlineOwner.isAlive()) {
                    if (HungerRules.shouldCrossDimCatchUp(false, ++crossDimTicks)) {
                        crossDimTicks = 0;
                        teleportToOwnerDimension(onlineOwner);
                        return;
                    }
                } else {
                    crossDimTicks = 0;
                }
            } else {
                crossDimTicks = 0;
            }
        }
        // Clear the synced subtitle after 6 seconds (the client animation itself lasts ~5 s).
        // Keep the text token alive for the whole TTS line. The client hides it from
        // actual playback progress; clearing it after six seconds truncated longer audio.
        if (!speech().isBlank() && tickCount - lastSpokenTick > 600) {
            entityData.set(DATA_SPEECH, "");
        }
        if (tickCount % 20 == 0) refreshEquipment();
        // AUTONOMOUS ROADBLOCK RECOVERY (user: "what's the point of autonomy if he always needs continue?").
        // A paused task used to wait for 'continue' forever - unattended (force-loaded chunks) he stopped the
        // moment anything was impassable. 5 s after a pause with no player reaction: keep the SAME job
        // (phase/want/mined preserved), rotate the heading, bump serial so the goal drops stale walks/breaks/
        // attempt counters, and try another way - up to 6 attempts, then say so ONCE and stay put. Real
        // progress (mined count changes) resets the attempt budget; explicit player orders reset it too.
        if (mineTask.mined != lastMinedSeen) { lastMinedSeen = mineTask.mined; autoResumeCount = 0; }
        // Physical trail for the backtrack strategy (paused states excluded: those are the stuck spots).
        if (!mineTask.paused && tickCount % 50 == 0 && !isSitting() && getTarget() == null) {
            recentTrail.addLast(blockPosition().immutable());
            while (recentTrail.size() > 20) recentTrail.removeFirst();
        }
        if (mineTask.paused && !isInjured() && !isSitting()) {
            if (backtrackWalkUntil >= 0) {
                if (tickCount >= backtrackWalkUntil) {                 // 7 s of walking back (or timeout): re-open
                    if (backtrackPrevMode != null) { setMoveMode(backtrackPrevMode); backtrackPrevMode = null; }
                    backtrackWalkUntil = -1;
                    autoResumeOtherWay("Back here. Trying again.");
                }
            } else if (autoResumeAtTick < 0 && autoResumeCount < 8) {
                autoResumeAtTick = tickCount + 100;
            } else if (autoResumeAtTick >= 0 && tickCount >= autoResumeAtTick && mineTask.exists()) {
                autoResumeAtTick = -1;
                autoResumeCount++;
                if (autoResumeCount > 6) {
                    if (autoResumeCount == 7) speak("I truly can't get through. Say 'continue' once the way is clear.");
                } else if (autoResumeCount % 2 == 0 && farthestTrailBack() != null) {
                    // BACKTRACK (attempt 2 and 4): walk back to the farthest recent position WHILE STILL PAUSED -
                    // the goal is off so nothing fights the movement (STAY pins off the follow goal), and the
                    // next resume re-plans from a fresh vantage instead of the same poison geometry.
                    backtrackPrevMode = moveMode();
                    setMoveMode(MoveMode.STAY);
                    BlockPos back = farthestTrailBack();
                    getNavigation().moveTo(back.getX() + 0.5, back.getY(), back.getZ() + 0.5, 1.2);
                    backtrackWalkUntil = tickCount + 140;
                    speak("Backing up for another try.");
                } else {
                    autoResumeOtherWay(autoResumeCount == 1 ? "I'm stuck here. Trying another way." : "Trying another way again.");
                }
            }
        } else if (!mineTask.paused) {
            autoResumeAtTick = -1;
            if (backtrackWalkUntil >= 0) backtrackWalkUntil = -1;       // resumed externally mid-backtrack
            if (backtrackPrevMode != null) { setMoveMode(backtrackPrevMode); backtrackPrevMode = null; }
        }
        // Drop an automatic target we cannot reach (so mining etc. resumes); player-forced targets persist.
        LivingEntity tgt = getTarget();
        if (tgt != null && tgt != forcedTarget && tgt.isAlive() && tickCount - targetSinceTick > 200
                && getNavigation().isDone() && distanceToSqr(tgt) > 16 * 16) {
            setTarget(null);
        }
        if (isInjured()) {
            getNavigation().stop();
            setTarget(null);
            setPose(Pose.SWIMMING);                            // Mojang's crawl animation (swimming pose on land)
            if (tickCount % 10 == 0) makeMobsForgetMe();       // a downed body is not a target
            boolean reviving = isReviving();
            if (reviving) {
                reviveProgress = Math.min(1f, reviveProgress + 1f / REVIVE_TICKS);
                entityData.set(DATA_REVIVE, reviveProgress);
                if (reviveProgress >= 1f) { revive(); return; }
            } else {
                reviveProgress = Math.max(0f, reviveProgress - 1f / (REVIVE_TICKS * 2));
                entityData.set(DATA_REVIVE, reviveProgress);
                if (--injuredLeftTicks <= 0) { bleedOut(); return; }
                if (injuredLeftTicks == 200) speak("I'm fading... revive me!");
            }
            if (tickCount % 10 == 0) entityData.set(DATA_INJURED_LEFT, injuredLeftTicks);
        }
        if (!level().isClientSide() && planner.active()) planner.tick(this, tickCount);
    }

    @Override
    public boolean hurtServer(ServerLevel level, DamageSource source, float amount) { // 26.1-CHECK: hurt -> hurtServer since 1.21.2
        if (isInjured()) {
            // Downed bodies take no normal damage, but /kill and the void must still be able to finish them.
            if (!source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) return false;
            return super.hurtServer(level, source, amount);
        }
        Player attacker = source.getEntity() instanceof Player p ? p : null;
        if (attacker != null) {
            boolean bypass = source.is(DamageTypeTags.BYPASSES_INVULNERABILITY);
            boolean pvp = Boolean.TRUE.equals(level.getGameRules().get(GameRules.PVP));
            ServerPlayer onlineOwner = getOnlineOwner();
            boolean canHarmOwner = attacker instanceof ServerPlayer sp
                    && onlineOwner != null
                    && sp.canHarmPlayer(onlineOwner);
            if (!MultiplayerRules.canHurtCompanion(
                    attacker.getUUID(), ownerUuid, bypass, pvp, onlineOwner != null, canHarmOwner)) {
                return false;
            }
        }
        // Friendly fire enabled: the owner can hurt the companion just like another player can.
        // Lethal damage still uses the normal downed/revive flow (and a downed companion is invulnerable).
        boolean hurt = super.hurtServer(level, source, amount);
        if (hurt) {
            if (isSleeping()) stopSleeping();
            if (source.getEntity() != null) {
                companionLook().notifySoundOrInterest(source.getEntity().getEyePosition());
            }
            playSound(net.minecraft.sounds.SoundEvents.GENERIC_HURT, 1.0f, 1.0f);
            if (tickCount - lastOuchTick > 60) {
                lastOuchTick = tickCount;
                speak(new String[]{"Ouch!", "Watch it!", "Hey, that hurt!", "Ow!", "Easy there!"}[random.nextInt(5)]);
            }
        }
        if (hurt && isSitting()) setMoveMode(MoveMode.STAY);   // stand up and defend yourself
        return hurt;
    }

    /** First lethal hit converts into the injured crawl instead of death. */
    @Override
    public void die(DamageSource source) {
        if (!forceDeath && !isInjured()) { injure(source); return; }
        if (!forceDeath) { dropStorageAndClear(); forceDeath = true; }   // killed while downed (/kill, void): the bag must not vanish
        if (level() instanceof ServerLevel sl && ownerUuid != null) CompanionRegistry.clear(sl.getServer(), ownerUuid, getUUID());
        super.die(source);
    }

    @Override
    public boolean canBeLeashed() { return false; }

    @Override
    public InteractionResult interact(Player player, InteractionHand hand, Vec3 location) {
        if (!isOwner(player)) {
            if (player instanceof ServerPlayer sp
                    && NON_OWNER_INTERACT_MSG.tryAcquire(
                            sp.getUUID(), System.currentTimeMillis(), MultiplayerRules.NON_OWNER_INTERACT_COOLDOWN_MS)) {
                sp.sendOverlayMessage(Component.literal("This companion belongs to someone else."));
            }
            return InteractionResult.CONSUME;
        }
        // Right-clicking the model intentionally opens no GUI (orders come from radial/voice; hold use revives);
        // CONSUME prevents Name Tag / Lead item fallthrough in Player.interactOn.
        return InteractionResult.CONSUME;
    }

    @Override
    public boolean removeWhenFarAway(double distSq) { return false; }

    // ------------------------------------------------------------------ task text, plants

    private void refreshTaskText() {
        long now = level().getGameTime();
        // "Task assigned but the seek goal is dormant" is its own stall class (sitting / injured / a locked target).
        if (mineTask.exists() && !mineTask.paused && !seekGoal.selected() && tickCount - lastGoalInactiveLog > 600) {
            lastGoalInactiveLog = tickCount;
            com.mojang.logging.LogUtils.getLogger().warn("[companionmod] mining task active but the seek goal is NOT selected (sitting? injured? target locked? paused?)");
        }
        String s = "";
        if (mineTask.phase == MineTask.Phase.ASCEND) s = "Digging up";
        else if (mineTask.exists()) {
            String p = prettyBlockId(mineTask.blockId).replace(" ore", "");
            s = Character.toUpperCase(p.charAt(0)) + p.substring(1) + " " + mineTask.mined + "/" + mineTask.want;
            if (mineTask.paused) s += " || say 'continue'";
            else {
                String st = seekGoal.stateName();
                if (st != null && !st.isBlank()) s += " - " + st;
            }
        } else if (activeSkill != null) s = activeSkill.statusLabel();
        else if (plantUntil > now) s = "Planting";
        else if (farmUntil > now) s = "Farming";
        else if (fishUntil > now) s = "Fishing";
        else if (blueprint.exists()) s = blueprint.describe();
        else if (!buildSchematic.isBlank()) s = "Building";
        if (!s.equals(entityData.get(DATA_TASK))) entityData.set(DATA_TASK, s);
    }

    private static boolean isPlantId(String id) {
        if (id.endsWith("_sapling") || id.endsWith("_propagule")) return true;
        Identifier loc = Identifier.tryParse(id);
        if (loc == null) return false;
        return BuiltInRegistries.BLOCK.getOptional(loc).map(b -> {
            BlockState st = b.defaultBlockState();
            return st.is(net.minecraft.tags.BlockTags.SAPLINGS) || st.is(net.minecraft.tags.BlockTags.FLOWERS)
                    || st.is(net.minecraft.tags.BlockTags.CROPS);
        }).orElse(false);
    }

    // ------------------------------------------------------------------ identity, registry, downed handling

    /** Owner UUID from the synced data: valid on BOTH sides (the {@code ownerUuid} field is server-only). */
    public UUID syncedOwner() {
        String s = entityData.get(DATA_OWNER);
        if (s.isEmpty()) return null;
        try { return UUID.fromString(s); } catch (IllegalArgumentException e) { return null; }
    }

    private static String sanitizeName(String raw) {
        if (raw == null) return "";
        String s = raw.replaceAll("\\p{Cntrl}", "").trim();
        return s.length() > 32 ? s.substring(0, 32).trim() : s;
    }

    /**
     * One companion per owner: the world's registry says which UUID is the real one. A copy that was left in an
     * unloaded chunk when the shrine made a new companion drops its bag and removes itself the moment it loads.
     * @return false when this entity just removed itself
     */
    private boolean claimRegistry() {
        if (ownerUuid == null || !(level() instanceof ServerLevel sl)) return true;
        UUID registered = CompanionRegistry.get(sl.getServer(), ownerUuid);
        return switch (MultiplayerRules.evaluateRegistryClaim(getUUID(), ownerUuid, registered)) {
            case REGISTER_AS_OWNER_COMPANION -> {
                CompanionRegistry.set(sl.getServer(), ownerUuid, getUUID());
                com.example.companionmod.registry.ModContent.clearLookupMiss(ownerUuid);
                yield true;
            }
            case KEEP -> true;
            case DISCARD_STALE_COPY -> {
                CompanionChunkTickets.releaseOrPurge(sl, getUUID(), chunkPosition());
                dropStorageAndClear();
                discard();
                yield false;
            }
        };
    }

    /** Mobs that were already chasing the body (or remember it as their attacker) let go of it. */
    private void makeMobsForgetMe() {
        if (!(level() instanceof ServerLevel sl)) return;
        for (Mob m : sl.getEntitiesOfClass(Mob.class, getBoundingBox().inflate(32), e -> e != this)) {
            if (m.getTarget() == this) m.setTarget(null);
            if (m.getLastHurtByMob() == this) m.setLastHurtByMob(null);
            // hasMemoryValue is null-safe; getMemory() itself throws for brains without ATTACK_TARGET
            // (cows, chickens, most passive mobs), which crashed the server when the companion went down.
            if (m.getBrain().hasMemoryValue(MemoryModuleType.ATTACK_TARGET)) {
                m.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).ifPresent(t -> {
                    if (t == this) m.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
                });
            }
        }
    }

    /** Drops the whole bag and the mirrored gear on the ground, and empties them so nothing can be dropped twice. */
    private void dropStorageAndClear() {
        Containers.dropContents(level(), this, storage);
        clearStorageWithoutDrop();
    }

    /** Empties the bag & mirrored equipment without dropping (only after state was copied to a replacement body). */
    public void clearStorageWithoutDrop() {
        storage.clearContent();
        setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        for (EquipmentSlot slot : ARMOR_SLOTS) setItemSlot(slot, ItemStack.EMPTY);
    }

    /** Used when the shrine has to recreate the companion (other dimension): nothing the player gave it is lost. */
    public void copyStateFrom(CompanionEntity other) {
        for (int i = 0; i < SIZE; i++) storage.setItem(i, other.storage.getItem(i).copy());
        selectedHotbarSlot = other.selectedHotbarSlot;
        foodData.setFoodLevel(other.foodData.getFoodLevel());
        foodData.setSaturation(other.foodData.getSaturationLevel());
        foodExhaustion = other.foodExhaustion;
        foodTickTimer = other.foodTickTimer;
        lastSyncedFood = foodData.getFoodLevel();
        entityData.set(DATA_FOOD, lastSyncedFood);
        setKeepChunkLoaded(other.forceChunks());
        setAutonomyEnabled(other.isAutonomyEnabled());
        setPickupEnabled(other.isPickupEnabled());
        if (other.hasCustomName()) setCustomName(other.getCustomName());
        setSkin(other.skin());
        setFeminine(other.isFeminine());
        setStance(other.stance());
        refreshEquipment();
    }

    /** A downed companion is not a valid target for any mob. */
    @Override
    public boolean canBeSeenAsEnemy() { return !isInjured() && super.canBeSeenAsEnemy(); }

    @Override
    public boolean canBeSeenByAnyone() { return !isInjured() && super.canBeSeenByAnyone(); }
}
