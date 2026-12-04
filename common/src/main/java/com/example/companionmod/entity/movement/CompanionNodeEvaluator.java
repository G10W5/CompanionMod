package com.example.companionmod.entity.movement;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.PathfindingContext;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Extends vanilla ground A* node evaluation so the companion routes through hand-openable closed
 * fence gates, up/down ladders and vines, and cleanly onto dry 1-block shorelines from water.
 */
public class CompanionNodeEvaluator extends WalkNodeEvaluator {

    @Override
    public PathType getPathType(PathfindingContext context, int x, int y, int z) {
        BlockState st = context.getBlockState(new BlockPos(x, y, z));
        if (st.getBlock() instanceof FenceGateBlock && !st.getValue(FenceGateBlock.OPEN)) {
            return PathType.DOOR_WOOD_CLOSED;
        }
        if (st.is(BlockTags.CLIMBABLE)) {
            return PathType.WALKABLE;
        }
        return super.getPathType(context, x, y, z);
    }

    @Override
    public int getNeighbors(Node[] neighbors, Node current) {
        int count = super.getNeighbors(neighbors, current);
        if (currentContext == null) return count;

        BlockPos pos = new BlockPos(current.x, current.y, current.z);
        if (count < neighbors.length && currentContext.getBlockState(pos).is(BlockTags.CLIMBABLE)) {
            BlockPos above = pos.above();
            BlockPos headAbove = pos.above(2);
            BlockState aboveState = currentContext.getBlockState(above);
            boolean upPassable = aboveState.is(BlockTags.CLIMBABLE)
                    || aboveState.getCollisionShape(currentContext.level(), above).isEmpty();
            boolean headClear = currentContext.getBlockState(headAbove)
                    .getCollisionShape(currentContext.level(), headAbove).isEmpty();
            if (upPassable && headClear) {
                Node up = getNode(current.x, current.y + 1, current.z);
                if (up != null && !up.closed) {
                    up.type = PathType.WALKABLE;
                    up.costMalus = 0.0f;
                    neighbors[count++] = up;
                }
            }
        }

        if (count < neighbors.length && current.y - 1 >= currentContext.level().getMinY()
                && currentContext.getBlockState(pos.below()).is(BlockTags.CLIMBABLE)) {
            Node down = getNode(current.x, current.y - 1, current.z);
            if (down != null && !down.closed) {
                down.type = PathType.WALKABLE;
                down.costMalus = 0.0f;
                neighbors[count++] = down;
            }
        }

        if (count < neighbors.length && !currentContext.getBlockState(pos).getFluidState().isEmpty()) {
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                if (count >= neighbors.length) break;
                int nx = current.x + dir.getStepX();
                int nz = current.z + dir.getStepZ();
                BlockPos floorPos = new BlockPos(nx, current.y, nz);
                BlockPos standPos = new BlockPos(nx, current.y + 1, nz);
                BlockPos headPos = new BlockPos(nx, current.y + 2, nz);

                BlockState floorState = currentContext.getBlockState(floorPos);
                if (!floorState.getFluidState().isEmpty() || isHazardShore(floorState)) continue;
                VoxelShape floorShape = floorState.getCollisionShape(currentContext.level(), floorPos);
                if (floorShape.isEmpty() || floorShape.max(Direction.Axis.Y) > 1.0) continue;

                BlockState standState = currentContext.getBlockState(standPos);
                BlockState headState = currentContext.getBlockState(headPos);
                if (!standState.getFluidState().isEmpty() || !headState.getFluidState().isEmpty()) continue;
                if (!standState.getCollisionShape(currentContext.level(), standPos).isEmpty()) continue;
                if (!headState.getCollisionShape(currentContext.level(), headPos).isEmpty()) continue;

                Node shore = getNode(nx, current.y + 1, nz);
                if (shore != null && !shore.closed) {
                    shore.type = PathType.WALKABLE;
                    shore.costMalus = 0.0f;
                    neighbors[count++] = shore;
                }
            }
        }

        return count;
    }

    private static boolean isHazardShore(BlockState st) {
        return st.is(BlockTags.FIRE)
                || st.is(BlockTags.CAMPFIRES)
                || st.is(Blocks.LAVA)
                || st.is(Blocks.MAGMA_BLOCK)
                || st.is(Blocks.CACTUS)
                || st.is(Blocks.SWEET_BERRY_BUSH)
                || st.is(Blocks.WITHER_ROSE);
    }
}
