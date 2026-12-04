package com.example.companionmod.entity.ai;

import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.skill.BlueprintBuildSkill;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;

import java.util.EnumSet;

/** Thin Goal adapter delegating active schematic {@code BuildJob} builds to {@link BlueprintBuildSkill}. */
public class CompanionBlueprintGoal extends Goal {
    private final CompanionEntity mob;
    private final BlueprintBuildSkill skill;

    public CompanionBlueprintGoal(CompanionEntity mob) {
        this.mob = mob;
        this.skill = new BlueprintBuildSkill(mob);
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        return mob.blueprint().running() && !mob.isSitting() && !mob.isInjured() && mob.getTarget() == null;
    }

    @Override
    public boolean canContinueToUse() {
        return canUse();
    }

    @Override
    public void start() {
        if (mob.level() instanceof ServerLevel level) skill.start(level, mob);
    }

    @Override
    public void stop() {
        if (mob.level() instanceof ServerLevel level) skill.stop(level, mob);
        else mob.getNavigation().stop();
    }

    @Override
    public void tick() {
        if (mob.level() instanceof ServerLevel level) skill.tick(level, mob);
    }
}
