package com.example.companionmod.entity;

/**
 * Pure-Java player hunger, regeneration/starvation, attack cooldown, and catch-up teleport rules.
 * Mirrors vanilla {@code FoodData.tick(ServerPlayer)} math so a non-player mob companion obeys the
 * exact same survival rules as a player.
 */
public final class HungerRules {
    public enum DifficultyMode { PEACEFUL, EASY, NORMAL, HARD }

    public record TickInput(
            int foodLevel,
            float saturation,
            float exhaustion,
            int tickTimer,
            float health,
            float maxHealth,
            boolean naturalRegen,
            DifficultyMode difficulty) {}

    public record TickResult(
            int foodLevel,
            float saturation,
            float exhaustion,
            int tickTimer,
            float healAmount,
            float starveDamage) {}

    public static final double CATCHUP_DIST = 64.0;
    public static final int CATCHUP_STUCK_TICKS = 200;
    public static final int CROSS_DIM_DELAY_TICKS = 40;

    private HungerRules() {}

    public static TickResult step(TickInput in) {
        int food = in.foodLevel();
        float sat = in.saturation();
        float exh = in.exhaustion();
        int timer = in.tickTimer();
        float heal = 0.0f;
        float starve = 0.0f;
        DifficultyMode diff = in.difficulty();

        if (exh > 4.0f) {
            exh -= 4.0f;
            if (sat > 0.0f) {
                sat = Math.max(sat - 1.0f, 0.0f);
            } else if (diff != DifficultyMode.PEACEFUL) {
                food = Math.max(food - 1, 0);
            }
        }

        if (diff == DifficultyMode.PEACEFUL) {
            timer++;
            if (timer >= 20) {
                timer = 0;
                if (food < 20) food++;
                if (in.naturalRegen() && in.health() < in.maxHealth()) heal = 1.0f;
            }
        } else {
            boolean hurt = in.health() < in.maxHealth();
            if (in.naturalRegen() && sat > 0.0f && hurt && food >= 20) {
                timer++;
                if (timer >= 10) {
                    float f = Math.min(sat, 6.0f);
                    heal = f / 6.0f;
                    exh = Math.min(40.0f, exh + f);
                    timer = 0;
                }
            } else if (in.naturalRegen() && food >= 18 && hurt) {
                timer++;
                if (timer >= 80) {
                    heal = 1.0f;
                    exh = Math.min(40.0f, exh + 6.0f);
                    timer = 0;
                }
            } else if (food <= 0) {
                timer++;
                if (timer >= 80) {
                    if (in.health() > 10.0f || diff == DifficultyMode.HARD
                            || (in.health() > 1.0f && diff == DifficultyMode.NORMAL)) {
                        starve = 1.0f;
                    }
                    timer = 0;
                }
            } else {
                timer = 0;
            }
        }

        return new TickResult(food, sat, exh, timer, heal, starve);
    }

    public static int attackCooldownTicks(double attackSpeed) {
        double s = Math.max(0.5, attackSpeed);
        return Math.max(4, (int) Math.round(20.0 / s));
    }

    public static boolean shouldSameDimCatchUp(double distSq, int stuckTicks) {
        return distSq > CATCHUP_DIST * CATCHUP_DIST && stuckTicks >= CATCHUP_STUCK_TICKS;
    }

    public static boolean shouldCrossDimCatchUp(boolean sameDim, int crossDimTicks) {
        return !sameDim && crossDimTicks >= CROSS_DIM_DELAY_TICKS;
    }
}
