package com.example.companionmod.entity.brain;

import java.util.List;
import java.util.function.Predicate;

/**
 * Pure-Java idle-life policy (Phase 5): chore priority + per-chore cooldowns, the stay leash,
 * short home strolls and dark-spot rules. Used by {@link CompanionBrain} and unit tests.
 *
 * <p>Idle life only runs while the brain is in {@link BrainRules.Drive#IDLE_LIFE}: stay + autonomy ON
 * after {@link BrainRules#STAY_IDLE_DELAY_TICKS}, or stay + owner offline after the same delay.
 * Stay + autonomy OFF + owner online never gets here (STANDBY: stand still, only look around).
 */
public final class IdleLifeRules {
    /** How often the brain re-evaluates which chore to do (5 s). */
    public static final int CHORE_DECISION_INTERVAL_TICKS = 100;
    /** Within this many blocks of the stay anchor counts as "home". */
    public static final int HOME_RADIUS = 3;
    public static final int STROLL_MIN_BLOCKS = 3;
    public static final int STROLL_MAX_BLOCKS = 7;
    /** A chest he just sorted is left alone for this long (lets players use it without him fussing). */
    public static final int CHEST_RESORT_COOLDOWN_TICKS = 2400;
    /** Never touch a chest while a player stands this close to it. */
    public static final double CHEST_PLAYER_NEAR_BLOCKS = 6.0;
    /** Bag is "crowded" when at most this many of the 36 bag slots are free. */
    public static final int CROWDED_FREE_SLOTS = 3;
    /** Starts looking for food in nearby chests at or below this hunger level when the bag has none. */
    public static final int FETCH_FOOD_LEVEL = 16;
    public static final int FETCH_FOOD_COUNT = 16;
    public static final int IDLE_FARM_MAX_HARVESTS = 16;

    public enum Chore {
        FETCH_FOOD(600, 2400),
        EQUIP(200, 600),
        SORT_BAG(1200, 2400),
        SMELT(600, 1800),
        SORT_CHEST(300, 1200),
        DEPOSIT(1200, 2400),
        SLEEP(200, 1200),
        LIGHT(200, 1200),
        FARM(1200, 2400),
        PICKUP(200, 600),
        RETURN_HOME(100, 400),
        STROLL(900, 600);

        public final int successCooldown;
        public final int failCooldown;

        Chore(int successCooldown, int failCooldown) {
            this.successCooldown = successCooldown;
            this.failCooldown = failCooldown;
        }
    }

    /** User-requested order: survival -> gear -> own bag -> smelt -> chests -> sleep -> torches -> farm/drops -> home. */
    public static final List<Chore> STAY_PRIORITY = List.of(
            Chore.FETCH_FOOD, Chore.EQUIP, Chore.SORT_BAG, Chore.SMELT, Chore.SORT_CHEST, Chore.DEPOSIT,
            Chore.SLEEP, Chore.LIGHT, Chore.FARM, Chore.PICKUP, Chore.RETURN_HOME, Chore.STROLL);

    /** Follow mode never walks off on chores: only things done standing next to the owner. */
    public static final List<Chore> FOLLOW_PRIORITY = List.of(Chore.EQUIP, Chore.SORT_BAG);

    private IdleLifeRules() {}

    /** Per-chore cooldown gate + priority picker. One instance per companion brain. */
    public static final class ChoreScheduler {
        private final long[] readyAt = new long[Chore.values().length];

        public boolean isReady(Chore chore, long now) {
            return now >= readyAt[chore.ordinal()];
        }

        public long readyAt(Chore chore) {
            return readyAt[chore.ordinal()];
        }

        public void delay(Chore chore, long until) {
            readyAt[chore.ordinal()] = Math.max(readyAt[chore.ordinal()], until);
        }

        /** Records the outcome; {@code extraJitter} (>= 0) spreads repeats so he doesn't feel like a clock. */
        public void finished(Chore chore, long now, boolean success, int extraJitter) {
            int base = success ? chore.successCooldown : chore.failCooldown;
            readyAt[chore.ordinal()] = now + base + Math.max(0, extraJitter);
        }

        /**
         * Highest-priority chore that is off cooldown and whose (lazily evaluated) eligibility test passes.
         * Outside the leash only {@link Chore#RETURN_HOME} is allowed. Returns {@code null} when nothing fits.
         */
        public Chore pick(boolean stayMode, boolean outsideLeash, long now, Predicate<Chore> eligible) {
            if (stayMode && outsideLeash) {
                return isReady(Chore.RETURN_HOME, now) ? Chore.RETURN_HOME : null;
            }
            for (Chore c : stayMode ? STAY_PRIORITY : FOLLOW_PRIORITY) {
                if (!isReady(c, now)) continue;
                if (eligible != null && eligible.test(c)) return c;
            }
            return null;
        }
    }

    public static long horizontalDistSq(int x, int z, int anchorX, int anchorZ) {
        long dx = (long) x - anchorX;
        long dz = (long) z - anchorZ;
        return dx * dx + dz * dz;
    }

    public static boolean withinLeash(int x, int z, int anchorX, int anchorZ, int leash) {
        return horizontalDistSq(x, z, anchorX, anchorZ) <= (long) leash * leash;
    }

    /** Leash check for chore targets: horizontally inside {@code leash}, vertically within {@code maxDy}. */
    public static boolean targetInLeash(int x, int y, int z, int anchorX, int anchorY, int anchorZ, int leash, int maxDy) {
        return withinLeash(x, z, anchorX, anchorZ, leash) && Math.abs(y - anchorY) <= maxDy;
    }

    public static boolean isAtHome(int x, int z, int anchorX, int anchorZ) {
        return withinLeash(x, z, anchorX, anchorZ, HOME_RADIUS);
    }

    /**
     * Offset for a short stroll: direction from {@code angleDeg}, length {@link #STROLL_MIN_BLOCKS}..
     * {@link #STROLL_MAX_BLOCKS} from {@code distRoll}. Always strictly inside the stay leash.
     */
    public static int[] strollOffset(int angleDeg, int distRoll) {
        int span = STROLL_MAX_BLOCKS - STROLL_MIN_BLOCKS + 1;
        int dist = STROLL_MIN_BLOCKS + Math.floorMod(distRoll, span);
        dist = Math.min(dist, BrainRules.STAY_LEASH_BLOCKS - 1);
        double a = Math.toRadians(Math.floorMod(angleDeg, 360));
        int dx = (int) Math.round(Math.cos(a) * dist);
        int dz = (int) Math.round(Math.sin(a) * dist);
        if (dx == 0 && dz == 0) dx = STROLL_MIN_BLOCKS;
        return new int[]{dx, dz};
    }

    /**
     * A spot worth a torch: no block light at all and covered from the sky (inside / under a roof / cave),
     * so he never carpets an open field with torches just because it's night.
     */
    public static boolean isDarkSpot(int blockLight, int skyLight) {
        return blockLight <= 0 && skyLight <= 7;
    }

    public static boolean isBagCrowded(int freeBagSlots) {
        return freeBagSlots <= CROWDED_FREE_SLOTS;
    }

    public static boolean shouldFetchFood(int foodLevel, boolean hasSafeFoodInBag) {
        return !hasSafeFoodInBag && foodLevel <= FETCH_FOOD_LEVEL;
    }

    /** Can this chest be touched now? Respects the per-chest re-sort cooldown and nearby players. */
    public static boolean canTouchChest(long now, long lastTouchedTick, boolean playerNear) {
        return !playerNear && now - lastTouchedTick >= CHEST_RESORT_COOLDOWN_TICKS;
    }
}
