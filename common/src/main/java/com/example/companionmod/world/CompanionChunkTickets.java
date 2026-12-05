package com.example.companionmod.world;

import com.example.companionmod.registry.ModContent;
import com.example.companionmod.world.MultiplayerRules.TicketLedger;
import com.example.companionmod.world.MultiplayerRules.TicketLedger.TicketDelta;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

import java.util.UUID;

/**
 * Reference-counted per-companion chunk tickets using {@link ModContent#COMPANION_TICKET}.
 * Keeps the companion's chunk entity-ticking while its owner is offline without colliding with
 * player {@code /forceload} tickets.
 */
public final class CompanionChunkTickets {
    public static final int TICKET_RADIUS = 2;

    private static final TicketLedger<ResourceKey<Level>, ChunkPos> LEDGER = new TicketLedger<>();

    private CompanionChunkTickets() {}

    public static synchronized void update(ServerLevel level, UUID companionId, ChunkPos pos) {
        if (level == null || companionId == null || pos == null) return;
        TicketDelta<ResourceKey<Level>, ChunkPos> delta = LEDGER.update(companionId, level.dimension(), pos);
        applyDelta(level.getServer(), level, delta);
    }

    public static synchronized void release(ServerLevel level, UUID companionId) {
        if (companionId == null) return;
        MinecraftServer server = level != null ? level.getServer() : null;
        TicketDelta<ResourceKey<Level>, ChunkPos> delta = LEDGER.release(companionId);
        applyDelta(server, level, delta);
    }

    public static synchronized void releaseOrPurge(ServerLevel level, UUID companionId, ChunkPos currentPos) {
        if (companionId == null) return;
        MinecraftServer server = level != null ? level.getServer() : null;
        ResourceKey<Level> currentDim = level != null ? level.dimension() : null;
        TicketDelta<ResourceKey<Level>, ChunkPos> delta = LEDGER.releaseOrPurge(companionId, currentDim, currentPos);
        applyDelta(server, level, delta);
    }

    public static synchronized void reset() {
        LEDGER.clear();
    }

    private static void applyDelta(
            MinecraftServer server,
            ServerLevel currentLevel,
            TicketDelta<ResourceKey<Level>, ChunkPos> delta) {
        if (delta == null) return;
        if (delta.hasRemoved()) {
            ServerLevel target = resolveLevel(server, currentLevel, delta.removedDim());
            if (target != null) {
                target.getChunkSource().removeTicketWithRadius(
                        ModContent.COMPANION_TICKET, delta.removedChunk(), TICKET_RADIUS);
            }
        }
        if (delta.hasAdded()) {
            ServerLevel target = resolveLevel(server, currentLevel, delta.addedDim());
            if (target != null) {
                target.getChunkSource().addTicketWithRadius(
                        ModContent.COMPANION_TICKET, delta.addedChunk(), TICKET_RADIUS);
            }
        }
    }

    private static ServerLevel resolveLevel(
            MinecraftServer server, ServerLevel currentLevel, ResourceKey<Level> dim) {
        if (dim == null) return null;
        if (currentLevel != null && currentLevel.dimension().equals(dim)) return currentLevel;
        return server != null ? server.getLevel(dim) : null;
    }
}
