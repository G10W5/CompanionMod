package com.example.companionmod.entity.combat;

import java.util.List;

/**
 * Pure-Java combat targeting and multi-enemy group spacing policies shared by runtime combat goals
 * and unit tests.
 */
public final class CombatRules {
    public static final double IDEAL_MIN_DIST = 2.45;
    public static final double COOLDOWN_KITE_DIST = 2.95;
    public static final double IDEAL_MAX_DIST = 3.35;
    public static final double CREEPER_DANGER_DIST = 6.5;
    public static final double CREEPER_RETREAT_DIST = 7.5;
    public static final double RETARGET_HYSTERESIS = 0.55;
    public static final double CLOSE_CROWD_DIST = 2.5;

    public record Threat(
            int id,
            double x,
            double z,
            double distSq,
            boolean fusingCreeper,
            boolean ranged,
            boolean targetingCompanion,
            boolean targetingOwner,
            boolean lineOfSight) {
    }

    private CombatRules() {}

    public static boolean shouldRetarget(
            int currentId,
            double currentDistSq,
            boolean currentForced,
            Threat candidate) {
        if (candidate == null || candidate.id() == currentId) return false;
        if (currentId < 0) return true;

        double curDist = Math.sqrt(Math.max(0.0, currentDistSq));
        double candDist = Math.sqrt(Math.max(0.0, candidate.distSq()));

        if (currentForced) {
            return !candidate.fusingCreeper()
                    && candDist <= CLOSE_CROWD_DIST
                    && candDist + 0.8 < curDist;
        }
        if (candDist <= 3.5 && curDist > 3.7) return true;
        if (candDist <= CLOSE_CROWD_DIST && candDist + 0.25 < curDist) return true;
        return candDist + RETARGET_HYSTERESIS < curDist;
    }

    public static int pickClosestThreat(
            int currentId,
            double currentDistSq,
            boolean currentForced,
            List<Threat> threats) {
        if (threats == null || threats.isEmpty()) return currentId;

        boolean hasNonFusingClose = false;
        for (Threat t : threats) {
            if (!t.fusingCreeper() && t.distSq() <= CLOSE_CROWD_DIST * CLOSE_CROWD_DIST) {
                hasNonFusingClose = true;
                break;
            }
        }

        Threat best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (Threat t : threats) {
            if (hasNonFusingClose && t.fusingCreeper()) continue;
            if (t.distSq() < bestDistSq) {
                bestDistSq = t.distSq();
                best = t;
            }
        }
        if (best == null) return currentId;
        if (best.id() == currentId) return currentId;
        return shouldRetarget(currentId, currentDistSq, currentForced, best) ? best.id() : currentId;
    }

    public static double[] computeGroupSpacingVector(
            double selfX,
            double selfZ,
            List<Threat> threats,
            double maxRange,
            int strafeSign) {
        if (threats == null || threats.isEmpty() || maxRange <= 0.0) return new double[]{0.0, 0.0};
        double maxRangeSq = maxRange * maxRange;
        double rx = 0.0;
        double rz = 0.0;
        int count = 0;
        for (Threat t : threats) {
            double dx = selfX - t.x();
            double dz = selfZ - t.z();
            double dSq = dx * dx + dz * dz;
            if (t.distSq() > maxRangeSq && dSq > maxRangeSq) continue;
            double len = Math.hypot(dx, dz);
            if (len < 1e-4) {
                dx = 0.0;
                dz = 1.0;
                len = 1.0;
            }
            double weight = (t.fusingCreeper() ? 2.0 : 1.0) / Math.max(0.35, Math.min(dSq, Math.max(0.35, t.distSq())));
            rx += (dx / len) * weight;
            rz += (dz / len) * weight;
            count++;
        }
        if (count == 0) return new double[]{0.0, 0.0};
        double len = Math.hypot(rx, rz);
        if (len < 1e-4) return new double[]{0.0, 0.0};
        double ux = rx / len;
        double uz = rz / len;
        double sign = strafeSign >= 0 ? 1.0 : -1.0;
        double sx = -uz * 0.28 * sign;
        double sz = ux * 0.28 * sign;
        double ox = ux + sx;
        double oz = uz + sz;
        double outLen = Math.hypot(ox, oz);
        return outLen > 1e-4 ? new double[]{ox / outLen, oz / outLen} : new double[]{ux, uz};
    }

    public static boolean shouldKite(double nearestMeleeDistSq, int attackCooldownTicks, boolean targetIsRanged) {
        if (nearestMeleeDistSq < IDEAL_MIN_DIST * IDEAL_MIN_DIST) return true;
        return !targetIsRanged
                && attackCooldownTicks > 2
                && nearestMeleeDistSq < COOLDOWN_KITE_DIST * COOLDOWN_KITE_DIST;
    }
}
