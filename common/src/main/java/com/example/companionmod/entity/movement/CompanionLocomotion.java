package com.example.companionmod.entity.movement;

import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.actor.PlayerActor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Player-like locomotion layer: handles lava escape, horizontal player swimming & reliable shore
 * exit, ladder/vine climbing, food-gated sprinting, and safe straight-away sprint-jumping.
 */
public class CompanionLocomotion {
    private final CompanionEntity mob;
    private int sprintJumpCooldown;
    private int waterStuckTicks;
    private BlockPos waterEscapeShore;

    public CompanionLocomotion(CompanionEntity mob) {
        this.mob = mob;
    }

    public void tick(ServerLevel level) {
        if (mob.isInjured()) {
            if (mob.isSprinting()) mob.setSprinting(false);
            if (mob.isSwimming()) mob.setSwimming(false);
            if (mob.isInWater()) mob.getJumpControl().jump();
            waterStuckTicks = 0;
            waterEscapeShore = null;
            return;
        }
        if (mob.isSitting() || mob.isSleeping()) {
            if (mob.isSprinting()) mob.setSprinting(false);
            if (mob.isSwimming()) mob.setSwimming(false);
            waterStuckTicks = 0;
            waterEscapeShore = null;
            return;
        }
        if (sprintJumpCooldown > 0) sprintJumpCooldown--;

        if (mob.isInLava()) {
            if (mob.isSprinting()) mob.setSprinting(false);
            if (mob.isSwimming()) mob.setSwimming(false);
            waterStuckTicks = 0;
            waterEscapeShore = null;
            mob.getJumpControl().jump();
            BlockPos shore = findNearestDryEscape(level, mob.blockPosition());
            if (shore != null) {
                mob.getMoveControl().setWantedPosition(shore.getX() + 0.5, shore.getY(), shore.getZ() + 0.5, 1.25);
            }
            return;
        }

        if (mob.isInWater()) {
            tickWaterLocomotion(level);
            return;
        }

        waterStuckTicks = 0;
        waterEscapeShore = null;
        if (mob.isSwimming()) mob.setSwimming(false);
        if (mob.hasPose(Pose.SWIMMING) && mob.canStandUpSafely()) {
            mob.setPose(Pose.STANDING);
        }

        if (mob.onClimbable()) {
            if (mob.isSprinting()) mob.setSprinting(false);
            Path path = mob.getNavigation().getPath();
            if (path != null && !mob.getNavigation().isDone()) {
                BlockPos next = path.getNextNodePos();
                int dir = MovementRules.climbDirection(true, mob.getY(), next.getY());
                Vec3 v = mob.getDeltaMovement();
                BlockPos me = mob.blockPosition();
                if (dir > 0) {
                    double cx = me.getX() + 0.5;
                    double cz = me.getZ() + 0.5;
                    mob.getMoveControl().setWantedPosition(cx, next.getY(), cz, 0.8);
                    mob.setDeltaMovement((cx - mob.getX()) * 0.2, Math.max(v.y, 0.19), (cz - mob.getZ()) * 0.2);
                } else if (dir < 0) {
                    mob.getMoveControl().setWantedPosition(next.getX() + 0.5, next.getY(), next.getZ() + 0.5, 0.8);
                    mob.setDeltaMovement(v.x * 0.5, Math.max(v.y, -0.15), v.z * 0.5);
                } else {
                    mob.getMoveControl().setWantedPosition(next.getX() + 0.5, next.getY(), next.getZ() + 0.5, 1.0);
                    if (next.getY() >= me.getY() && v.y < 0.12) {
                        mob.setDeltaMovement(v.x, 0.12, v.z);
                    }
                }
            }
            return;
        }

        Path path = mob.getNavigation().getPath();
        if (path != null && !mob.getNavigation().isDone() && path.getEndNode() != null) {
            BlockPos end = path.getEndNode().asBlockPos();
            double distSq = mob.distanceToSqr(end.getX() + 0.5, end.getY(), end.getZ() + 0.5);
            boolean sprint = MovementRules.shouldSprint(distSq, mob.foodLevel(), false, false, mob.isUsingItem(), false, false);
            mob.setSprinting(sprint);

            boolean headroomClear = isHeadroomClearForJump(level, mob, path);
            boolean straight = isPathStraightAhead(path, mob);
            Vec3 dm = mob.getDeltaMovement();
            double hSpeedSq = dm.x * dm.x + dm.z * dm.z;
            if (MovementRules.shouldSprintJump(sprint, mob.onGround(), headroomClear, straight, hSpeedSq, distSq, sprintJumpCooldown)) {
                mob.getJumpControl().jump();
                sprintJumpCooldown = MovementRules.SPRINT_JUMP_COOLDOWN_TICKS;
            }
        } else if (mob.isSprinting()) {
            mob.setSprinting(false);
        }
    }

    private void tickWaterLocomotion(ServerLevel level) {
        int surfaceY = findWaterSurfaceY(level, mob.blockPosition());
        double waterDepth = mob.getFluidHeight(FluidTags.WATER);
        Path path = mob.getNavigation().getPath();

        Vec3 goalTarget = null;
        if (path != null && !mob.getNavigation().isDone()) {
            BlockPos next = path.getNextNodePos();
            BlockPos end = path.getEndNode() != null ? path.getEndNode().asBlockPos() : next;
            goalTarget = new Vec3(end.getX() + 0.5, end.getY(), end.getZ() + 0.5);
            if (waterEscapeShore != null && mob.blockPosition().distSqr(waterEscapeShore) <= 2) {
                waterEscapeShore = null;
            }
        } else if (waterEscapeShore != null) {
            if (!isDryShoreStandSpot(level, waterEscapeShore) || mob.blockPosition().distSqr(waterEscapeShore) <= 1) {
                waterEscapeShore = null;
            } else {
                goalTarget = Vec3.atBottomCenterOf(waterEscapeShore);
            }
        } else if (mob.moveMode() == CompanionEntity.MoveMode.FOLLOW) {
            Player owner = mob.getOwner();
            if (owner != null && owner.isAlive() && owner.level() == level && !owner.isInWater() && mob.distanceToSqr(owner) > 9.0) {
                goalTarget = owner.position();
            }
        }

        BlockPos shoreExit = findAdjacentDryShore(level, mob, surfaceY, path, goalTarget);
        if (shoreExit != null) {
            double cx = shoreExit.getX() + 0.5;
            double cz = shoreExit.getZ() + 0.5;
            double horizDist = Math.hypot(cx - mob.getX(), cz - mob.getZ());
            if (MovementRules.shouldVaultShore(true, mob.getY(), shoreExit.getY(), horizDist, mob.horizontalCollision)) {
                exitSwimPose();
                mob.companionLook().lookAt(MovementRules.LookPriority.PATH_AHEAD, cx, shoreExit.getY() + 1.0, cz, 4);
                mob.getMoveControl().setWantedPosition(cx, shoreExit.getY(), cz, 1.25);
                mob.getJumpControl().jump();
                if (mob.getY() < shoreExit.getY() - 0.05 && (mob.horizontalCollision || horizDist < 1.35)) {
                    Vec3 dm = mob.getDeltaMovement();
                    double[] vel = MovementRules.computeShoreVaultVelocity(
                            dm.x, dm.y, dm.z, cx - mob.getX(), cz - mob.getZ(), mob.getY() >= surfaceY + 0.1);
                    mob.setDeltaMovement(vel[0], vel[1], vel[2]);
                }
                waterStuckTicks = 0;
                return;
            }
        }

        if (goalTarget != null && (mob.horizontalCollision
                || mob.getDeltaMovement().horizontalDistanceSqr() < 0.0025
                || mob.getNavigation().isDone())) {
            waterStuckTicks++;
            if (waterStuckTicks == 25 || (waterStuckTicks > 25 && waterStuckTicks % 30 == 0)) {
                BlockPos escape = findNearestShoreExit(level, mob.blockPosition(), goalTarget, 10);
                if (escape != null) {
                    waterEscapeShore = escape;
                    mob.getNavigation().moveTo(escape.getX() + 0.5, escape.getY(), escape.getZ() + 0.5, 1.25);
                    mob.getMoveControl().setWantedPosition(escape.getX() + 0.5, escape.getY(), escape.getZ() + 0.5, 1.25);
                }
            }
            if (waterStuckTicks >= 70 && waterEscapeShore == null) {
                tryCarveOrStepOutOfWater(level);
                waterStuckTicks = 20;
            }
        } else {
            waterStuckTicks = 0;
        }

        Vec3 swimDest = waterEscapeShore != null
                ? Vec3.atBottomCenterOf(waterEscapeShore)
                : (path != null && !mob.getNavigation().isDone() ? Vec3.atBottomCenterOf(path.getNextNodePos()) : goalTarget);

        double distSq = swimDest == null ? 0.0 : mob.distanceToSqr(swimDest.x, mob.getY(), swimDest.z);
        if (swimDest != null && MovementRules.shouldPlayerSwim(
                true, waterDepth, distSq, mob.foodLevel(), false, false, false)) {
            mob.setSprinting(true);
            mob.setSwimming(true);
            if (!mob.hasPose(Pose.SWIMMING)) mob.setPose(Pose.SWIMMING);

            boolean lowAir = mob.getAirSupply() < mob.getMaxAirSupply() / 2;
            double desiredY = lowAir
                    ? surfaceY + 0.65
                    : Math.min(surfaceY + 0.15, Math.max(swimDest.y, surfaceY - 0.45));
            mob.companionLook().lookAt(MovementRules.LookPriority.PATH_AHEAD, swimDest.x, desiredY + 0.35, swimDest.z, 4);
            mob.getMoveControl().setWantedPosition(swimDest.x, desiredY, swimDest.z, 1.25);

            Vec3 dm = mob.getDeltaMovement();
            double dx = swimDest.x - mob.getX();
            double dz = swimDest.z - mob.getZ();
            double horiz = Math.hypot(dx, dz);
            double vx = dm.x;
            double vz = dm.z;
            if (horiz > 0.2 && dm.horizontalDistanceSqr() < 0.032) {
                double boost = 0.045;
                vx = Math.max(-0.26, Math.min(0.26, dm.x + (dx / horiz) * boost));
                vz = Math.max(-0.26, Math.min(0.26, dm.z + (dz / horiz) * boost));
            }
            double vy = MovementRules.computeSwimVerticalVelocity(mob.getY(), desiredY, dm.y, lowAir);
            mob.setDeltaMovement(vx, vy, vz);
            if (lowAir || mob.getY() < surfaceY - 0.55) {
                mob.getJumpControl().jump();
            }
            return;
        }

        exitSwimPose();
        double targetY = mob.getY() + 1.0;
        if (path != null && !mob.getNavigation().isDone() && !mob.isUnderWater()) {
            targetY = path.getNextNodePos().getY();
        }
        if (MovementRules.shouldSwimUp(true, mob.isUnderWater(), mob.getY(), targetY, mob.horizontalCollision)
                || waterDepth > mob.getFluidJumpThreshold()) {
            mob.getJumpControl().jump();
            if (mob.isUnderWater() || mob.horizontalCollision) {
                Vec3 v = mob.getDeltaMovement();
                if (v.y < 0.16) {
                    mob.setDeltaMovement(v.x, Math.min(0.22, v.y + 0.06), v.z);
                }
            }
        }
    }

    private void exitSwimPose() {
        if (mob.isSprinting()) mob.setSprinting(false);
        if (mob.isSwimming()) mob.setSwimming(false);
        if (mob.hasPose(Pose.SWIMMING) && mob.canStandUpSafely()) {
            mob.setPose(Pose.STANDING);
        }
    }

    private int findWaterSurfaceY(ServerLevel level, BlockPos pos) {
        int y = pos.getY();
        for (int i = 0; i < 6; i++) {
            BlockPos check = new BlockPos(pos.getX(), y + 1, pos.getZ());
            if (!level.getFluidState(check).is(FluidTags.WATER)) break;
            y++;
        }
        return y;
    }

    private BlockPos findAdjacentDryShore(
            ServerLevel level,
            CompanionEntity mob,
            int surfaceY,
            Path path,
            Vec3 goalTarget) {
        if (path != null && !mob.getNavigation().isDone()) {
            int idx = Math.max(0, path.getNextNodeIndex());
            int end = Math.min(idx + 2, path.getNodeCount() - 1);
            for (int i = idx; i <= end; i++) {
                BlockPos np = path.getNodePos(i);
                if (isDryShoreStandSpot(level, np)) return np;
            }
        }

        if (goalTarget == null) return null;

        BlockPos origin = mob.blockPosition();
        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        int minY = Math.min(origin.getY(), surfaceY);
        int maxY = Math.max(origin.getY() + 1, surfaceY + 1);
        for (int y = minY; y <= maxY; y++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) continue;
                    BlockPos p = new BlockPos(origin.getX() + dx, y, origin.getZ() + dz);
                    if (!isDryShoreStandSpot(level, p)) continue;
                    boolean toward = p.equals(waterEscapeShore)
                            || MovementRules.isShoreTowardGoal(
                                    mob.getX(), mob.getZ(), p.getX() + 0.5, p.getZ() + 0.5, goalTarget.x, goalTarget.z);
                    if (!toward) continue;
                    double score = goalTarget.distanceToSqr(p.getX() + 0.5, p.getY(), p.getZ() + 0.5);
                    if (score < bestScore) {
                        bestScore = score;
                        best = p;
                    }
                }
            }
        }
        return best;
    }

    private static BlockPos findNearestShoreExit(ServerLevel level, BlockPos origin, Vec3 goalTarget, int radius) {
        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        for (int dy = -1; dy <= 2; dy++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (dx == 0 && dz == 0 && dy <= 0) continue;
                    BlockPos p = origin.offset(dx, dy, dz);
                    if (!isDryShoreStandSpot(level, p)) continue;
                    boolean touchesWater = false;
                    for (Direction d : Direction.Plane.HORIZONTAL) {
                        if (level.getFluidState(p.relative(d)).is(FluidTags.WATER)
                                || level.getFluidState(p.relative(d).below()).is(FluidTags.WATER)) {
                            touchesWater = true;
                            break;
                        }
                    }
                    if (!touchesWater) continue;
                    double distSelf = Math.sqrt(origin.distSqr(p));
                    double distGoal = goalTarget == null ? 0.0
                            : Math.sqrt(goalTarget.distanceToSqr(p.getX() + 0.5, p.getY(), p.getZ() + 0.5));
                    double score = distSelf + distGoal * 0.65;
                    if (score < bestScore) {
                        bestScore = score;
                        best = p;
                    }
                }
            }
        }
        return best;
    }

    private static boolean isDryShoreStandSpot(ServerLevel level, BlockPos standPos) {
        BlockPos below = standPos.below();
        if (!level.getFluidState(standPos).isEmpty() || !level.getFluidState(below).isEmpty()) return false;
        if (!level.getFluidState(standPos.above()).isEmpty()) return false;
        if (ObstacleSkills.isHazardFloor(level, below)) return false;
        VoxelShape floor = level.getBlockState(below).getCollisionShape(level, below);
        if (floor.isEmpty() || floor.max(Direction.Axis.Y) > 1.0) return false;
        return level.getBlockState(standPos).getCollisionShape(level, standPos).isEmpty()
                && level.getBlockState(standPos.above()).getCollisionShape(level, standPos.above()).isEmpty();
    }

    private void tryCarveOrStepOutOfWater(ServerLevel level) {
        BlockPos me = mob.blockPosition();
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            BlockPos stepWall = me.relative(dir).above();
            BlockState st = level.getBlockState(stepWall);
            if (!st.isAir() && ObstacleSkills.isNaturalTerrain(st)
                    && ObstacleSkills.isSafeToBreak(level, mob, stepWall)) {
                PlayerActor.destroyBlock(level, mob, stepWall);
                return;
            }
        }
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            BlockPos stepPos = me.relative(dir);
            if (ObstacleSkills.isPassable(level, stepPos)
                    && ObstacleSkills.isPassable(level, stepPos.above())
                    && !level.getFluidState(stepPos.below()).isEmpty()) {
                int slot = ObstacleSkills.findScaffoldSlot(mob, false, s -> false);
                if (slot >= 0 && PlayerActor.placeBlockFromSlot(level, mob, slot, stepPos)) {
                    return;
                }
            }
        }
    }

    private static BlockPos findNearestDryEscape(ServerLevel level, BlockPos origin) {
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (int dy = 0; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    if (dx == 0 && dz == 0 && dy == 0) continue;
                    BlockPos p = origin.offset(dx, dy, dz);
                    if (!isDryShoreStandSpot(level, p)) continue;
                    double d = origin.distSqr(p);
                    if (d < bestDist) {
                        bestDist = d;
                        best = p;
                    }
                }
            }
        }
        return best;
    }

    private static boolean isHeadroomClearForJump(ServerLevel level, CompanionEntity mob, Path path) {
        BlockPos me = mob.blockPosition();
        if (!level.getBlockState(me.above(2)).getCollisionShape(level, me.above(2)).isEmpty()) return false;
        int idx = Math.max(0, path.getNextNodeIndex());
        int end = Math.min(idx + 1, path.getNodeCount() - 1);
        for (int i = idx; i <= end; i++) {
            BlockPos np = path.getNodePos(i);
            if (Math.abs(np.getY() - me.getY()) > 1) return false;
            BlockState st = level.getBlockState(np);
            if (st.getBlock() instanceof DoorBlock || st.getBlock() instanceof FenceGateBlock) return false;
            if (!level.getFluidState(np).isEmpty() || !level.getFluidState(np.below()).isEmpty()) return false;
            if (!level.getBlockState(np.above(2)).getCollisionShape(level, np.above(2)).isEmpty()) return false;
            if (level.getBlockState(np.below()).getCollisionShape(level, np.below()).isEmpty()) return false;
        }
        return true;
    }

    private static boolean isPathStraightAhead(Path path, CompanionEntity mob) {
        int idx = path.getNextNodeIndex();
        if (idx < 0 || idx + 1 >= path.getNodeCount()) return false;
        BlockPos n0 = path.getNodePos(idx);
        BlockPos n1 = path.getNodePos(idx + 1);
        if (n0.getY() != mob.blockPosition().getY() || n1.getY() != n0.getY()) return false;
        double dx1 = n0.getX() + 0.5 - mob.getX();
        double dz1 = n0.getZ() + 0.5 - mob.getZ();
        double dx2 = n1.getX() - n0.getX();
        double dz2 = n1.getZ() - n0.getZ();
        double l1 = Math.hypot(dx1, dz1);
        double l2 = Math.hypot(dx2, dz2);
        if (l1 < 0.2 || l2 < 0.2) return false;
        double dot = (dx1 * dx2 + dz1 * dz2) / (l1 * l2);
        return dot > 0.7;
    }
}
