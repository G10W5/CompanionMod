package com.example.companionmod.entity.skill;

import com.example.companionmod.compat.McCompat;
import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.CompanionProtection;
import com.example.companionmod.entity.actor.PlayerActor;
import com.example.companionmod.entity.movement.MovementRules;
import com.example.companionmod.entity.movement.ObstacleSkills;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.LightLayer;

/** Walks within reach of an indoor/covered dark floor cell and places a carried torch via {@link PlayerActor}. */
public class LightDarkSpotSkill implements CompanionSkill {
    private static final int MAX_WALK_TICKS = 160;

    private final BlockPos targetPos;
    private int walkTicks;

    public LightDarkSpotSkill(BlockPos targetPos) {
        this.targetPos = targetPos == null ? null : targetPos.immutable();
    }

    public static int findTorchSlot(CompanionEntity mob) {
        if (mob == null) return -1;
        ItemStack offhand = mob.storage().getItem(CompanionEntity.OFFHAND_SLOT);
        if (offhand.is(Items.TORCH) || offhand.is(Items.SOUL_TORCH)) {
            return CompanionEntity.OFFHAND_SLOT;
        }
        for (int i = 0; i < CompanionEntity.INV_SIZE; i++) {
            ItemStack stack = mob.storage().getItem(i);
            if (stack.is(Items.TORCH) || stack.is(Items.SOUL_TORCH)) {
                return i;
            }
        }
        return -1;
    }

    @Override
    public String name() {
        return "light_dark_spot";
    }

    @Override
    public String statusLabel() {
        return "Lighting dark spot";
    }

    @Override
    public void start(ServerLevel level, CompanionEntity mob) {
        walkTicks = 0;
    }

    @Override
    public void stop(ServerLevel level, CompanionEntity mob) {
        mob.getNavigation().stop();
    }

    @Override
    public SkillResult tick(ServerLevel level, CompanionEntity mob) {
        if (targetPos == null
                || !CompanionProtection.canModify(level, mob, targetPos)
                || !level.getBlockState(targetPos).isAir()
                || !level.getBlockState(targetPos.below()).isFaceSturdy(level, targetPos.below(), Direction.UP)
                || ObstacleSkills.isHazardFloor(level, targetPos.below())
                || level.getBrightness(LightLayer.BLOCK, targetPos) > 0) {
            return SkillResult.fail("cannot_place");
        }

        if (mob.getEyePosition().distanceToSqr(targetPos.getX() + 0.5, targetPos.getY() + 0.5, targetPos.getZ() + 0.5) > PlayerActor.BLOCK_REACH_SQ) {
            mob.getNavigation().moveTo(targetPos.getX() + 0.5, targetPos.getY(), targetPos.getZ() + 0.5, 1.05);
            mob.companionLook().lookAt(MovementRules.LookPriority.PATH_AHEAD, targetPos, 4);
            if (++walkTicks > MAX_WALK_TICKS) {
                return SkillResult.fail("unreachable");
            }
            return SkillResult.running();
        }

        mob.getNavigation().stop();
        mob.companionLook().lookAt(MovementRules.LookPriority.ACTION, targetPos, 10);

        int slot = findTorchSlot(mob);
        if (slot < 0) {
            return SkillResult.fail("no_torch");
        }
        if (PlayerActor.placeBlockFromSlot(level, mob, slot, targetPos)) {
            McCompat.swing(mob, InteractionHand.MAIN_HAND, true);
            return SkillResult.success("Lit a dark spot");
        }
        return SkillResult.fail("cannot_place");
    }
}
