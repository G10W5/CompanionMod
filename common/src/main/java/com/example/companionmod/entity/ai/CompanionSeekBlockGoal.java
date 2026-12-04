package com.example.companionmod.entity.ai;

import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.skill.MineSkill;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;

import java.util.EnumSet;

/**
 * Thin Goal adapter delegating active mining/gathering {@code MineTask} jobs to {@link MineSkill}.
 */
public class CompanionSeekBlockGoal extends Goal {
    private final CompanionEntity mob;
    private final MineSkill skill = new MineSkill();
    private boolean selected;

    public CompanionSeekBlockGoal(CompanionEntity mob) {
        this.mob = mob;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    private boolean ready() {
        return mob.mineTask().running() && !mob.isSitting() && !mob.isInjured() && mob.getTarget() == null;
    }

    @Override
    public boolean canUse() {
        return ready();
    }

    @Override
    public boolean canContinueToUse() {
        return ready();
    }

    @Override
    public void start() {
        selected = true;
        if (mob.level() instanceof ServerLevel level) {
            skill.start(level, mob);
        }
    }

    @Override
    public void stop() {
        selected = false;
        if (mob.level() instanceof ServerLevel level) {
            skill.stop(level, mob);
        } else {
            mob.getNavigation().stop();
        }
    }

    /** True while this goal is selected and ticking (used by the idle/stall detector). */
    public boolean selected() {
        return selected;
    }

    /** Short activity label ("digging", "walking", "climbing", ...) shown on the companion HUD. */
    public String stateName() {
        return skill.stateName();
    }

    @Override
    public void tick() {
        if (mob.level() instanceof ServerLevel level) {
            skill.tick(level, mob);
        }
    }
}
