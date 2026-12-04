package com.example.companionmod.entity.skill;

import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.movement.MovementRules;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;

/** Relaxed surface wandering around the companion anchor within {@code radius}. */
public class WanderSkill implements CompanionSkill {
    private final int radius;
    private final int maxStops;
    private int cooldown;
    private int stopsDone;
    private BlockPos target;

    public WanderSkill() {
        this(11, 0);
    }

    public WanderSkill(int radius, int maxStops) {
        this.radius = Math.max(3, radius);
        this.maxStops = Math.max(0, maxStops);
    }

    @Override
    public String name() {
        return "wander";
    }

    @Override
    public String statusLabel() {
        return "Wandering";
    }

    @Override
    public void start(ServerLevel level, CompanionEntity mob) {
        cooldown = 0;
        stopsDone = 0;
        target = null;
    }

    @Override
    public void stop(ServerLevel level, CompanionEntity mob) {
        mob.getNavigation().stop();
        target = null;
    }

    @Override
    public SkillResult tick(ServerLevel level, CompanionEntity mob) {
        if (target != null && !mob.getNavigation().isDone()) {
            mob.companionLook().lookAt(MovementRules.LookPriority.PATH_AHEAD, target.getX() + 0.5, target.getY() + 1.0, target.getZ() + 0.5, 4);
            return SkillResult.running();
        }
        if (target != null) {
            target = null;
            stopsDone++;
            if (maxStops > 0 && stopsDone >= maxStops) {
                return SkillResult.success("Done wandering");
            }
        }
        if (--cooldown > 0) return SkillResult.running();
        cooldown = 40;
        BlockPos anchor = mob.anchor();
        int dx = mob.getRandom().nextIntBetweenInclusive(-radius, radius);
        int dz = mob.getRandom().nextIntBetweenInclusive(-radius, radius);
        if (Math.abs(dx) < 3 && Math.abs(dz) < 3) dx += 3;
        int x = anchor.getX() + dx;
        int z = anchor.getZ() + dz;
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        target = new BlockPos(x, y, z);
        if (!mob.getNavigation().moveTo(x + 0.5, y, z + 0.5, 0.85)) {
            target = null;
        }
        return SkillResult.running();
    }
}
