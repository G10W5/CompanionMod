package com.example.companionmod.entity.skill;

import com.example.companionmod.compat.McCompat;
import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.CompanionProtection;
import com.example.companionmod.entity.actor.PlayerActor;
import com.example.companionmod.entity.movement.MovementRules;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Reusable player-speed block breaker routing reach checks, tool selection, crack animations,
 * looking, and block breaking through {@link PlayerActor}.
 */
public final class BlockBreaker {
    public enum Result {
        IDLE,
        BREAKING,
        BROKEN,
        FAILED
    }

    private BlockPos target;
    private float damage;
    private int swingTicks;

    public boolean isActive() {
        return target != null;
    }

    public BlockPos target() {
        return target;
    }

    public boolean start(ServerLevel level, CompanionEntity mob, BlockPos pos) {
        if (pos == null) return false;
        BlockState st = level.getBlockState(pos);
        if (st.isAir()) return false;
        if (!CompanionProtection.canModify(level, mob, pos)) return false;
        mob.equipBestToolFor(st);
        float perTick = PlayerActor.destroyProgressPerTick(level, mob, pos);
        if (perTick <= 0f) return false;
        cancel(level, mob);
        this.target = pos.immutable();
        this.damage = 0f;
        this.swingTicks = 0;
        mob.companionLook().lookAt(MovementRules.LookPriority.ACTION, target, 8);
        McCompat.swing(mob, InteractionHand.MAIN_HAND, true);
        return true;
    }

    public Result tick(ServerLevel level, CompanionEntity mob) {
        if (target == null) return Result.IDLE;
        BlockState st = level.getBlockState(target);
        if (st.isAir()) {
            cancel(level, mob);
            return Result.BROKEN;
        }
        Vec3 center = Vec3.atCenterOf(target);
        if (mob.getEyePosition().distanceToSqr(center) > PlayerActor.BLOCK_REACH_SQ) {
            mob.getNavigation().moveTo(center.x, target.getY(), center.z, 1.0);
            return Result.BREAKING;
        }
        mob.getNavigation().stop();
        mob.companionLook().lookAt(MovementRules.LookPriority.ACTION, target, 8);
        mob.equipBestToolFor(st);
        if (++swingTicks % 4 == 1) McCompat.swing(mob, InteractionHand.MAIN_HAND, true);
        float step = PlayerActor.destroyProgressPerTick(level, mob, target);
        if (step <= 0f) {
            cancel(level, mob);
            return Result.FAILED;
        }
        damage += step;
        level.destroyBlockProgress(mob.getId(), target, Math.min(9, (int) (damage * 10.0f)));
        if (damage < 1.0f) return Result.BREAKING;

        BlockPos pos = target;
        level.destroyBlockProgress(mob.getId(), pos, -1);
        target = null;
        damage = 0f;
        swingTicks = 0;
        if (!PlayerActor.destroyBlock(level, mob, pos)) {
            return Result.FAILED;
        }
        return Result.BROKEN;
    }

    public void cancel(ServerLevel level, CompanionEntity mob) {
        if (target != null) {
            level.destroyBlockProgress(mob.getId(), target, -1);
        }
        target = null;
        damage = 0f;
        swingTicks = 0;
    }
}
