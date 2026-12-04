package com.example.companionmod.world;

import com.example.companionmod.registry.ModContent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Reference-counted per-companion chunk tickets using {@link ModContent#COMPANION_TICKET}.
 * Keeps the companion's chunk entity-ticking while its owner is offline without colliding with
 * player {@code /forceload} tickets.
 */
public final class CompanionChunkTickets {
    public static final int TICKET_RADIUS = 2;

    private record Held(ResourceKey<Level> dim, ChunkPos chunk) {}

    private static final Map<ResourceKey<Level>, Map<ChunkPos, Set<UUID>>> HOLDERS = new HashMap<>();
    private static final Map<UUID, Held> BY_COMPANION = new HashMap<>();

    private CompanionChunkTickets() {}

    public static synchronized void update(ServerLevel level, UUID companionId, ChunkPos pos) {
        if (level == null || companionId == null || pos == null) return;
        ResourceKey<Level> dim = level.dimension();
        Held prev = BY_COMPANION.get(companionId);
        if (prev != null && prev.dim().equals(dim) && prev.chunk().equals(pos)) return;

        if (prev != null) releasePrevious(level.getServer(), level, companionId, prev);

        Map<ChunkPos, Set<UUID>> byChunk = HOLDERS.computeIfAbsent(dim, ignored -> new HashMap<>());
        Set<UUID> set = byChunk.computeIfAbsent(pos, ignored -> new HashSet<>());
        boolean addedFirst = set.isEmpty();
        set.add(companionId);
        BY_COMPANION.put(companionId, new Held(dim, pos));
        if (addedFirst) {
            level.getChunkSource().addTicketWithRadius(ModContent.COMPANION_TICKET, pos, TICKET_RADIUS);
        }
    }

    public static synchronized void release(ServerLevel level, UUID companionId) {
        if (companionId == null) return;
        Held prev = BY_COMPANION.remove(companionId);
        if (prev == null) return;
        MinecraftServer server = level != null ? level.getServer() : null;
        releasePrevious(server, level, companionId, prev);
    }

    public static synchronized void reset() {
        HOLDERS.clear();
        BY_COMPANION.clear();
    }

    private static void releasePrevious(MinecraftServer server, ServerLevel fallbackLevel, UUID companionId, Held prev) {
        Map<ChunkPos, Set<UUID>> byChunk = HOLDERS.get(prev.dim());
        if (byChunk == null) return;
        Set<UUID> set = byChunk.get(prev.chunk());
        if (set == null) return;
        set.remove(companionId);
        if (set.isEmpty()) {
            byChunk.remove(prev.chunk());
            if (byChunk.isEmpty()) HOLDERS.remove(prev.dim());
            ServerLevel targetLevel = null;
            if (fallbackLevel != null && fallbackLevel.dimension().equals(prev.dim())) {
                targetLevel = fallbackLevel;
            } else if (server != null) {
                targetLevel = server.getLevel(prev.dim());
            }
            if (targetLevel != null) {
                targetLevel.getChunkSource().removeTicketWithRadius(ModContent.COMPANION_TICKET, prev.chunk(), TICKET_RADIUS);
            }
        }
    }
}
