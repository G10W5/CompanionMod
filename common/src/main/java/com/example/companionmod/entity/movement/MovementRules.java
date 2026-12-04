package com.example.companionmod.entity.movement;

/**
 * Pure-Java locomotion, look-priority, and obstacle classification policies shared by
 * movement/navigation runtime classes and unit tests.
 */
public final class MovementRules {
    public static final double SPRINT_DIST = 6.5;
    public static final double SPRINT_DIST_SQ = SPRINT_DIST * SPRINT_DIST;
    public static final double SPRINT_JUMP_DIST = 10.0;
    public static final double SPRINT_JUMP_DIST_SQ = SPRINT_JUMP_DIST * SPRINT_JUMP_DIST;
    public static final int SPRINT_JUMP_COOLDOWN_TICKS = 12;
    public static final int SAFE_FALL_DISTANCE = 3;
    public static final int MAX_WALL_THICKNESS = 2;

    public enum LookPriority {
        IDLE,
        PATH_AHEAD,
        SOUND_OR_GLANCE,
        ACTION,
        COMBAT
    }

    public enum ObstacleAction {
        NONE,
        DIG_WALL,
        BRIDGE_GAP,
        PILLAR_UP,
        DETOUR_HAZARD
    }

    private MovementRules() {}

    public static boolean canSprint(
            int foodLevel,
            boolean inWater,
            boolean onClimbable,
            boolean usingItem,
            boolean injured,
            boolean sitting) {
        return foodLevel > 6 && !inWater && !onClimbable && !usingItem && !injured && !sitting;
    }

    public static boolean shouldSprint(
            double distSqToGoal,
            int foodLevel,
            boolean inWater,
            boolean onClimbable,
            boolean usingItem,
            boolean injured,
            boolean sitting) {
        return canSprint(foodLevel, inWater, onClimbable, usingItem, injured, sitting)
                && distSqToGoal > SPRINT_DIST_SQ;
    }

    public static boolean shouldSprintJump(
            boolean sprinting,
            boolean onGround,
            boolean headroomClear,
            boolean pathAheadStraight,
            double horizontalSpeedSq,
            double distSqToGoal,
            int jumpCooldownTicks) {
        return sprinting
                && onGround
                && headroomClear
                && pathAheadStraight
                && horizontalSpeedSq > 0.008
                && distSqToGoal > SPRINT_JUMP_DIST_SQ
                && jumpCooldownTicks <= 0;
    }

    public static boolean shouldSwimUp(
            boolean inWater,
            boolean underWater,
            double feetY,
            double targetY,
            boolean horizontalCollision) {
        return inWater && (underWater || targetY > feetY + 0.35 || horizontalCollision);
    }

    public static boolean shouldPlayerSwim(
            boolean inWater,
            double waterDepth,
            double distSqToGoal,
            int foodLevel,
            boolean nearShoreExit,
            boolean injured,
            boolean sitting) {
        return inWater && !injured && !sitting && !nearShoreExit
                && waterDepth >= 0.45 && distSqToGoal > 2.25 && foodLevel > 6;
    }

    public static boolean shouldVaultShore(
            boolean inWater,
            double feetY,
            double shoreTopY,
            double horizDistToShore,
            boolean horizontalCollision) {
        return inWater && shoreTopY >= feetY - 0.15 && shoreTopY <= feetY + 1.35
                && (horizDistToShore <= 1.65 || (horizontalCollision && horizDistToShore <= 2.15));
    }

    public static double[] computeShoreVaultVelocity(
            double curVx,
            double curVy,
            double curVz,
            double dirX,
            double dirZ,
            boolean atSurface) {
        double horiz = Math.hypot(dirX, dirZ);
        double nx = horiz > 1e-4 ? dirX / horiz : 0.0;
        double nz = horiz > 1e-4 ? dirZ / horiz : 0.0;
        double vy = Math.max(curVy, atSurface ? 0.42 : 0.36);
        double vx = curVx * 0.45 + nx * 0.18;
        double vz = curVz * 0.45 + nz * 0.18;
        return new double[]{vx, vy, vz};
    }

    public static double computeSwimVerticalVelocity(
            double currentY,
            double targetY,
            double curVy,
            boolean lowAir) {
        if (lowAir) {
            return Math.min(0.24, Math.max(curVy + 0.05, 0.14));
        }
        double delta = targetY - currentY;
        return Math.max(-0.14, Math.min(0.18, delta * 0.25));
    }

    public static boolean isShoreTowardGoal(
            double selfX,
            double selfZ,
            double shoreX,
            double shoreZ,
            double goalX,
            double goalZ) {
        double selfDx = goalX - selfX;
        double selfDz = goalZ - selfZ;
        double shoreDx = goalX - shoreX;
        double shoreDz = goalZ - shoreZ;
        return (shoreDx * shoreDx + shoreDz * shoreDz) < (selfDx * selfDx + selfDz * selfDz) - 0.15;
    }

    public static int climbDirection(boolean onClimbable, double feetY, double targetY) {
        if (!onClimbable) return 0;
        if (targetY > feetY + 0.4) return 1;
        if (targetY < feetY - 0.6) return -1;
        return 0;
    }

    public static boolean canPreemptLook(LookPriority active, int activeHoldTicks, LookPriority incoming) {
        if (incoming == null) return false;
        if (active == null || activeHoldTicks <= 0) return true;
        return incoming.ordinal() >= active.ordinal();
    }

    public static float wrapDegrees(float deg) {
        float d = deg % 360.0f;
        if (d >= 180.0f) d -= 360.0f;
        if (d < -180.0f) d += 360.0f;
        return d;
    }

    public static float clampTurnStep(float currentDeg, float targetDeg, float maxStepDeg) {
        float step = Math.abs(maxStepDeg);
        float delta = wrapDegrees(targetDeg - currentDeg);
        float clamped = Math.max(-step, Math.min(step, delta));
        return wrapDegrees(currentDeg + clamped);
    }

    public static boolean isAimedWithin(
            double eyeX,
            double eyeY,
            double eyeZ,
            float headYawDeg,
            float pitchDeg,
            double tx,
            double ty,
            double tz,
            double maxAngleDeg) {
        double dx = tx - eyeX;
        double dy = ty - eyeY;
        double dz = tz - eyeZ;
        double horiz = Math.hypot(dx, dz);
        if (horiz < 1e-4 && Math.abs(dy) < 1e-4) return true;
        float targetYaw = (float) (Math.atan2(dz, dx) * (180.0 / Math.PI) - 90.0);
        float targetPitch = (float) (-Math.atan2(dy, horiz) * (180.0 / Math.PI));
        return Math.abs(wrapDegrees(targetYaw - headYawDeg)) <= maxAngleDeg
                && Math.abs(targetPitch - pitchDeg) <= maxAngleDeg;
    }

    public static ObstacleAction classifyObstacle(
            boolean wallBlocked,
            int wallThickness,
            boolean gapAhead,
            boolean hasScaffold,
            boolean targetHighAbove,
            boolean hazardAhead) {
        if (hazardAhead) return ObstacleAction.DETOUR_HAZARD;
        if (wallBlocked && wallThickness >= 1 && wallThickness <= MAX_WALL_THICKNESS) {
            return ObstacleAction.DIG_WALL;
        }
        if (gapAhead && hasScaffold) return ObstacleAction.BRIDGE_GAP;
        if (targetHighAbove && hasScaffold) return ObstacleAction.PILLAR_UP;
        return ObstacleAction.NONE;
    }
}
