package com.example.companionmod.entity.movement;

import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.CompanionProtection;
import com.example.companionmod.entity.actor.PlayerActor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Reusable player-style terrain traversal skills (hazard checks, scaffold selection, gap bridging,
 * 1–2 block wall breaching, and tower pillaring) shared across movement and mining goals.
 */
public final class ObstacleSkills {
    public static final int MAX_SCAFFOLD = 8;

    private ObstacleSkills() {}

    public static boolean isPassable(ServerLevel level, BlockPos pos) {
        BlockState s = level.getBlockState(pos);
        return s.getCollisionShape(level, pos).isEmpty() && s.getFluidState().isEmpty();
    }

    public static boolean isHazardFloor(ServerLevel level, BlockPos floorPos) {
        BlockState s = level.getBlockState(floorPos);
        if (!s.getFluidState().isEmpty()) return true;
        if (s.is(BlockTags.FIRE) || s.is(BlockTags.CAMPFIRES)
                || s.is(Blocks.MAGMA_BLOCK) || s.is(Blocks.CACTUS)
                || s.is(Blocks.SWEET_BERRY_BUSH) || s.is(Blocks.POWDER_SNOW)
                || s.is(Blocks.WITHER_ROSE)) {
            return true;
        }
        return s.getCollisionShape(level, floorPos).isEmpty();
    }

    public static boolean isSafeDrop(ServerLevel level, BlockPos fromStand, int maxDrop) {
        for (int d = 1; d <= maxDrop; d++) {
            BlockPos f = fromStand.below(d);
            if (isPassable(level, f)) continue;
            return !isHazardFloor(level, f);
        }
        return false;
    }

    public static boolean isSafeToBreak(ServerLevel level, CompanionEntity mob, BlockPos pos) {
        BlockState s = level.getBlockState(pos);
        if (s.getDestroySpeed(level, pos) < 0 || !s.getFluidState().isEmpty()) return false;
        if (s.getBlock() instanceof EntityBlock) return false;
        if (!CompanionProtection.canModify(level, mob, pos)) return false;
        for (Direction dd : Direction.values()) {
            if (!level.getBlockState(pos.relative(dd)).getFluidState().isEmpty()) return false;
        }
        return true;
    }

    public static boolean isSafeToBreakForMining(ServerLevel level, BlockPos pos) {
        BlockState s = level.getBlockState(pos);
        if (s.getDestroySpeed(level, pos) < 0 || !s.getFluidState().isEmpty()) return false;
        for (Direction dd : Direction.values()) {
            if (!level.getBlockState(pos.relative(dd)).getFluidState().isEmpty()) return false;
        }
        return true;
    }

    public static boolean isNaturalTerrain(BlockState st) {
        return st.is(BlockTags.DIRT)
                || st.is(BlockTags.LEAVES)
                || st.is(BlockTags.SAND)
                || st.is(BlockTags.SNOW)
                || st.is(BlockTags.BASE_STONE_OVERWORLD)
                || st.is(BlockTags.BASE_STONE_NETHER)
                || st.is(Blocks.GRAVEL)
                || st.is(Blocks.CLAY);
    }

    public static boolean isSafeStep(ServerLevel level, BlockPos stand, List<BlockPos> cells, boolean allowBridge) {
        BlockState floor = level.getBlockState(stand.below());
        if (!floor.getFluidState().isEmpty()) return false;
        if (floor.isAir() && !allowBridge) return false;
        int topY = Integer.MIN_VALUE;
        for (BlockPos c : cells) {
            BlockState s = level.getBlockState(c);
            if (!s.getFluidState().isEmpty() || s.getDestroySpeed(level, c) < 0) return false;
            topY = Math.max(topY, c.getY());
            for (Direction dd : Direction.values()) {
                BlockPos n = c.relative(dd);
                if (cells.contains(n)) continue;
                var f = level.getBlockState(n).getFluidState();
                if (f.is(FluidTags.LAVA) || !f.isEmpty()) return false;
            }
        }
        BlockPos ceil = new BlockPos(stand.getX(), topY + 1, stand.getZ());
        BlockState cs = level.getBlockState(ceil);
        return !(cs.getBlock() instanceof FallingBlock) && cs.getFluidState().isEmpty();
    }

    public static boolean usableScaffold(ItemStack stack, boolean allowLogs, Predicate<BlockState> exclude) {
        if (stack.isEmpty() || !(stack.getItem() instanceof BlockItem bi)) return false;
        Block b = bi.getBlock();
        if (b instanceof FallingBlock || b instanceof EntityBlock) return false;
        BlockState st = b.defaultBlockState();
        if (exclude != null && exclude.test(st)) return allowLogs;
        return st.is(BlockTags.DIRT) || st.is(BlockTags.BASE_STONE_OVERWORLD) || st.is(BlockTags.BASE_STONE_NETHER)
                || st.is(BlockTags.PLANKS) || b == Blocks.COBBLESTONE || b == Blocks.COBBLED_DEEPSLATE
                || b == Blocks.NETHERRACK || (allowLogs && st.is(BlockTags.LOGS));
    }

    public static int findScaffoldSlot(CompanionEntity mob, boolean allowLogs, Predicate<BlockState> exclude) {
        int best = -1, bestScore = Integer.MAX_VALUE;
        for (int i = 0; i < CompanionEntity.INV_SIZE; i++) {
            ItemStack s = mob.storage().getItem(i);
            if (!usableScaffold(s, allowLogs, exclude)) continue;
            Block b = ((BlockItem) s.getItem()).getBlock();
            int score = (b == Blocks.DIRT || b == Blocks.COBBLESTONE || b == Blocks.COBBLED_DEEPSLATE || b == Blocks.NETHERRACK) ? 0
                    : ((exclude != null && exclude.test(b.defaultBlockState())) ? 2 : 1);
            if (score < bestScore) {
                bestScore = score;
                best = i;
            }
        }
        return best;
    }

    public static boolean tryPlaceBridgeBlock(
            ServerLevel level,
            CompanionEntity mob,
            BlockPos gapFloorPos,
            boolean allowLogs,
            Predicate<BlockState> exclude) {
        if (!isPassable(level, gapFloorPos)) return false;
        int slot = findScaffoldSlot(mob, allowLogs, exclude);
        if (slot < 0) return false;
        return PlayerActor.placeBlockFromSlot(level, mob, slot, gapFloorPos);
    }

    public static List<BlockPos> planWallBreach(
            ServerLevel level,
            CompanionEntity mob,
            Direction dir,
            int maxThickness,
            boolean naturalOnly) {
        BlockPos me = mob.blockPosition();
        if (isPassable(level, me.relative(dir)) && isPassable(level, me.relative(dir).above())) {
            return List.of();
        }
        for (int t = 1; t <= maxThickness; t++) {
            BlockPos exitFoot = me.relative(dir, t + 1);
            if (!isPassable(level, exitFoot) || !isPassable(level, exitFoot.above())) continue;
            if (!isSafeDrop(level, exitFoot, MovementRules.SAFE_FALL_DISTANCE)) continue;
            List<BlockPos> toBreak = new ArrayList<>(t * 2);
            boolean ok = true;
            for (int s = 1; s <= t && ok; s++) {
                BlockPos base = me.relative(dir, s);
                BlockPos[] pair = {base, base.above()};
                for (BlockPos c : pair) {
                    if (isPassable(level, c)) continue;
                    BlockState st = level.getBlockState(c);
                    if (!isSafeToBreak(level, mob, c) || (naturalOnly && !isNaturalTerrain(st))) {
                        ok = false;
                        break;
                    }
                    toBreak.add(c.immutable());
                }
                BlockPos ceil = base.above(2);
                BlockState cs = level.getBlockState(ceil);
                if (cs.getBlock() instanceof FallingBlock || !cs.getFluidState().isEmpty()) {
                    ok = false;
                }
            }
            if (ok && !toBreak.isEmpty()) return toBreak;
        }
        return List.of();
    }

    /** Stateful jump-place tower climbing runner shared by follow and mining. */
    public static final class PillarRunner {
        public enum Outcome {
            WORKING,
            DONE,
            NEED_HEADROOM_BREAK,
            FAILED_NO_BLOCKS,
            FAILED_BLOCKED
        }

        private BlockPos target;
        private BlockPos jumpCell;
        private int airTicks;
        private int placed;

        public void start(BlockPos target) {
            if (this.target == null) this.placed = 0;
            this.target = target == null ? null : target.immutable();
            this.jumpCell = null;
            this.airTicks = 0;
        }

        public void reset() {
            this.target = null;
            this.jumpCell = null;
            this.airTicks = 0;
            this.placed = 0;
        }

        public boolean isActive() {
            return target != null;
        }

        public BlockPos target() {
            return target;
        }

        public int placedCount() {
            return placed;
        }

        public Outcome step(
                ServerLevel level,
                CompanionEntity mob,
                boolean allowLogs,
                Predicate<BlockState> exclude,
                Consumer<BlockPos> onPlacedBlock,
                Consumer<BlockPos> onHeadroomBlocker) {
            if (target == null) return Outcome.DONE;
            double feetY = mob.onGround() || jumpCell == null ? mob.getY() : jumpCell.getY();
            Vec3 standEye = new Vec3(mob.getX(), feetY + 1.62, mob.getZ());
            if (standEye.distanceToSqr(Vec3.atCenterOf(target)) <= PlayerActor.BLOCK_REACH_SQ
                    || target.getY() <= mob.blockPosition().getY() + 1) {
                reset();
                return Outcome.DONE;
            }
            mob.getNavigation().stop();
            if (jumpCell == null) {
                if (!mob.onGround()) return Outcome.WORKING;
                if (placed >= MAX_SCAFFOLD) {
                    reset();
                    return Outcome.FAILED_BLOCKED;
                }
                BlockPos feet = mob.blockPosition();
                for (int up = 2; up <= 3; up++) {
                    BlockPos h = feet.above(up);
                    if (isPassable(level, h)) continue;
                    if (isSafeToBreak(level, mob, h)) {
                        if (onHeadroomBlocker != null) onHeadroomBlocker.accept(h.immutable());
                        return Outcome.NEED_HEADROOM_BREAK;
                    }
                    reset();
                    return Outcome.FAILED_BLOCKED;
                }
                if (findScaffoldSlot(mob, allowLogs, exclude) < 0) {
                    reset();
                    return Outcome.FAILED_NO_BLOCKS;
                }
                jumpCell = feet.immutable();
                airTicks = 0;
                mob.getJumpControl().jump();
                return Outcome.WORKING;
            }

            airTicks++;
            if (mob.getY() >= jumpCell.getY() + 1.0
                    || (mob.getY() >= jumpCell.getY() + 0.96 && mob.getDeltaMovement().y > -0.05)) {
                if (mob.getY() < jumpCell.getY() + 1.01) {
                    mob.setPos(mob.getX(), jumpCell.getY() + 1.01, mob.getZ());
                }
                if (isPassable(level, jumpCell)) {
                    int slot = findScaffoldSlot(mob, allowLogs, exclude);
                    if (slot < 0) {
                        reset();
                        return Outcome.FAILED_NO_BLOCKS;
                    }
                    if (!PlayerActor.placeBlockFromSlot(level, mob, slot, jumpCell)) {
                        reset();
                        return Outcome.FAILED_BLOCKED;
                    }
                    placed++;
                    if (onPlacedBlock != null) onPlacedBlock.accept(jumpCell);
                }
                jumpCell = null;
            } else if (airTicks > 25) {
                jumpCell = null;
            }
            return Outcome.WORKING;
        }
    }
}
