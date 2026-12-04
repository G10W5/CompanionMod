package com.example.companionmod.entity.skill;

import com.example.companionmod.entity.CompanionEntity;
import net.minecraft.server.level.ServerLevel;

/**
 * A composable unit of companion behavior (mining, crafting, smelting, sleeping, container transfer,
 * farming, etc.) that returns explicit {@link SkillResult} status transitions.
 */
public interface CompanionSkill {
    String name();

    default void start(ServerLevel level, CompanionEntity mob) {}

    SkillResult tick(ServerLevel level, CompanionEntity mob);

    default void stop(ServerLevel level, CompanionEntity mob) {}

    /** Short status label shown in the HUD task bar while active. */
    default String statusLabel() {
        return name();
    }
}
