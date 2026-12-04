package com.example.companionmod.entity.brain;

import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.CompanionProtection;
import com.example.companionmod.entity.CompanionTools;
import com.example.companionmod.entity.brain.BrainRules.BrainSnapshot;
import com.example.companionmod.entity.brain.BrainRules.Drive;
import com.example.companionmod.entity.skill.EquipBestSkill;
import com.example.companionmod.entity.skill.PickupSkill;
import com.example.companionmod.entity.skill.SleepSkill;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.AABB;

/**
 * Server-side drive arbitration and lightweight autonomous loop for {@link CompanionEntity}.
 * Priority drives: {@code DOWNED -> SURVIVAL -> PROTECT -> ACTIVE_ORDER -> IDLE_LIFE -> STANDBY}.
 */
public final class CompanionBrain {
    private static final int IDLE_ACTION_INTERVAL_TICKS = 300;
    private static final int GEAR_CHECK_INTERVAL_TICKS = 200;

    private final CompanionEntity mob;
    private Drive currentDrive = Drive.STANDBY;
    private long idleTicks;
    private long lastIdleActionTick = -IDLE_ACTION_INTERVAL_TICKS;
    private long lastHungrySpeakTick = -10000L;
    private long lastGearCheckTick = -GEAR_CHECK_INTERVAL_TICKS;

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
        if (mob.isActiveSkillAutonomous()) {
            mob.clearActiveSkill();
        }
    }

    public void tick(ServerLevel level) {
        if (mob.tickCount % 20 == 0) {
            mob.aggroMonsters();
        }

        boolean ownerOnline = mob.getOwnerUuid() != null
                && level.getServer().getPlayerList().getPlayer(mob.getOwnerUuid()) != null;
        boolean hasCombatThreat = mob.getTarget() != null && mob.getTarget().isAlive();
        long now = level.getGameTime();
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

        if (mob.isActiveSkillAutonomous() && BrainRules.shouldInterruptIdleSkill(currentDrive)) {
            mob.clearActiveSkill();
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
            case IDLE_LIFE -> tickIdleLife(level);
            case STANDBY -> { }
        }
    }

    private void tickIdleLife(ServerLevel level) {
        if (mob.activeSkill() != null || mob.isSleeping()) return;

        if (mob.tickCount - lastGearCheckTick >= GEAR_CHECK_INTERVAL_TICKS) {
            lastGearCheckTick = mob.tickCount;
            if (EquipBestSkill.hasUpgrade(mob)) {
                mob.startIdleSkill(new EquipBestSkill(true));
                return;
            }
        }

        if (mob.tickCount - lastIdleActionTick < IDLE_ACTION_INTERVAL_TICKS) return;
        lastIdleActionTick = mob.tickCount;

        if (mob.moveMode() != CompanionEntity.MoveMode.STAY) return;
        BlockPos anchor = mob.anchor();
        if (!mob.blockPosition().closerThan(anchor, BrainRules.STAY_LEASH_BLOCKS + 1)) return;

        if ((level.isDarkOutside() || level.isThundering())
                && hasNoMonstersNear(level, mob.blockPosition(), 8)
                && hasFreeBedNear(level, mob, anchor, BrainRules.STAY_LEASH_BLOCKS)) {
            mob.startIdleSkill(new SleepSkill());
            return;
        }

        if (level.getMaxLocalRawBrightness(mob.blockPosition()) < 7 && mob.hasTorches()) {
            if (mob.placeTorch()) return;
        }

        if (hasFreeBagSlot(mob) && hasLooseDropsNear(level, anchor, 8.0)) {
            mob.startIdleSkill(new PickupSkill(true));
        }
    }

    private static boolean hasNoMonstersNear(ServerLevel level, BlockPos around, int radius) {
        return level.getEntitiesOfClass(
                Monster.class,
                new AABB(around).inflate(radius, 5.0, radius),
                Monster::isAlive).isEmpty();
    }

    private static boolean hasFreeBedNear(ServerLevel level, CompanionEntity mob, BlockPos anchor, int radius) {
        for (BlockPos p : BlockPos.betweenClosed(
                anchor.offset(-radius, -4, -radius),
                anchor.offset(radius, 4, radius))) {
            BlockState st = level.getBlockState(p);
            if (!(st.getBlock() instanceof BedBlock)) continue;
            if (st.getValue(BedBlock.PART) != BedPart.HEAD) continue;
            if (st.getValue(BedBlock.OCCUPIED)) continue;
            if (!CompanionProtection.canModify(level, mob, p)) continue;
            if (!hasNoMonstersNear(level, p, 8)) continue;
            return true;
        }
        return false;
    }

    private static boolean hasFreeBagSlot(CompanionEntity mob) {
        for (int i = 0; i < CompanionEntity.INV_SIZE; i++) {
            if (mob.storage().getItem(i).isEmpty()) return true;
        }
        return false;
    }

    private static boolean hasLooseDropsNear(ServerLevel level, BlockPos anchor, double radius) {
        return !level.getEntitiesOfClass(
                ItemEntity.class,
                new AABB(anchor).inflate(radius),
                e -> e.isAlive() && !e.getItem().isEmpty()).isEmpty();
    }
}
