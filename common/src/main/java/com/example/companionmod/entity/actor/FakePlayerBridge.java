package com.example.companionmod.entity.actor;

import com.mojang.authlib.GameProfile;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Loader-neutral bridge for obtaining an unspawned FakePlayer in {@code common/}.
 * Registered at startup by Fabric ({@code FakePlayer::get}) and NeoForge ({@code FakePlayerFactory::get}).
 */
public final class FakePlayerBridge {
    @FunctionalInterface
    public interface Provider {
        ServerPlayer get(ServerLevel level, GameProfile profile);
    }

    private static volatile Provider provider;

    private FakePlayerBridge() {}

    public static void register(Provider p) {
        provider = p;
    }

    public static ServerPlayer get(ServerLevel level, GameProfile profile) {
        Provider p = provider;
        return p == null || level == null || profile == null ? null : p.get(level, profile);
    }
}
