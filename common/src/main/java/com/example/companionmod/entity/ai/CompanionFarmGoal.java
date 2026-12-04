package com.example.companionmod.entity.ai;

import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.skill.FarmSkill;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;

import java.util.EnumSet;

/** Thin Goal adapter delegating timed crop harvesting/replanting to {@link FarmSkill}. */
public class CompanionFarmGoal extends Goal {
    private final CompanionEntity mob;
    private final FarmSkill skill = new FarmSkill();

    public CompanionFarmGoal(CompanionEntity mob) {
        this.mob = mob;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        return mob.farmUntil() > mob.level().getGameTime()
                && !mob.isSitting() && !mob.isInjured() && mob.getTarget() == null;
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
