package com.example.companionmod.entity.skill;

import com.example.companionmod.entity.CompanionEntity;
import net.minecraft.server.level.ServerLevel;

/** Composable eating skill wrapping {@link CompanionEntity#tryStartEating} and use completion. */
public class EatSkill implements CompanionSkill {
    private final boolean manual;
    private boolean started;

    public EatSkill(boolean manual) {
        this.manual = manual;
    }

    @Override
    public String name() {
        return "eat";
    }

    @Override
    public String statusLabel() {
        return "Eating";
    }

    @Override
    public void start(ServerLevel level, CompanionEntity mob) {
        started = mob.tryStartEating(manual);
    }

    @Override
    public SkillResult tick(ServerLevel level, CompanionEntity mob) {
        if (!started) {
            return SkillResult.fail(mob.foodLevel() >= 20 && !manual ? "not_hungry" : "no_food");
        }
        if (mob.isUsingItem()) return SkillResult.running();
        return SkillResult.success("Ate food");
    }

    @Override
    public void stop(ServerLevel level, CompanionEntity mob) {
        if (mob.isUsingItem()) mob.stopUsingItem();
    }
}
