package com.example.companionmod.entity.ai;

import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.skill.CompanionSkill;
import com.example.companionmod.entity.skill.SkillResult;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;

import java.util.EnumSet;

/** Executes the companion's currently queued {@link CompanionSkill} until completion or interruption. */
public class CompanionSkillGoal extends Goal {
    private final CompanionEntity mob;
    private CompanionSkill runningSkill;

    public CompanionSkillGoal(CompanionEntity mob) {
        this.mob = mob;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        return mob.activeSkill() != null && !mob.isInjured() && !mob.isSitting() && mob.getTarget() == null;
    }

    @Override
    public boolean canContinueToUse() {
        return canUse() && runningSkill == mob.activeSkill();
    }

    @Override
    public void start() {
        runningSkill = mob.activeSkill();
        if (runningSkill != null && mob.level() instanceof ServerLevel level) {
            runningSkill.start(level, mob);
        }
    }

    @Override
    public void stop() {
        if (runningSkill != null && mob.level() instanceof ServerLevel level) {
            runningSkill.stop(level, mob);
        } else {
            mob.getNavigation().stop();
        }
        runningSkill = null;
    }

    @Override
    public void tick() {
        if (!(mob.level() instanceof ServerLevel level)) return;
        CompanionSkill skill = mob.activeSkill();
        if (skill == null) return;
        if (skill != runningSkill) {
            if (runningSkill != null) runningSkill.stop(level, mob);
            runningSkill = skill;
            runningSkill.start(level, mob);
        }
        SkillResult res = runningSkill.tick(level, mob);
        if (res != null && res.isDone()) {
            runningSkill.stop(level, mob);
            runningSkill = null;
            mob.finishActiveSkill(res);
        }
    }
}
