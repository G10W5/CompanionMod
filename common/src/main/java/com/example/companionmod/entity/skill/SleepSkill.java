package com.example.companionmod.entity.skill;

import com.example.companionmod.compat.McCompat;
import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.CompanionProtection;
import com.example.companionmod.entity.movement.MovementRules;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;

/**
 * Walks to a nearby unoccupied bed at night or during thunderstorms (when no monsters are nearby),
 * sleeps in it via {@link CompanionEntity#startSleeping}, and wakes cleanly at dawn.
 */
public class SleepSkill implements CompanionSkill {
    private static final int RADIUS = 16;

    private final BlockPos preferredBed;
    private BlockPos bedHead;
    private int walkTicks;

    public SleepSkill() {
        this(null);
    }

    /** Idle-life variant: only ever uses {@code bed} (the brain picked it inside the stay leash). */
    public SleepSkill(BlockPos bed) {
        this.preferredBed = bed == null ? null : bed.immutable();
    }

    @Override
    public String name() {
        return "sleep";
    }

    @Override
    public String statusLabel() {
        return "Sleeping";
    }

    @Override
    public void start(ServerLevel level, CompanionEntity mob) {
        bedHead = null;
        walkTicks = 0;
    }

    @Override
    public void stop(ServerLevel level, CompanionEntity mob) {
        if (mob.isSleeping()) mob.stopSleeping();
        mob.getNavigation().stop();
    }

    @Override
    public SkillResult tick(ServerLevel level, CompanionEntity mob) {
        if (mob.isSleeping()) {
            if (level.isBrightOutside() && !level.isThundering()) {
                mob.stopSleeping();
                return SkillResult.success("Good morning!");
            }
            if (bedHead == null || !(level.getBlockState(bedHead).getBlock() instanceof BedBlock)) {
                mob.stopSleeping();
                return SkillResult.fail("no_bed");
            }
            if (hasHostilesNearby(level, mob.blockPosition())) {
                mob.stopSleeping();
                return SkillResult.fail("monsters_nearby");
            }
            return SkillResult.running();
        }

        if (hasHostilesNearby(level, mob.blockPosition())) {
            return SkillResult.fail("monsters_nearby");
        }
        if (!SkillRules.canSleepNow(level.isDarkOutside(), level.isThundering(), false, false)) {
            return SkillResult.fail("not_night");
        }

        if (bedHead == null || !isFreeBedHead(level, mob, bedHead)) {
            bedHead = preferredBed != null
                    ? (isFreeBedHead(level, mob, preferredBed) ? preferredBed : null)
                    : findBed(level, mob);
            if (bedHead == null) return SkillResult.fail("no_bed");
        }
        if (hasHostilesNearby(level, bedHead)) {
            return SkillResult.fail("monsters_nearby");
        }

        if (mob.distanceToSqr(bedHead.getX() + 0.5, bedHead.getY(), bedHead.getZ() + 0.5) > 9.0) {
            mob.getNavigation().moveTo(bedHead.getX() + 0.5, bedHead.getY(), bedHead.getZ() + 0.5, 1.05);
            if (++walkTicks > 180) return SkillResult.fail("no_bed");
            return SkillResult.running();
        }

        BlockState headState = level.getBlockState(bedHead);
        if (!(headState.getBlock() instanceof BedBlock) || headState.getValue(BedBlock.OCCUPIED)) {
            bedHead = null;
            return SkillResult.fail("no_bed");
        }

        mob.getNavigation().stop();
        mob.companionLook().lookAt(MovementRules.LookPriority.ACTION, bedHead, 10);
        McCompat.startSleeping(mob, bedHead);
        return SkillResult.running();
    }

    private static boolean hasHostilesNearby(ServerLevel level, BlockPos around) {
        return !level.getEntitiesOfClass(
                Monster.class,
                new net.minecraft.world.phys.AABB(around).inflate(8.0, 5.0, 8.0),
                Monster::isAlive).isEmpty();
    }

    private static BlockPos findBed(ServerLevel level, CompanionEntity mob) {
        BlockPos center = mob.blockPosition();
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.betweenClosed(
                center.offset(-RADIUS, -4, -RADIUS),
                center.offset(RADIUS, 4, RADIUS))) {
            BlockState st = level.getBlockState(p);
            if (!(st.getBlock() instanceof BedBlock)) continue;
            BlockPos head = st.getValue(BedBlock.PART) == BedPart.HEAD
                    ? p.immutable()
                    : p.relative(BedBlock.getConnectedDirection(st)).immutable();
            if (!isFreeBedHead(level, mob, head)) continue;
            double d = mob.distanceToSqr(head.getX() + 0.5, head.getY(), head.getZ() + 0.5);
            if (d < bestD) {
                bestD = d;
                best = head;
            }
        }
        return best;
    }

    private static boolean isFreeBedHead(ServerLevel level, CompanionEntity mob, BlockPos head) {
        BlockState st = level.getBlockState(head);
        if (!(st.getBlock() instanceof BedBlock)) return false;
        if (st.getValue(BedBlock.PART) != BedPart.HEAD) return false;
        if (st.getValue(BedBlock.OCCUPIED)) return false;
        return CompanionProtection.canModify(level, mob, head);
    }
}
