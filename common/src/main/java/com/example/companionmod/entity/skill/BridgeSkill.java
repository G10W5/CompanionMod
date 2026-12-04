package com.example.companionmod.entity.skill;

import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.movement.ObstacleSkills;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

import java.util.function.Predicate;

/**
 * Composable bridging skill: walks across air gaps in a horizontal direction by placing
 * scaffold blocks underfoot through {@link ObstacleSkills#tryPlaceBridgeBlock}.
 */
public class BridgeSkill implements CompanionSkill {
    public static final int MAX_BRIDGE_RUN = 12;

    private final Direction direction;
    private final int maxSteps;
    private final boolean allowLogs;
    private final Predicate<BlockState> exclude;

    private int stepsDone;
    private int walkTicks;
    private BlockPos stepTarget;

    public BridgeSkill(Direction direction, int steps, boolean allowLogs, Predicate<BlockState> exclude) {
        this.direction = (direction != null && direction.getAxis().isHorizontal()) ? direction : Direction.NORTH;
        this.maxSteps = Math.max(1, Math.min(MAX_BRIDGE_RUN, steps));
        this.allowLogs = allowLogs;
        this.exclude = exclude == null ? st -> false : exclude;
    }

    @Override
    public String name() {
        return "bridge";
    }

    @Override
    public String statusLabel() {
        return "Bridging";
    }

    @Override
    public void start(ServerLevel level, CompanionEntity mob) {
        stepsDone = 0;
        walkTicks = 0;
        stepTarget = null;
    }

    @Override
    public void stop(ServerLevel level, CompanionEntity mob) {
        mob.getNavigation().stop();
        stepTarget = null;
    }

    @Override
    public SkillResult tick(ServerLevel level, CompanionEntity mob) {
        if (stepTarget != null) {
            if (Math.abs(mob.getX() - (stepTarget.getX() + 0.5)) < 0.45
                    && Math.abs(mob.getZ() - (stepTarget.getZ() + 0.5)) < 0.45
                    && Math.abs(mob.getY() - stepTarget.getY()) < 0.6) {
                stepTarget = null;
                walkTicks = 0;
                if (++stepsDone >= maxSteps) {
                    return SkillResult.success("Bridged " + stepsDone + " blocks");
                }
            } else {
                mob.getMoveControl().setWantedPosition(stepTarget.getX() + 0.5, stepTarget.getY(), stepTarget.getZ() + 0.5, 1.05);
                if (++walkTicks > 50) {
                    return SkillResult.fail("blocked");
                }
                return SkillResult.running();
            }
        }

        if (!mob.onGround() && !mob.isInWater()) return SkillResult.running();
        BlockPos stand = mob.blockPosition().relative(direction);
        BlockPos floor = stand.below();
        if (!ObstacleSkills.isPassable(level, stand) || !ObstacleSkills.isPassable(level, stand.above())) {
            return SkillResult.fail("blocked");
        }
        if (!level.getFluidState(floor).isEmpty()) {
            return SkillResult.fail("hazard");
        }
        if (ObstacleSkills.isPassable(level, floor)) {
            if (!placeBridgeCell(level, mob, floor, allowLogs, exclude)) {
                return SkillResult.fail("no_scaffold");
            }
        }
        stepTarget = stand.immutable();
        walkTicks = 0;
        mob.getMoveControl().setWantedPosition(stepTarget.getX() + 0.5, stepTarget.getY(), stepTarget.getZ() + 0.5, 1.05);
        return SkillResult.running();
    }

    /** Places a single bridge floor block at {@code cell} using player rules. */
    public static boolean placeBridgeCell(
            ServerLevel level,
            CompanionEntity mob,
            BlockPos cell,
            boolean allowLogs,
            Predicate<BlockState> exclude) {
        return ObstacleSkills.tryPlaceBridgeBlock(level, mob, cell, allowLogs, exclude);
    }
}
