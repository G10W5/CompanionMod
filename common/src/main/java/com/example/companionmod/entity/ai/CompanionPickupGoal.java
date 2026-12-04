package com.example.companionmod.entity.ai;

import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.skill.PickupSkill;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;

import java.util.EnumSet;

/** Thin Goal adapter delegating drop collection to {@link PickupSkill}. */
public class CompanionPickupGoal extends Goal {
    private final CompanionEntity mob;
    private final PickupSkill skill = new PickupSkill();

    public CompanionPickupGoal(CompanionEntity mob) {
        this.mob = mob;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        if (mob.isInjured() || mob.isSitting()) return false;
        if (!mob.isPickupEnabled() && !mob.isPickupRequested()) return false;
        return skill.prepareGoalUse(mob);
    }

    @Override
    public boolean canContinueToUse() {
        if (mob.isInjured() || mob.isSitting()) return false;
        if (!mob.isPickupEnabled() && !mob.isPickupRequested()) return false;
        return skill.hasOrRefindItem(mob);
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
