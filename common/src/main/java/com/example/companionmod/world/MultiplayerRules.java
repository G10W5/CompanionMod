package com.example.companionmod.world;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pure-Java multiplayer ownership, PvP/griefing, companion registry, chunk-ticket ref-counting,
 * and per-player cooldown rules shared across server hooks, entity guards, and unit tests.
 */
public final class MultiplayerRules {
    public static final double MENU_MAX_DIST_SQ = 64.0;
    public static final double REVIVE_MAX_DIST_SQ = 49.0;
    public static final long SUMMON_COOLDOWN_MS = 1000L;
    public static final long NEGATIVE_LOOKUP_CACHE_MS = 1000L;
    public static final long NON_OWNER_INTERACT_COOLDOWN_MS = 1500L;

    public enum DuplicateAction {
        KEEP,
        REGISTER_AS_OWNER_COMPANION,
        DISCARD_STALE_COPY
    }

    private MultiplayerRules() {}

    public static boolean canControlCompanion(
            UUID actorUuid, UUID ownerUuid, boolean actorAlive, boolean actorSpectator) {
        return actorUuid != null && actorUuid.equals(ownerUuid) && actorAlive && !actorSpectator;
    }

    public static boolean canOpenOrKeepMenu(
            UUID viewerUuid,
            UUID ownerUuid,
            boolean companionAlive,
            boolean sameDimension,
            double distSq,
            boolean viewerSpectator) {
        return viewerUuid != null
                && viewerUuid.equals(ownerUuid)
                && companionAlive
                && sameDimension
                && !viewerSpectator
                && distSq <= MENU_MAX_DIST_SQ;
    }

    public static boolean canRevive(
            UUID actorUuid,
            UUID ownerUuid,
            boolean companionInjured,
            boolean companionAlive,
            boolean sameDimension,
            double distSq,
            boolean actorSpectator) {
        return actorUuid != null
                && actorUuid.equals(ownerUuid)
                && companionInjured
                && companionAlive
                && sameDimension
                && !actorSpectator
                && distSq <= REVIVE_MAX_DIST_SQ;
    }

    public static boolean canHurtCompanion(
            UUID attackerUuid,
            UUID ownerUuid,
            boolean bypassesInvulnerability,
            boolean pvpEnabled,
            boolean ownerOnline,
            boolean attackerCanHarmOwner) {
        if (bypassesInvulnerability) return true;
        if (attackerUuid == null) return true;
        if (attackerUuid.equals(ownerUuid)) return true;
        return pvpEnabled && ownerOnline && attackerCanHarmOwner;
    }

    public static boolean canCompanionTargetEntity(
            boolean targetIsSelf,
            boolean targetIsOwner,
            boolean targetIsCompanion,
            boolean targetIsPlayer,
            boolean targetIsCreativeOrSpectator,
            boolean targetIsOwnedByOwner,
            boolean targetIsTamedByOther,
            boolean pvpEnabled,
            boolean ownerCanHarmTarget) {
        if (targetIsSelf
                || targetIsOwner
                || targetIsCompanion
                || targetIsCreativeOrSpectator
                || targetIsOwnedByOwner) {
            return false;
        }
        if (targetIsPlayer || targetIsTamedByOther) {
            return pvpEnabled && ownerCanHarmTarget;
        }
        return true;
    }

    public static boolean shouldClaimMonsterTarget(
            boolean currentTargetIsSelf,
            boolean currentTargetIsOwner,
            boolean currentTargetIsOtherCompanion,
            boolean currentTargetIsOtherPlayer,
            boolean guardStance,
            double selfDistSq,
            double currentTargetDistSq) {
        if (currentTargetIsSelf || currentTargetIsOwner) return false;
        if (currentTargetIsOtherCompanion) {
            return currentTargetDistSq > 24.0 * 24.0
                    && selfDistSq <= 16.0 * 16.0
                    && selfDistSq < currentTargetDistSq;
        }
        if (currentTargetIsOtherPlayer) {
            return currentTargetDistSq > 16.0 * 16.0
                    && selfDistSq <= 16.0 * 16.0
                    && selfDistSq < currentTargetDistSq;
        }
        return selfDistSq <= 16.0 * 16.0 && selfDistSq < currentTargetDistSq;
    }

    public static DuplicateAction evaluateRegistryClaim(UUID entityUuid, UUID ownerUuid, UUID registeredUuid) {
        if (entityUuid == null || ownerUuid == null) return DuplicateAction.KEEP;
        if (registeredUuid == null) return DuplicateAction.REGISTER_AS_OWNER_COMPANION;
        return registeredUuid.equals(entityUuid)
                ? DuplicateAction.KEEP
                : DuplicateAction.DISCARD_STALE_COPY;
    }

    public static boolean isRegistryEntryMatching(UUID expectedOwner, UUID actualOwner) {
        return expectedOwner != null && expectedOwner.equals(actualOwner);
    }

    /** Reference-counted chunk ticket tracker shared by {@link CompanionChunkTickets} and unit tests. */
    public static final class TicketLedger<D, C> {
        public record TicketDelta<D, C>(D addedDim, C addedChunk, D removedDim, C removedChunk) {
            public boolean hasAdded() {
                return addedDim != null && addedChunk != null;
            }

            public boolean hasRemoved() {
                return removedDim != null && removedChunk != null;
            }
        }

        private record Held<D, C>(D dim, C chunk) {}

        private static final TicketDelta<?, ?> EMPTY = new TicketDelta<>(null, null, null, null);

        private final Map<D, Map<C, Set<UUID>>> holders = new HashMap<>();
        private final Map<UUID, Held<D, C>> byCompanion = new HashMap<>();

        @SuppressWarnings("unchecked")
        private static <D, C> TicketDelta<D, C> empty() {
            return (TicketDelta<D, C>) EMPTY;
        }

        public synchronized TicketDelta<D, C> update(UUID companionId, D dim, C chunk) {
            if (companionId == null || dim == null || chunk == null) return empty();
            Held<D, C> prev = byCompanion.get(companionId);
            if (prev != null && Objects.equals(prev.dim(), dim) && Objects.equals(prev.chunk(), chunk)) {
                return empty();
            }

            D remDim = null;
            C remChunk = null;
            if (prev != null && removeHolder(companionId, prev)) {
                remDim = prev.dim();
                remChunk = prev.chunk();
            }

            Map<C, Set<UUID>> byChunk = holders.computeIfAbsent(dim, ignored -> new HashMap<>());
            Set<UUID> set = byChunk.computeIfAbsent(chunk, ignored -> new HashSet<>());
            boolean addedFirst = set.isEmpty();
            set.add(companionId);
            byCompanion.put(companionId, new Held<>(dim, chunk));

            return new TicketDelta<>(
                    addedFirst ? dim : null,
                    addedFirst ? chunk : null,
                    remDim,
                    remChunk);
        }

        public synchronized TicketDelta<D, C> release(UUID companionId) {
            if (companionId == null) return empty();
            Held<D, C> prev = byCompanion.remove(companionId);
            if (prev == null) return empty();
            if (removeHolder(companionId, prev)) {
                return new TicketDelta<>(null, null, prev.dim(), prev.chunk());
            }
            return empty();
        }

        /**
         * Releases a tracked companion's ticket, or if the companion wasn't tracked yet (e.g. discarded
         * before tick 1 after restart), purges {@code (currentDim, currentChunk)} only when no other
         * companion currently holds it.
         */
        public synchronized TicketDelta<D, C> releaseOrPurge(UUID companionId, D currentDim, C currentChunk) {
            if (companionId != null && byCompanion.containsKey(companionId)) {
                return release(companionId);
            }
            if (currentDim != null && currentChunk != null && holdersCount(currentDim, currentChunk) == 0) {
                return new TicketDelta<>(null, null, currentDim, currentChunk);
            }
            return empty();
        }

        private boolean removeHolder(UUID companionId, Held<D, C> prev) {
            Map<C, Set<UUID>> byChunk = holders.get(prev.dim());
            if (byChunk == null) return false;
            Set<UUID> set = byChunk.get(prev.chunk());
            if (set == null) return false;
            set.remove(companionId);
            if (set.isEmpty()) {
                byChunk.remove(prev.chunk());
                if (byChunk.isEmpty()) holders.remove(prev.dim());
                return true;
            }
            return false;
        }

        public synchronized int holdersCount(D dim, C chunk) {
            Map<C, Set<UUID>> byChunk = holders.get(dim);
            if (byChunk == null) return 0;
            Set<UUID> set = byChunk.get(chunk);
            return set == null ? 0 : set.size();
        }

        public synchronized int trackedCount() {
            return byCompanion.size();
        }

        public synchronized boolean isHolding(UUID companionId) {
            return companionId != null && byCompanion.containsKey(companionId);
        }

        public synchronized void clear() {
            holders.clear();
            byCompanion.clear();
        }
    }

    /** Thread-safe per-player cooldown / negative-cache tracker. */
    public static final class PerPlayerCooldown {
        private final ConcurrentHashMap<UUID, Long> timestamps = new ConcurrentHashMap<>();

        public boolean tryAcquire(UUID player, long nowMs, long cooldownMs) {
            if (player == null) return false;
            boolean[] acquired = {false};
            timestamps.compute(player, (ignored, last) -> {
                if (last == null || nowMs - last >= cooldownMs) {
                    acquired[0] = true;
                    return nowMs;
                }
                return last;
            });
            return acquired[0];
        }

        public boolean isRecent(UUID player, long nowMs, long windowMs) {
            Long last = player == null ? null : timestamps.get(player);
            return last != null && nowMs - last < windowMs;
        }

        public void mark(UUID player, long nowMs) {
            if (player != null) {
                timestamps.put(player, nowMs);
            }
        }

        public void forget(UUID player) {
            if (player != null) {
                timestamps.remove(player);
            }
        }

        public void clear() {
            timestamps.clear();
        }
    }
}
