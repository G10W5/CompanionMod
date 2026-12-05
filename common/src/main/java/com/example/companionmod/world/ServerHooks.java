package com.example.companionmod.world;

import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.net.CommandHandler;
import com.example.companionmod.registry.ModContent;
import net.minecraft.server.level.ServerPlayer;

/** Everything both loaders must call from their join / leave / stop events, so Fabric and NeoForge behave identically. */
public final class ServerHooks {
    private ServerHooks() {}

    public static void onPlayerJoin(ServerPlayer player) {
        if (player != null) ShrinePlacer.onPlayerJoin(player);
    }

    public static void onPlayerLeave(ServerPlayer player) {
        if (player == null) return;
        CommandHandler.forget(player.getUUID());
        BuildManager.forget(player.getUUID());
        ShrineSummoner.forget(player.getUUID());
        ModContent.clearLookupMiss(player.getUUID());
        CompanionEntity.forgetNonOwnerThrottle(player.getUUID());
    }

    public static void onServerStopped() {
        CompanionRegistry.reset();
        CompanionChunkTickets.reset();
        CommandHandler.forgetAll();
        BuildManager.forgetAll();
        ShrineSummoner.forgetAll();
        ModContent.clearAllLookupMisses();
        CompanionEntity.forgetAllNonOwnerThrottles();
    }
}
