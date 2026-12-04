package com.example.companionmod.entity.skill;

import com.example.companionmod.entity.CompanionEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;

/** Walks an 8-point patrol ring of radius 9 around the companion anchor. */
public class PatrolSkill implements CompanionSkill {
    private final int maxLaps;
    private int cooldown;
    private int lapsDone;

    public PatrolSkill() {
        this(0);
    }

    public PatrolSkill(int maxLaps) {
        this.maxLaps = Math.max(0, maxLaps);
    }

    @Override
    public String name() {
        return "patrol";
    }

    @Override
    public String statusLabel() {
        return "Patrolling";
    }

    @Override
    public void start(ServerLevel level, CompanionEntity mob) {
        mob.setPatrolIndex(0);
        cooldown = 0;
        lapsDone = 0;
    }

    @Override
    public void stop(ServerLevel level, CompanionEntity mob) {
        mob.getNavigation().stop();
    }

    @Override
    public SkillResult tick(ServerLevel level, CompanionEntity mob) {
        if (--cooldown > 0) return SkillResult.running();
        cooldown = 10;
        BlockPos anchor = mob.anchor();
        int index = mob.patrolIndex();
        double angle = index * Math.PI / 4.0;
        int x = anchor.getX() + (int) Math.round(Math.cos(angle) * 9.0);
        int z = anchor.getZ() + (int) Math.round(Math.sin(angle) * 9.0);
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        boolean moved = mob.getNavigation().moveTo(x + 0.5, y, z + 0.5, 1.0);
        if (!moved || mob.getNavigation().isDone() || mob.distanceToSqr(x + 0.5, y, z + 0.5) < 6.0) {
            int next = (index + 1) % 8;
            mob.setPatrolIndex(next);
            if (next == 0) {
                lapsDone++;
                if (maxLaps > 0 && lapsDone >= maxLaps) {
                    return SkillResult.success("Patrol complete");
                }
            }
        }
        return SkillResult.running();
    }
}
