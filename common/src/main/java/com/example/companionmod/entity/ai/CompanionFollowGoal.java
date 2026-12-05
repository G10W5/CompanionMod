package com.example.companionmod.entity.ai;

import com.example.companionmod.compat.McCompat;
import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.HungerRules;
import com.example.companionmod.entity.actor.PlayerActor;
import com.example.companionmod.entity.movement.MovementRules;
import com.example.companionmod.entity.movement.ObstacleSkills;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumSet;
import java.util.List;

/**
 * Walk to the owner when farther than startDist and stop at stopDist. Breaches 1–2 block natural
 * obstructions, bridges gaps, or pillars short ledges when stuck nearby; teleports only on stuck > 64m catch-up.
 */
public class CompanionFollowGoal extends Goal {
    private final CompanionEntity mob;
    private final double speed, startSq, stopSq;
    private Player owner;
    private int recalc, stuck, followStuck, breakTicks;
    private double bestDistSq, obstacleProgressSq;
    private final Deque<BlockPos> breachQueue = new ArrayDeque<>();
    private final ObstacleSkills.PillarRunner pillarRunner = new ObstacleSkills.PillarRunner();
    private BlockPos breaking;
    private float breakDamage;

    public CompanionFollowGoal(CompanionEntity mob, double speed, double startDist, double stopDist, double teleportDist) {
        this.mob = mob;
        this.speed = speed;
        this.startSq = startDist * startDist;
        this.stopSq = stopDist * stopDist;   // teleportDist kept for callers; catch-up rules control warps
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        if (mob.isInjured() || mob.moveMode() != CompanionEntity.MoveMode.FOLLOW) return false;
        Player o = mob.getOwner();
        if (o == null || o.isSpectator() || o.level() != mob.level()) return false;
        owner = o;
        return mob.distanceToSqr(o) >= startSq;
    }

    @Override
    public boolean canContinueToUse() {
        return !mob.isInjured() && mob.moveMode() == CompanionEntity.MoveMode.FOLLOW && owner != null && owner.isAlive()
                && owner.level() == mob.level() && mob.distanceToSqr(owner) > stopSq;
    }

    @Override
    public void start() {
        recalc = 0;
        stuck = 0;
        followStuck = 0;
        bestDistSq = Double.MAX_VALUE;
        obstacleProgressSq = Double.MAX_VALUE;
        breachQueue.clear();
        pillarRunner.reset();
        breaking = null;
        breakDamage = 0f;
        breakTicks = 0;
    }

    @Override
    public void stop() {
        mob.setSprinting(false);
        if (breaking != null && mob.level() instanceof ServerLevel sl) {
            sl.destroyBlockProgress(mob.getId(), breaking, -1);
        }
        breaking = null;
        breakDamage = 0f;
        breakTicks = 0;
        breachQueue.clear();
        pillarRunner.reset();
        mob.getNavigation().stop();
        owner = null;
        bestDistSq = Double.MAX_VALUE;
        obstacleProgressSq = Double.MAX_VALUE;
    }

    @Override
    public void tick() {
        double d = mob.distanceToSqr(owner);
        if (d <= 36.0) {
            mob.companionLook().lookAt(MovementRules.LookPriority.PATH_AHEAD, owner, 4);
        }

        if (mob.level() instanceof ServerLevel level) {
            if (breaking != null) {
                tickBreaking(level);
                return;
            }
            if (!breachQueue.isEmpty()) {
                BlockPos next = breachQueue.poll();
                if (!ObstacleSkills.isPassable(level, next) && ObstacleSkills.isSafeToBreak(level, mob, next)) {
                    breaking = next;
                    breakDamage = 0f;
                    breakTicks = 0;
                    mob.equipBestToolFor(level.getBlockState(next));
                    mob.companionLook().lookAt(MovementRules.LookPriority.ACTION, next, 8);
                    McCompat.swing(mob, InteractionHand.MAIN_HAND, true);
                    return;
                }
                if (breachQueue.isEmpty()) {
                    followStuck = 0;
                    recalc = 0;
                }
            }
            if (pillarRunner.isActive()) {
                if (d <= stopSq || owner.blockPosition().getY() <= mob.blockPosition().getY()) {
                    pillarRunner.reset();
                    followStuck = 0;
                } else {
                    ObstacleSkills.PillarRunner.Outcome out = pillarRunner.step(
                            level, mob, false, st -> false,
                            placed -> followStuck = 0,
                            breachQueue::add);
                    if (out == ObstacleSkills.PillarRunner.Outcome.WORKING
                            || out == ObstacleSkills.PillarRunner.Outcome.NEED_HEADROOM_BREAK) {
                        return;
                    }
                    followStuck = 0;
                    recalc = 0;
                }
            }
        }

        double catchUpSq = HungerRules.CATCHUP_DIST * HungerRules.CATCHUP_DIST;
        if (d > catchUpSq) {
            if (d + 4.0 < bestDistSq) {
                bestDistSq = d;
                stuck = 0;
            } else {
                stuck++;
                if (HungerRules.shouldSameDimCatchUp(d, stuck)) {
                    mob.teleportNear(owner);
                    stuck = 0;
                    bestDistSq = Double.MAX_VALUE;
                    return;
                }
            }
        } else {
            stuck = 0;
            bestDistSq = d;
        }

        if (d > 36.0 && d <= catchUpSq && mob.level() instanceof ServerLevel level) {
            if (d + 1.0 < obstacleProgressSq) {
                obstacleProgressSq = d;
                followStuck = 0;
            } else if (mob.getNavigation().isDone() || mob.horizontalCollision
                    || mob.getDeltaMovement().horizontalDistanceSqr() < 0.0025) {
                if (++followStuck >= 40) {
                    tryRecoverObstacle(level);
                    return;
                }
            }
        } else {
            followStuck = 0;
            obstacleProgressSq = d;
        }

        if (--recalc > 0) return;
        recalc = adjustedTickDelay(5);
        mob.getNavigation().moveTo(owner, speed);
    }

    private void tickBreaking(ServerLevel level) {
        BlockState st = level.getBlockState(breaking);
        if (st.isAir() || mob.getEyePosition().distanceToSqr(Vec3.atCenterOf(breaking)) > PlayerActor.BLOCK_REACH_SQ) {
            cancelFollowBreak(level);
            return;
        }
        mob.getNavigation().stop();
        mob.companionLook().lookAt(MovementRules.LookPriority.ACTION, breaking, 8);
        mob.equipBestToolFor(st);
        if (++breakTicks % 4 == 1) McCompat.swing(mob, InteractionHand.MAIN_HAND, true);
        float step = PlayerActor.destroyProgressPerTick(level, mob, breaking);
        if (step <= 0f) {
            cancelFollowBreak(level);
            return;
        }
        breakDamage += step;
        level.destroyBlockProgress(mob.getId(), breaking, Math.min(9, (int) (breakDamage * 10.0f)));
        if (breakDamage < 1.0f) return;

        BlockPos donePos = breaking;
        level.destroyBlockProgress(mob.getId(), donePos, -1);
        breaking = null;
        breakDamage = 0f;
        breakTicks = 0;
        PlayerActor.destroyBlock(level, mob, donePos);
        mob.collectNearbyItems();
        if (breachQueue.isEmpty()) {
            followStuck = 0;
            recalc = 0;
        }
    }

    private void cancelFollowBreak(ServerLevel level) {
        if (breaking != null) level.destroyBlockProgress(mob.getId(), breaking, -1);
        breaking = null;
        breakDamage = 0f;
        breakTicks = 0;
    }

    private void tryRecoverObstacle(ServerLevel level) {
        followStuck = 0;
        obstacleProgressSq = mob.distanceToSqr(owner);
        Direction dir = horizontalDirToOwner();
        BlockPos ahead = mob.blockPosition().relative(dir);

        if (ObstacleSkills.isPassable(level, ahead)
                && ObstacleSkills.isPassable(level, ahead.below())
                && level.getFluidState(ahead.below()).isEmpty()
                && ObstacleSkills.tryPlaceBridgeBlock(level, mob, ahead.below(), false, st -> false)) {
            mob.getMoveControl().setWantedPosition(ahead.getX() + 0.5, ahead.getY(), ahead.getZ() + 0.5, speed);
            recalc = 0;
            return;
        }

        int dy = owner.blockPosition().getY() - mob.blockPosition().getY();
        int hDist = Math.max(Math.abs(owner.blockPosition().getX() - mob.blockPosition().getX()),
                Math.abs(owner.blockPosition().getZ() - mob.blockPosition().getZ()));
        if (dy >= 2 && dy <= 5 && hDist <= 6 && ObstacleSkills.findScaffoldSlot(mob, false, st -> false) >= 0) {
            pillarRunner.start(owner.blockPosition());
            return;
        }

        List<BlockPos> breach = ObstacleSkills.planWallBreach(level, mob, dir, MovementRules.MAX_WALL_THICKNESS, true);
        if (!breach.isEmpty()) {
            breachQueue.addAll(breach);
            recalc = 0;
        }
    }

    private Direction horizontalDirToOwner() {
        double dx = owner.getX() - mob.getX();
        double dz = owner.getZ() - mob.getZ();
        if (Math.abs(dx) >= Math.abs(dz)) return dx >= 0 ? Direction.EAST : Direction.WEST;
        return dz >= 0 ? Direction.SOUTH : Direction.NORTH;
    }
}
