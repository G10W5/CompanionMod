package com.example.companionmod.entity.skill;

import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.brain.BrainRules;
import com.example.companionmod.entity.brain.IdleLifeRules;
import com.example.companionmod.entity.movement.MovementRules;
import com.example.companionmod.entity.movement.ObstacleSkills;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;

/**
 * Short anchor-leashed idle stroll or return-to-anchor skill that never overwrites {@link CompanionEntity#anchor()}.
 */
public class IdleStrollSkill implements CompanionSkill {
    private static final int[] SEARCH_DY = {0, 1, -1, 2, -2, 3, -3};
    private static final int MAX_WALK_TICKS = 160;

    private final BlockPos anchor;
    private final BlockPos requestedTarget;
    private final boolean returningHome;
    private BlockPos destination;
    private int walkTicks;
    private int pauseTicks;

    private IdleStrollSkill(BlockPos anchor, BlockPos targetPos, boolean returningHome) {
        this.anchor = anchor == null ? BlockPos.ZERO : anchor.immutable();
        this.requestedTarget = targetPos == null ? this.anchor : targetPos.immutable();
        this.returningHome = returningHome;
    }

    public static IdleStrollSkill returnHome(BlockPos anchor) {
        return new IdleStrollSkill(anchor, anchor, true);
    }

    public static IdleStrollSkill stroll(BlockPos anchor, BlockPos targetPos) {
        return new IdleStrollSkill(anchor, targetPos, false);
    }

    /** Finds an indoor-safe, fluid-free, sturdy standable cell near {@code hint} inside the stay leash. */
    public static BlockPos findSafeStandable(ServerLevel level, BlockPos hint, BlockPos anchor) {
        if (level == null || hint == null || anchor == null) return null;
        for (int dy : SEARCH_DY) {
            BlockPos p = new BlockPos(hint.getX(), hint.getY() + dy, hint.getZ());
            if (!IdleLifeRules.targetInLeash(
                    p.getX(), p.getY(), p.getZ(),
                    anchor.getX(), anchor.getY(), anchor.getZ(),
                    BrainRules.STAY_LEASH_BLOCKS, 4)) {
                continue;
            }
            BlockPos floor = p.below();
            if (!level.getFluidState(p).isEmpty() || !level.getFluidState(floor).isEmpty()) continue;
            if (!level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)) continue;
            if (ObstacleSkills.isHazardFloor(level, floor)) continue;
            if (!ObstacleSkills.isPassable(level, p) || !ObstacleSkills.isPassable(level, p.above())) continue;
            return p.immutable();
        }
        return null;
    }

    @Override
    public String name() {
        return returningHome ? "return_home" : "stroll";
    }

    @Override
    public String statusLabel() {
        return returningHome ? "Heading back" : "Strolling";
    }

    @Override
    public void start(ServerLevel level, CompanionEntity mob) {
        if (returningHome) {
            BlockPos safe = findSafeStandable(level, anchor, anchor);
            destination = safe != null ? safe : anchor;
        } else {
            destination = requestedTarget;
        }
        walkTicks = 0;
        pauseTicks = -1;
    }

    @Override
    public void stop(ServerLevel level, CompanionEntity mob) {
        mob.getNavigation().stop();
    }

    @Override
    public SkillResult tick(ServerLevel level, CompanionEntity mob) {
        if (pauseTicks >= 0) {
            mob.getNavigation().stop();
            if (--pauseTicks <= 0) {
                return SkillResult.success(returningHome ? "Back at camp" : "Done strolling");
            }
            return SkillResult.running();
        }

        if (destination == null) {
            return SkillResult.fail("unreachable");
        }

        boolean arrivedAtDest = mob.distanceToSqr(destination.getX() + 0.5, destination.getY(), destination.getZ() + 0.5) <= 2.2 * 2.2;
        boolean arrivedHome = returningHome
                && IdleLifeRules.isAtHome(mob.getBlockX(), mob.getBlockZ(), anchor.getX(), anchor.getZ())
                && Math.abs(mob.getBlockY() - anchor.getY()) <= 3;

        if (arrivedAtDest || arrivedHome) {
            mob.getNavigation().stop();
            if (returningHome) {
                return SkillResult.success("Back at camp");
            }
            pauseTicks = 30 + mob.getRandom().nextInt(31);
            return SkillResult.running();
        }

        double speed = returningHome ? 1.0 : 0.78;
        mob.getNavigation().moveTo(destination.getX() + 0.5, destination.getY(), destination.getZ() + 0.5, speed);
        mob.companionLook().lookAt(MovementRules.LookPriority.PATH_AHEAD, destination.getX() + 0.5, destination.getY() + 1.0, destination.getZ() + 0.5, 4);
        if (++walkTicks > MAX_WALK_TICKS) {
            return SkillResult.fail("unreachable");
        }
        return SkillResult.running();
    }
}
