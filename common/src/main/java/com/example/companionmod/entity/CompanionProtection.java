package com.example.companionmod.entity;

import com.example.companionmod.entity.actor.PlayerActor;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * One place that decides whether the companion may break or place a block. Delegates to
 * {@link PlayerActor#canModify} so it checks the online owner or, while the owner is offline, the
 * owner-scoped hidden FakePlayer.
 */
public final class CompanionProtection {
    private CompanionProtection() {}

    public static boolean canModify(ServerLevel level, CompanionEntity mob, BlockPos pos) {
        return PlayerActor.canModify(level, mob, pos);
    }
}
