package com.example.companionmod.entity.ai;

import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.skill.WanderSkill;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;

import java.util.EnumSet;

/** Thin Goal adapter delegating WANDER mode movement to {@link WanderSkill}. */
public class CompanionWanderGoal extends Goal {
    private final CompanionEntity mob;
    private final WanderSkill skill = new WanderSkill();

    public CompanionWanderGoal(CompanionEntity mob) {
        this.mob = mob;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        return mob.moveMode() == CompanionEntity.MoveMode.WANDER && !mob.isSitting() && !mob.isInjured();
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
