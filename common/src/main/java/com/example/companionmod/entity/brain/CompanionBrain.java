package com.example.companionmod.entity.brain;

import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.CompanionProtection;
import com.example.companionmod.entity.CompanionTools;
import com.example.companionmod.entity.brain.BrainRules.BrainSnapshot;
import com.example.companionmod.entity.brain.BrainRules.Drive;
import com.example.companionmod.entity.brain.IdleComments.Situation;
import com.example.companionmod.entity.brain.IdleLifeRules.Chore;
import com.example.companionmod.entity.movement.MovementRules;
import com.example.companionmod.entity.movement.ObstacleSkills;
import com.example.companionmod.entity.skill.CompanionSkill;
import com.example.companionmod.entity.skill.ContainerTransferSkill;
import com.example.companionmod.entity.skill.EquipBestSkill;
import com.example.companionmod.entity.skill.FarmSkill;
import com.example.companionmod.entity.skill.IdleStrollSkill;
import com.example.companionmod.entity.skill.ItemSorting;
import com.example.companionmod.entity.skill.LightDarkSpotSkill;
import com.example.companionmod.entity.skill.PickupSkill;
import com.example.companionmod.entity.skill.SkillResult;
import com.example.companionmod.entity.skill.SkillRules;
import com.example.companionmod.entity.skill.SleepSkill;
import com.example.companionmod.entity.skill.SmeltSkill;
import com.example.companionmod.entity.skill.SortBagSkill;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BedBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Server-side drive arbitration and Phase 5 autonomous idle-life orchestrator for {@link CompanionEntity}.
 * Priority drives: {@code DOWNED -> SURVIVAL -> PROTECT -> ACTIVE_ORDER -> IDLE_LIFE -> STANDBY}.
 */
public final class CompanionBrain {
    private static final int IDLE_SMELT_SLOT_INPUT = 0;
    private static final int IDLE_SMELT_SLOT_FUEL = 1;
    private static final int IDLE_SMELT_SLOT_RESULT = 2;

    private final CompanionEntity mob;
    private final IdleLifeRules.ChoreScheduler scheduler = new IdleLifeRules.ChoreScheduler();
    private final IdleComments.CommentTracker commentTracker = new IdleComments.CommentTracker();
    private final Map<BlockPos, Long> recentlyTouchedChests = new HashMap<>();

    private Drive currentDrive = Drive.STANDBY;
    private long idleTicks;
    private long lastDecisionTick = -IdleLifeRules.CHORE_DECISION_INTERVAL_TICKS;
    private long lastHungrySpeakTick = -10000L;

    private Chore activeIdleChore;
    private BlockPos activeIdleContainerPos;

    private boolean initializedOwnerState;
    private boolean ownerWasOnline;
    private boolean initializedWeatherState;
    private boolean wasDarkOutside;
    private boolean wasThundering;
    private int offlineChoresDone;

    public CompanionBrain(CompanionEntity mob) {
        this.mob = mob;
    }

    public Drive currentDrive() {
        return currentDrive;
    }

    public long idleTicks() {
        return idleTicks;
    }

    public void onExplicitOrder() {
        idleTicks = 0L;
        cancelActiveIdleSkill();
    }

    public void onIdleSkillFinished(CompanionSkill skill, SkillResult res) {
        Chore done = activeIdleChore;
        BlockPos containerPos = activeIdleContainerPos;
        activeIdleChore = null;
        activeIdleContainerPos = null;

        long now = mob.level() instanceof ServerLevel sl ? sl.getGameTime() : 0L;
        boolean ok = res != null && res.succeeded();

        if (done != null) {
            scheduler.finished(done, now, ok, mob.getRandom().nextInt(160));
        }
        if (containerPos != null) {
            recentlyTouchedChests.put(containerPos, now);
            if (recentlyTouchedChests.size() > 32) {
                recentlyTouchedChests.entrySet().removeIf(
                        e -> now - e.getValue() > IdleLifeRules.CHEST_RESORT_COOLDOWN_TICKS * 2L);
            }
        }
        if (ok && mob.level() instanceof ServerLevel sl) {
            if (findOnlineOwner(sl) == null) {
                offlineChoresDone++;
            }
            if (done != null) {
                Situation sit = switch (done) {
                    case SMELT -> Situation.SMELTING;
                    case SORT_CHEST -> Situation.SORTED_CHEST;
                    case SORT_BAG -> Situation.SORTED_BAG;
                    case FARM -> Situation.FARMING;
                    case LIGHT -> Situation.TORCH_PLACED;
                    case SLEEP -> Situation.SUNRISE;
                    default -> null;
                };
                if (sit != null) {
                    tryComment(sl, sit, now);
                }
            }
        }
    }

    private void cancelActiveIdleSkill() {
        if (mob.isActiveSkillAutonomous()) {
            mob.clearActiveSkill();
        }
        activeIdleChore = null;
        activeIdleContainerPos = null;
    }

    private ServerPlayer findOnlineOwner(ServerLevel level) {
        if (mob.getOwnerUuid() == null || level.getServer() == null) return null;
        return level.getServer().getPlayerList().getPlayer(mob.getOwnerUuid());
    }

    public void tick(ServerLevel level) {
        if (mob.tickCount % 20 == 0) {
            mob.aggroMonsters();
        }

        long now = level.getGameTime();
        ServerPlayer onlineOwner = findOnlineOwner(level);
        boolean ownerOnline = onlineOwner != null;

        if (!initializedOwnerState) {
            initializedOwnerState = true;
            ownerWasOnline = ownerOnline;
        } else if (ownerOnline != ownerWasOnline) {
            ownerWasOnline = ownerOnline;
            if (ownerOnline) {
                cancelActiveIdleSkill();
                if (!mob.isAutonomyEnabled()) {
                    idleTicks = 0L;
                }
                if (onlineOwner.level() == level && mob.distanceToSqr(onlineOwner) <= 24.0 * 24.0) {
                    mob.companionLook().lookAt(MovementRules.LookPriority.SOUND_OR_GLANCE, onlineOwner, 40);
                }
                if (mob.moveMode() == CompanionEntity.MoveMode.STAY
                        && !mob.isInjured() && !mob.isSitting() && !mob.isSleeping()
                        && onlineOwner.level() == level
                        && mob.distanceToSqr(onlineOwner) <= 32.0 * 32.0) {
                    String welcome = commentTracker.forceWelcomeBack(
                            offlineChoresDone > 0, now,
                            mob.getRandom().nextInt(16),
                            mob.getRandom().nextInt(160));
                    if (!welcome.isBlank()) {
                        mob.speak(welcome);
                    }
                }
                offlineChoresDone = 0;
            } else {
                offlineChoresDone = 0;
            }
        }

        boolean hasCombatThreat = mob.getTarget() != null && mob.getTarget().isAlive();
        boolean hasExplicitOrder = mob.plannerActive()
                || mob.hasExplicitActiveSkill()
                || mob.mineTask().exists()
                || mob.blueprint().exists()
                || !mob.buildSchematic().isBlank()
                || mob.isPickupRequested()
                || mob.farmUntil() > now
                || mob.plantUntil() > now
                || mob.fishUntil() > now
                || mob.moveMode() == CompanionEntity.MoveMode.PATROL
                || mob.moveMode() == CompanionEntity.MoveMode.WANDER;

        if (mob.isInjured() || mob.isSitting() || hasCombatThreat || hasExplicitOrder) {
            idleTicks = 0L;
        } else if (mob.moveMode() == CompanionEntity.MoveMode.STAY
                || (mob.moveMode() == CompanionEntity.MoveMode.FOLLOW && mob.getNavigation().isDone())) {
            idleTicks++;
        } else {
            idleTicks = 0L;
        }

        boolean inLavaOrFire = mob.isInLava() || mob.isOnFire();
        boolean lowAir = mob.isUnderWater() && mob.getAirSupply() < mob.getMaxAirSupply() / 2;
        boolean hasFood = CompanionTools.bestFoodIndex(mob.storage(), mob.foodLevel() <= 6) >= 0;

        BrainSnapshot snap = new BrainSnapshot(
                mob.isInjured(),
                mob.isSitting(),
                inLavaOrFire,
                lowAir,
                mob.foodLevel(),
                mob.getHealth(),
                mob.getMaxHealth(),
                hasFood,
                mob.isUsingItem(),
                hasCombatThreat,
                mob.stance() == CompanionEntity.Stance.PASSIVE,
                hasExplicitOrder,
                mob.moveMode() == CompanionEntity.MoveMode.STAY,
                mob.moveMode() == CompanionEntity.MoveMode.FOLLOW,
                mob.isAutonomyEnabled(),
                ownerOnline,
                idleTicks,
                BrainRules.STAY_IDLE_DELAY_TICKS);

        currentDrive = BrainRules.selectDrive(snap);
        mob.syncBrainDrive(currentDrive);

        if (mob.isActiveSkillAutonomous() && (BrainRules.shouldInterruptIdleSkill(currentDrive)
                || (currentDrive == Drive.STANDBY
                && mob.moveMode() == CompanionEntity.MoveMode.STAY
                && !mob.isAutonomyEnabled()
                && ownerOnline))) {
            cancelActiveIdleSkill();
        }
        if (activeIdleChore != null && !mob.isActiveSkillAutonomous()) {
            activeIdleChore = null;
            activeIdleContainerPos = null;
        }

        if (!mob.isInjured() && !mob.isUsingItem()
                && mob.foodLevel() <= 6 && !hasFood
                && mob.tickCount - lastHungrySpeakTick > 2400) {
            lastHungrySpeakTick = mob.tickCount;
            mob.speak("I'm getting hungry - got any food?");
        }

        switch (currentDrive) {
            case DOWNED -> { }
            case SURVIVAL -> {
                if (mob.isSleeping() && (inLavaOrFire || lowAir)) {
                    mob.stopSleeping();
                }
                if (!mob.isUsingItem() && mob.tickCount % 10 == 0) {
                    mob.tryStartEating(false);
                }
            }
            case PROTECT -> {
                if (mob.isSleeping()) mob.stopSleeping();
            }
            case ACTIVE_ORDER -> { }
            case IDLE_LIFE -> tickIdleLife(level, ownerOnline, now);
            case STANDBY -> { }
        }
    }

    private void tickIdleLife(ServerLevel level, boolean ownerOnline, long now) {
        boolean darkNow = level.isDarkOutside();
        boolean thunderNow = level.isThundering();
        if (!initializedWeatherState) {
            initializedWeatherState = true;
            wasDarkOutside = darkNow;
            wasThundering = thunderNow;
        } else {
            if (thunderNow && !wasThundering) {
                tryComment(level, Situation.STORM, now);
            } else if (darkNow && !wasDarkOutside) {
                tryComment(level, Situation.NIGHTFALL, now);
            } else if (!darkNow && wasDarkOutside) {
                tryComment(level, Situation.SUNRISE, now);
            }
            wasDarkOutside = darkNow;
            wasThundering = thunderNow;
        }

        if (mob.activeSkill() != null || mob.isSleeping()) return;
        if (now - lastDecisionTick < IdleLifeRules.CHORE_DECISION_INTERVAL_TICKS) return;
        lastDecisionTick = now;

        boolean stayMode = mob.moveMode() == CompanionEntity.MoveMode.STAY;
        BlockPos anchor = mob.anchor();
        boolean outsideLeash = stayMode && !IdleLifeRules.withinLeash(
                mob.getBlockX(), mob.getBlockZ(), anchor.getX(), anchor.getZ(), BrainRules.STAY_LEASH_BLOCKS);

        Chore picked = scheduler.pick(stayMode, outsideLeash, now, chore -> tryStartChore(level, anchor, now, stayMode, chore));
        if (picked == null && stayMode) {
            tryComment(level, ownerOnline ? Situation.PEACEFUL_IDLE : Situation.OWNER_AWAY, now);
        }
    }

    private boolean tryStartChore(ServerLevel level, BlockPos anchor, long now, boolean stayMode, Chore chore) {
        return switch (chore) {
            case FETCH_FOOD -> {
                if (!IdleLifeRules.shouldFetchFood(mob.foodLevel(), CompanionTools.bestFoodIndex(mob.storage(), false) >= 0)
                        || !hasFreeBagSlot(mob)) {
                    yield false;
                }
                BlockPos chest = findNearestIdleStorage(level, anchor, now, ContainerTransferSkill::containsSafeFood);
                if (chest == null) yield false;
                startChore(Chore.FETCH_FOOD, ContainerTransferSkill.withdrawFoodAt(chest, IdleLifeRules.FETCH_FOOD_COUNT));
                yield true;
            }
            case EQUIP -> {
                if (!EquipBestSkill.hasUpgrade(mob)) yield false;
                startChore(Chore.EQUIP, new EquipBestSkill(true));
                yield true;
            }
            case SORT_BAG -> {
                if (!SortBagSkill.needsSort(mob)) yield false;
                startChore(Chore.SORT_BAG, new SortBagSkill());
                yield true;
            }
            case SMELT -> {
                BlockPos furnace = findIdleFurnace(level, anchor);
                if (furnace == null) yield false;
                startChore(Chore.SMELT, SmeltSkill.idle(furnace));
                yield true;
            }
            case SORT_CHEST -> {
                BlockPos chest = findNearestIdleStorage(level, anchor, now, c -> ItemSorting.needsSort(c, 0, c.getContainerSize()));
                if (chest == null) yield false;
                activeIdleContainerPos = chest;
                startChore(Chore.SORT_CHEST, ContainerTransferSkill.sortChest(chest));
                yield true;
            }
            case DEPOSIT -> {
                if (!IdleLifeRules.isBagCrowded(countFreeBagSlots(mob)) || !hasDepositableItems(mob)) {
                    yield false;
                }
                BlockPos chest = findNearestIdleStorage(level, anchor, now, ContainerTransferSkill::hasSpaceForAny);
                if (chest == null) yield false;
                activeIdleContainerPos = chest;
                startChore(Chore.DEPOSIT, ContainerTransferSkill.depositAt(chest, "", true));
                yield true;
            }
            case SLEEP -> {
                if (!SkillRules.canSleepNow(
                        level.isDarkOutside(),
                        level.isThundering(),
                        !hasNoMonstersNear(level, mob.blockPosition(), 8),
                        false)) {
                    yield false;
                }
                BlockPos bed = findFreeBedInLeash(level, anchor);
                if (bed == null) yield false;
                tryComment(level, Situation.SLEEPING, now);
                startChore(Chore.SLEEP, new SleepSkill(bed));
                yield true;
            }
            case LIGHT -> {
                if (LightDarkSpotSkill.findTorchSlot(mob) < 0) yield false;
                BlockPos darkSpot = findDarkSpotInLeash(level, anchor);
                if (darkSpot == null) yield false;
                startChore(Chore.LIGHT, new LightDarkSpotSkill(darkSpot));
                yield true;
            }
            case FARM -> {
                if (!hasMatureCropInLeash(level, mob, anchor, BrainRules.STAY_LEASH_BLOCKS)) yield false;
                startChore(Chore.FARM, FarmSkill.idle(BrainRules.STAY_LEASH_BLOCKS, IdleLifeRules.IDLE_FARM_MAX_HARVESTS));
                yield true;
            }
            case PICKUP -> {
                if (!hasFreeBagSlot(mob) || !hasLooseDropsInLeash(level, mob, anchor, BrainRules.STAY_LEASH_BLOCKS)) {
                    yield false;
                }
                startChore(Chore.PICKUP, PickupSkill.withinArea(anchor, BrainRules.STAY_LEASH_BLOCKS));
                yield true;
            }
            case RETURN_HOME -> {
                if (!stayMode || IdleLifeRules.isAtHome(mob.getBlockX(), mob.getBlockZ(), anchor.getX(), anchor.getZ())) {
                    yield false;
                }
                startChore(Chore.RETURN_HOME, IdleStrollSkill.returnHome(anchor));
                yield true;
            }
            case STROLL -> {
                if (!stayMode) yield false;
                BlockPos standable = null;
                for (int attempt = 0; attempt < 4; attempt++) {
                    int[] off = IdleLifeRules.strollOffset(mob.getRandom().nextInt(360), mob.getRandom().nextInt(32));
                    BlockPos hint = new BlockPos(anchor.getX() + off[0], anchor.getY(), anchor.getZ() + off[1]);
                    standable = IdleStrollSkill.findSafeStandable(level, hint, anchor);
                    if (standable != null) break;
                }
                if (standable == null) yield false;
                startChore(Chore.STROLL, IdleStrollSkill.stroll(anchor, standable));
                yield true;
            }
        };
    }

    private void startChore(Chore chore, CompanionSkill skill) {
        this.activeIdleChore = chore;
        if (chore != Chore.SORT_CHEST && chore != Chore.DEPOSIT) {
            this.activeIdleContainerPos = null;
        }
        mob.startIdleSkill(skill);
        if (mob.activeSkill() != skill) {
            this.activeIdleChore = null;
            this.activeIdleContainerPos = null;
        }
    }

    private void tryComment(ServerLevel level, Situation situation, long now) {
        boolean suppressed = mob.isInjured()
                || mob.isSitting()
                || mob.isSleeping()
                || mob.isCrouching()
                || currentDrive != Drive.IDLE_LIFE;
        int ticksSinceLastAnySpeech = mob.tickCount - mob.lastSpokenTick();
        if (!commentTracker.canSpeak(now, ticksSinceLastAnySpeech, suppressed)) return;
        String line = commentTracker.pickLine(
                situation,
                now,
                mob.getRandom().nextInt(16),
                mob.getRandom().nextInt(160));
        if (!line.isBlank()) {
            mob.speak(line);
        }
    }

    private BlockPos findNearestIdleStorage(
            ServerLevel level, BlockPos anchor, long now, Predicate<Container> filter) {
        int minCx = (anchor.getX() - BrainRules.STAY_LEASH_BLOCKS) >> 4;
        int maxCx = (anchor.getX() + BrainRules.STAY_LEASH_BLOCKS) >> 4;
        int minCz = (anchor.getZ() - BrainRules.STAY_LEASH_BLOCKS) >> 4;
        int maxCz = (anchor.getZ() + BrainRules.STAY_LEASH_BLOCKS) >> 4;
        Set<BlockPos> seen = new HashSet<>();
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;
                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    if (!(be instanceof ChestBlockEntity || be instanceof BarrelBlockEntity)) continue;
                    BlockPos rawPos = be.getBlockPos();
                    if (!IdleLifeRules.targetInLeash(
                            rawPos.getX(), rawPos.getY(), rawPos.getZ(),
                            anchor.getX(), anchor.getY(), anchor.getZ(),
                            BrainRules.STAY_LEASH_BLOCKS, 4)) {
                        continue;
                    }
                    BlockPos canon = ContainerTransferSkill.canonicalStoragePos(level, rawPos);
                    if (canon == null || !seen.add(canon)) continue;
                    if (!IdleLifeRules.targetInLeash(
                            canon.getX(), canon.getY(), canon.getZ(),
                            anchor.getX(), anchor.getY(), anchor.getZ(),
                            BrainRules.STAY_LEASH_BLOCKS, 4)) {
                        continue;
                    }
                    Container container = ContainerTransferSkill.resolveIdleStorage(level, mob, canon);
                    if (container == null) continue;
                    boolean busy = ContainerTransferSkill.isContainerBusyOrPlayerNear(
                            level, canon, IdleLifeRules.CHEST_PLAYER_NEAR_BLOCKS);
                    long lastTouched = recentlyTouchedChests.getOrDefault(canon, -10000L);
                    if (!IdleLifeRules.canTouchChest(now, lastTouched, busy)) continue;
                    if (!filter.test(container)) continue;
                    double d = mob.distanceToSqr(canon.getX() + 0.5, canon.getY() + 0.5, canon.getZ() + 0.5);
                    if (d < bestDist) {
                        bestDist = d;
                        best = canon;
                    }
                }
            }
        }
        return best;
    }

    private BlockPos findIdleFurnace(ServerLevel level, BlockPos anchor) {
        int minCx = (anchor.getX() - BrainRules.STAY_LEASH_BLOCKS) >> 4;
        int maxCx = (anchor.getX() + BrainRules.STAY_LEASH_BLOCKS) >> 4;
        int minCz = (anchor.getZ() - BrainRules.STAY_LEASH_BLOCKS) >> 4;
        int maxCz = (anchor.getZ() + BrainRules.STAY_LEASH_BLOCKS) >> 4;
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;
                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    if (!(be instanceof AbstractFurnaceBlockEntity furnace)) continue;
                    BlockPos pos = be.getBlockPos();
                    if (!IdleLifeRules.targetInLeash(
                            pos.getX(), pos.getY(), pos.getZ(),
                            anchor.getX(), anchor.getY(), anchor.getZ(),
                            BrainRules.STAY_LEASH_BLOCKS, 4)) {
                        continue;
                    }
                    if (!CompanionProtection.canModify(level, mob, pos)) continue;
                    if (!furnaceNeedsAttention(level, mob, furnace, pos)) continue;
                    double d = mob.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
                    if (d < bestDist) {
                        bestDist = d;
                        best = pos.immutable();
                    }
                }
            }
        }
        return best;
    }

    private static boolean furnaceNeedsAttention(
            ServerLevel level, CompanionEntity mob, AbstractFurnaceBlockEntity furnace, BlockPos pos) {
        ItemStack result = furnace.getItem(IDLE_SMELT_SLOT_RESULT);
        if (!result.isEmpty() && canFitInBag(mob, result)) {
            return true;
        }
        boolean lit = level.getBlockState(pos).getOptionalValue(BlockStateProperties.LIT).orElse(false);
        boolean hasFuel = SmeltSkill.hasFuelFor(level, mob, furnace);
        ItemStack curInput = furnace.getItem(IDLE_SMELT_SLOT_INPUT);
        if ((lit || hasFuel) && hasMatchingIdleSmeltItem(mob, curInput, SmeltSkill.furnaceKind(furnace))) {
            return true;
        }
        return !curInput.isEmpty()
                && !lit
                && furnace.getItem(IDLE_SMELT_SLOT_FUEL).isEmpty()
                && hasFuel;
    }

    private static boolean hasMatchingIdleSmeltItem(CompanionEntity mob, ItemStack curInput, int furnaceKind) {
        for (int i = 0; i < CompanionEntity.INV_SIZE; i++) {
            ItemStack st = mob.storage().getItem(i);
            if (st.isEmpty()) continue;
            if (!curInput.isEmpty()) {
                if (!ItemStack.isSameItemSameComponents(curInput, st)) continue;
                if (curInput.getCount() >= curInput.getMaxStackSize()) continue;
            }
            String path = BuiltInRegistries.ITEM.getKey(st.getItem()).getPath();
            int kind = SkillRules.idleSmeltKind(path);
            if (SkillRules.furnaceAcceptsIdleKind(furnaceKind, kind)) {
                return true;
            }
        }
        return false;
    }

    private BlockPos findFreeBedInLeash(ServerLevel level, BlockPos anchor) {
        int minCx = (anchor.getX() - BrainRules.STAY_LEASH_BLOCKS) >> 4;
        int maxCx = (anchor.getX() + BrainRules.STAY_LEASH_BLOCKS) >> 4;
        int minCz = (anchor.getZ() - BrainRules.STAY_LEASH_BLOCKS) >> 4;
        int maxCz = (anchor.getZ() + BrainRules.STAY_LEASH_BLOCKS) >> 4;
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;
                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    if (!(be instanceof BedBlockEntity)) continue;
                    BlockPos pos = be.getBlockPos();
                    if (!IdleLifeRules.targetInLeash(
                            pos.getX(), pos.getY(), pos.getZ(),
                            anchor.getX(), anchor.getY(), anchor.getZ(),
                            BrainRules.STAY_LEASH_BLOCKS, 4)) {
                        continue;
                    }
                    BlockState st = level.getBlockState(pos);
                    if (!(st.getBlock() instanceof BedBlock)) continue;
                    if (st.getValue(BedBlock.PART) != BedPart.HEAD) continue;
                    if (st.getValue(BedBlock.OCCUPIED)) continue;
                    if (!CompanionProtection.canModify(level, mob, pos)) continue;
                    if (!hasNoMonstersNear(level, pos, 8)) continue;
                    double d = mob.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
                    if (d < bestDist) {
                        bestDist = d;
                        best = pos.immutable();
                    }
                }
            }
        }
        return best;
    }

    private BlockPos findDarkSpotInLeash(ServerLevel level, BlockPos anchor) {
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (int dx = -10; dx <= 10; dx += 2) {
            for (int dz = -10; dz <= 10; dz += 2) {
                for (int dy = -2; dy <= 2; dy++) {
                    BlockPos p = anchor.offset(dx, dy, dz);
                    if (!IdleLifeRules.targetInLeash(
                            p.getX(), p.getY(), p.getZ(),
                            anchor.getX(), anchor.getY(), anchor.getZ(),
                            BrainRules.STAY_LEASH_BLOCKS, 4)) {
                        continue;
                    }
                    if (!IdleLifeRules.isDarkSpot(
                            level.getBrightness(LightLayer.BLOCK, p),
                            level.getBrightness(LightLayer.SKY, p))) {
                        continue;
                    }
                    if (!level.getBlockState(p).isAir() || !level.getBlockState(p.above()).isAir()) continue;
                    BlockPos floor = p.below();
                    if (!level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)) continue;
                    if (ObstacleSkills.isHazardFloor(level, floor)) continue;
                    if (!CompanionProtection.canModify(level, mob, p)) continue;
                    double d = mob.distanceToSqr(p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5);
                    if (d < bestDist) {
                        bestDist = d;
                        best = p.immutable();
                    }
                }
            }
        }
        return best;
    }

    private static boolean hasMatureCropInLeash(ServerLevel level, CompanionEntity mob, BlockPos anchor, int radius) {
        for (BlockPos p : BlockPos.betweenClosed(
                anchor.offset(-radius, -3, -radius),
                anchor.offset(radius, 3, radius))) {
            if (!IdleLifeRules.withinLeash(p.getX(), p.getZ(), anchor.getX(), anchor.getZ(), radius)) continue;
            if (!FarmSkill.mature(level, p)) continue;
            if (CompanionProtection.canModify(level, mob, p)) return true;
        }
        return false;
    }

    private static boolean hasLooseDropsInLeash(ServerLevel level, CompanionEntity mob, BlockPos anchor, int radius) {
        return !level.getEntitiesOfClass(
                ItemEntity.class,
                new AABB(anchor).inflate(radius, 5.0, radius),
                e -> e.isAlive()
                        && !e.getItem().isEmpty()
                        && mob.matchesPickup(e)
                        && IdleLifeRules.targetInLeash(
                        e.getBlockX(), e.getBlockY(), e.getBlockZ(),
                        anchor.getX(), anchor.getY(), anchor.getZ(),
                        radius, 5)).isEmpty();
    }

    private static boolean hasNoMonstersNear(ServerLevel level, BlockPos around, int radius) {
        return level.getEntitiesOfClass(
                Monster.class,
                new AABB(around).inflate(radius, 5.0, radius),
                Monster::isAlive).isEmpty();
    }

    private static int countFreeBagSlots(CompanionEntity mob) {
        int free = 0;
        for (int i = 0; i < CompanionEntity.INV_SIZE; i++) {
            if (mob.storage().getItem(i).isEmpty()) free++;
        }
        return free;
    }

    private static boolean hasFreeBagSlot(CompanionEntity mob) {
        return countFreeBagSlots(mob) > 0;
    }

    private static boolean canFitInBag(CompanionEntity mob, ItemStack stack) {
        if (stack.isEmpty()) return false;
        if (hasFreeBagSlot(mob)) return true;
        for (int i = 0; i < CompanionEntity.INV_SIZE; i++) {
            ItemStack slot = mob.storage().getItem(i);
            if (!slot.isEmpty()
                    && ItemStack.isSameItemSameComponents(slot, stack)
                    && slot.getCount() < slot.getMaxStackSize()) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasDepositableItems(CompanionEntity mob) {
        int keptFood = 0;
        int keptTorches = 0;
        for (int i = 0; i < CompanionEntity.INV_SIZE; i++) {
            ItemStack stack = mob.storage().getItem(i);
            if (stack.isEmpty()) continue;
            String path = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
            boolean isTool = stack.has(DataComponents.TOOL);
            boolean isArmor = stack.has(DataComponents.EQUIPPABLE);
            boolean isFood = stack.has(DataComponents.FOOD);
            boolean isTorch = stack.is(Items.TORCH) || stack.is(Items.SOUL_TORCH);
            if (SkillRules.shouldKeepInBag(path, isTool, isArmor, isFood, isTorch, keptFood, keptTorches)) {
                if (isFood) keptFood++;
                if (isTorch) keptTorches++;
                continue;
            }
            return true;
        }
        return false;
    }
}
