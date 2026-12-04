package com.example.companionmod.entity.brain;

/**
 * Pure-Java server brain drive arbitration policies shared by {@link CompanionBrain} and unit tests.
 */
public final class BrainRules {
    public static final int STAY_IDLE_DELAY_TICKS = 2400;
    public static final int FOLLOW_IDLE_DELAY_TICKS = 400;
    public static final int STAY_LEASH_BLOCKS = 12;

    public enum Drive {
        DOWNED,
        SURVIVAL,
        PROTECT,
        ACTIVE_ORDER,
        IDLE_LIFE,
        STANDBY
    }

    public record BrainSnapshot(
            boolean injured,
            boolean sitting,
            boolean inLavaOrFire,
            boolean lowAir,
            int foodLevel,
            float health,
            float maxHealth,
            boolean hasFood,
            boolean isEating,
            boolean hasCombatThreat,
            boolean passiveStance,
            boolean hasActiveOrder,
            boolean stayMode,
            boolean followMode,
            boolean autonomyEnabled,
            boolean ownerOnline,
            long idleTicks,
            int stayIdleDelayTicks) {
    }

    private BrainRules() {}

    public static boolean isCriticalSurvival(BrainSnapshot s) {
        if (s == null) return false;
        if (s.inLavaOrFire() || s.lowAir()) return true;
        return s.hasFood()
                && (s.foodLevel() <= 6 || (s.health() <= s.maxHealth() * 0.4f && s.foodLevel() < 20));
    }

    public static boolean isModerateSurvival(BrainSnapshot s) {
        if (s == null) return false;
        if (s.isEating()) return true;
        return s.hasFood()
                && (s.foodLevel() <= 14 || (s.health() < s.maxHealth() * 0.7f && s.foodLevel() < 20));
    }

    public static boolean canEnterIdleLife(BrainSnapshot s) {
        if (s == null || s.injured() || s.sitting() || s.hasActiveOrder()) return false;
        if (s.stayMode()) {
            return (s.autonomyEnabled() || !s.ownerOnline())
                    && s.idleTicks() >= Math.max(0, s.stayIdleDelayTicks());
        }
        if (s.followMode()) {
            return s.autonomyEnabled() && s.idleTicks() >= FOLLOW_IDLE_DELAY_TICKS;
        }
        return false;
    }

    public static Drive selectDrive(BrainSnapshot s) {
        if (s == null) return Drive.STANDBY;
        if (s.injured()) return Drive.DOWNED;
        if (isCriticalSurvival(s)) return Drive.SURVIVAL;
        if (!s.passiveStance() && !s.sitting() && s.hasCombatThreat()) return Drive.PROTECT;
        if (isModerateSurvival(s)) return Drive.SURVIVAL;
        if (s.hasActiveOrder()) return Drive.ACTIVE_ORDER;
        if (canEnterIdleLife(s)) return Drive.IDLE_LIFE;
        return Drive.STANDBY;
    }

    public static boolean shouldPausePlanForDrive(Drive drive) {
        return drive == Drive.DOWNED || drive == Drive.SURVIVAL || drive == Drive.PROTECT;
    }

    public static boolean shouldInterruptIdleSkill(Drive drive) {
        return drive == Drive.DOWNED
                || drive == Drive.SURVIVAL
                || drive == Drive.PROTECT
                || drive == Drive.ACTIVE_ORDER;
    }
}
