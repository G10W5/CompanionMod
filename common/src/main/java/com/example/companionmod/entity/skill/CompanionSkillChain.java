package com.example.companionmod.entity.skill;

import com.example.companionmod.entity.CompanionEntity;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.List;

/** Runs a sequence of {@link CompanionSkill} steps in order, stopping immediately on failure. */
public class CompanionSkillChain implements CompanionSkill {
    private final String label;
    private final List<CompanionSkill> steps;
    private int index;
    private boolean stepStarted;

    public CompanionSkillChain(String label, List<CompanionSkill> steps) {
        this.label = label == null || label.isBlank() ? "skill_chain" : label;
        this.steps = steps == null ? List.of() : new ArrayList<>(steps);
    }

    @Override
    public String name() {
        return label;
    }

    @Override
    public String statusLabel() {
        if (index >= 0 && index < steps.size()) return steps.get(index).statusLabel();
        return label;
    }

    @Override
    public void start(ServerLevel level, CompanionEntity mob) {
        index = 0;
        stepStarted = false;
        if (!steps.isEmpty()) {
            steps.get(0).start(level, mob);
            stepStarted = true;
        }
    }

    @Override
    public SkillResult tick(ServerLevel level, CompanionEntity mob) {
        if (steps.isEmpty() || index >= steps.size()) return SkillResult.success();
        CompanionSkill current = steps.get(index);
        if (!stepStarted) {
            current.start(level, mob);
            stepStarted = true;
        }
        SkillResult res = current.tick(level, mob);
        if (res == null || !res.isDone()) return SkillResult.running();

        current.stop(level, mob);
        stepStarted = false;
        if (res.failed()) {
            return res;
        }
        index++;
        if (index >= steps.size()) {
            return res.reason().isEmpty() ? SkillResult.success() : res;
        }
        steps.get(index).start(level, mob);
        stepStarted = true;
        return SkillResult.running();
    }

    @Override
    public void stop(ServerLevel level, CompanionEntity mob) {
        if (stepStarted && index >= 0 && index < steps.size()) {
            steps.get(index).stop(level, mob);
        }
        stepStarted = false;
    }
}
