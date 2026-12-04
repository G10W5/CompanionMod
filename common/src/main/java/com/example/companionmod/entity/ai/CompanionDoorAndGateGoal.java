package com.example.companionmod.entity.ai;

import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.actor.PlayerActor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Opens hand-openable doors (wooden, copper) and fence gates along the companion's path via
 * {@link PlayerActor#interactBlock} and closes them behind once everyone has cleared the doorway.
 */
public class CompanionDoorAndGateGoal extends Goal {
    private final CompanionEntity mob;
    private final Map<BlockPos, Integer> opened = new HashMap<>();

    public CompanionDoorAndGateGoal(CompanionEntity mob) {
        this.mob = mob;
    }

    @Override
    public boolean canUse() {
        return !mob.isInjured() && !mob.isSitting() && mob.level() instanceof ServerLevel;
    }

    @Override
    public boolean canContinueToUse() {
        return canUse();
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void stop() {
        opened.clear();
    }

    @Override
    public void tick() {
        if (!(mob.level() instanceof ServerLevel level)) return;

        // Open doors/gates up to 2 nodes ahead along the active path, plus directly ahead on collision.
        Path path = mob.getNavigation().getPath();
        if (path != null && !path.isDone()) {
            int start = Math.max(0, path.getNextNodeIndex());
            int end = Math.min(start + 2, path.getNodeCount() - 1);
            for (int i = start; i <= end; i++) {
                tryOpenAt(level, path.getNodePos(i));
            }
        }
        if (mob.horizontalCollision) {
            Direction facing = mob.getDirection();
            tryOpenAt(level, mob.blockPosition().relative(facing));
        }

        // Close behind once companion moves clear and no entity stands in the doorway/gate.
        Iterator<Map.Entry<BlockPos, Integer>> it = opened.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<BlockPos, Integer> entry = it.next();
            BlockPos p = entry.getKey();
            if (mob.distanceToSqr(Vec3.atCenterOf(p)) <= 2.25) {
                entry.setValue(12);
                continue;
            }
            int left = entry.getValue() - 1;
            if (left > 0) {
                entry.setValue(left);
                continue;
            }
            BlockState st = level.getBlockState(p);
            if (isHandOpenable(st, true)) {
                AABB box = new AABB(p);
                if (st.getBlock() instanceof DoorBlock) box = box.expandTowards(0, 1, 0);
                List<LivingEntity> blockers = level.getEntitiesOfClass(LivingEntity.class, box, LivingEntity::isAlive);
                if (!blockers.isEmpty()) {
                    entry.setValue(10);
                    continue;
                }
                PlayerActor.interactBlock(level, mob, p);
            }
            it.remove();
        }
    }

    private void tryOpenAt(ServerLevel level, BlockPos candidate) {
        checkSingleOpen(level, candidate);
        BlockPos below = candidate.below();
        BlockState belowSt = level.getBlockState(below);
        if (belowSt.getBlock() instanceof DoorBlock || belowSt.getBlock() instanceof FenceGateBlock) {
            checkSingleOpen(level, below);
        }
    }

    private void checkSingleOpen(ServerLevel level, BlockPos raw) {
        BlockState st = level.getBlockState(raw);
        BlockPos target = raw;
        if (st.getBlock() instanceof DoorBlock && st.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER) {
            target = raw.below();
            st = level.getBlockState(target);
        }
        if (mob.distanceToSqr(Vec3.atCenterOf(target)) > 9.0) return;
        BlockPos imm = target.immutable();
        if (opened.containsKey(imm)) return;
        if (isHandOpenable(st, false) && PlayerActor.interactBlock(level, mob, imm)) {
            opened.put(imm, 24);
        }
    }

    private static boolean isHandOpenable(BlockState st, boolean wantOpen) {
        if (st.getBlock() instanceof DoorBlock door) {
            return door.type().canOpenByHand()
                    && !st.getValue(DoorBlock.POWERED)
                    && st.getValue(DoorBlock.OPEN) == wantOpen;
        }
        if (st.getBlock() instanceof FenceGateBlock) {
            return !st.getValue(FenceGateBlock.POWERED)
                    && st.getValue(FenceGateBlock.OPEN) == wantOpen;
        }
        return false;
    }
}
