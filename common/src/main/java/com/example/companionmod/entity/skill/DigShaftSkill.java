package com.example.companionmod.entity.skill;

import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.movement.ObstacleSkills;
import com.example.companionmod.entity.task.MineTask;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.Path;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Staircase, tunnel, and shaft digging skill: plans liquid-safe 2-high/3-high tunnel and stair steps,
 * walks slopes, inspects caves, and probes branch walls. Also runnable standalone to dig down to a
 * target Y or ascend back to daylight.
 */
public class DigShaftSkill implements CompanionSkill {
    public record StepPlan(BlockPos stand, BlockPos bridgeCell, List<BlockPos> toClear, int dirData) {}

    private final boolean ascend;
    private final int targetY;
    private final BlockBreaker breaker = new BlockBreaker();
    private final Deque<BlockPos> pending = new ArrayDeque<>();

    private Direction dir;
    private BlockPos walkStand;
    private BlockPos bridgeCell;
    private int stuckTurns;
    private int bridgeRun;
    private int walkTicks;

    private DigShaftSkill(boolean ascend, int targetY, Direction dir) {
        this.ascend = ascend;
        this.targetY = targetY;
        this.dir = (dir != null && dir.getAxis().isHorizontal()) ? dir : Direction.NORTH;
    }

    public static DigShaftSkill ascendToSurface(Direction dir) {
        return new DigShaftSkill(true, Integer.MAX_VALUE, dir);
    }

    public static DigShaftSkill descendTo(int targetY, Direction dir) {
        return new DigShaftSkill(false, targetY, dir);
    }

    @Override
    public String name() {
        return ascend ? "ascend_shaft" : "dig_shaft";
    }

    @Override
    public String statusLabel() {
        return ascend ? "Digging up" : "Digging down";
    }

    @Override
    public void start(ServerLevel level, CompanionEntity mob) {
        pending.clear();
        walkStand = null;
        bridgeCell = null;
        stuckTurns = 0;
        bridgeRun = 0;
        walkTicks = 0;
    }

    @Override
    public void stop(ServerLevel level, CompanionEntity mob) {
        breaker.cancel(level, mob);
        pending.clear();
        walkStand = null;
        bridgeCell = null;
        mob.getNavigation().stop();
    }

    @Override
    public SkillResult tick(ServerLevel level, CompanionEntity mob) {
        if (ascend && atSurface(level, mob.blockPosition())) {
            return SkillResult.success("Reached surface");
        }
        if (!ascend && (mob.blockPosition().getY() <= targetY || mob.blockPosition().getY() <= level.getMinY() + 6)) {
            return SkillResult.success("Reached y=" + mob.blockPosition().getY());
        }
        if (breaker.isActive()) {
            BlockBreaker.Result res = breaker.tick(level, mob);
            if (res == BlockBreaker.Result.FAILED) {
                pending.clear();
                walkStand = null;
                bridgeCell = null;
                if (++stuckTurns >= 4) return SkillResult.fail("blocked");
                dir = dir.getClockWise();
            }
            return SkillResult.running();
        }
        if (walkStand != null) {
            if (bridgeCell != null) {
                BlockPos b = bridgeCell;
                bridgeCell = null;
                if (ObstacleSkills.isPassable(level, b) && !BridgeSkill.placeBridgeCell(level, mob, b, false, st -> false)) {
                    walkStand = null;
                    return SkillResult.fail("no_scaffold");
                }
            }
            double dx = walkStand.getX() + 0.5 - mob.getX();
            double dz = walkStand.getZ() + 0.5 - mob.getZ();
            double dy = walkStand.getY() - mob.getY();
            if (Math.abs(dx) < 0.45 && Math.abs(dz) < 0.45 && Math.abs(dy) < 0.55) {
                walkStand = null;
                walkTicks = 0;
                stuckTurns = 0;
                return SkillResult.running();
            }
            mob.getMoveControl().setWantedPosition(walkStand.getX() + 0.5, walkStand.getY(), walkStand.getZ() + 0.5, 1.15);
            if (dy > 0.3 && dy <= 1.6 && mob.onGround()
                    && ObstacleSkills.isPassable(level, mob.blockPosition().above(2))
                    && ObstacleSkills.isPassable(level, mob.blockPosition().above(3))) {
                mob.getJumpControl().jump();
            }
            if (++walkTicks > 120) {
                walkStand = null;
                walkTicks = 0;
                if (++stuckTurns >= 4) return SkillResult.fail("blocked");
            }
            return SkillResult.running();
        }
        if (!pending.isEmpty()) {
            BlockPos head = pending.peek();
            BlockPos up = head;
            while (level.getBlockState(up.above()).getBlock() instanceof FallingBlock) up = up.above();
            if (up != head) {
                breaker.start(level, mob, up);
                return SkillResult.running();
            }
            breaker.start(level, mob, pending.poll());
            return SkillResult.running();
        }
        if (!mob.onGround() && !mob.isInWater()) return SkillResult.running();

        StepPlan plan = planStep(
                level, mob, !ascend, MineTask.Phase.DESCEND,
                dir, ascend ? 1 : -1, true, bridgeRun,
                ObstacleSkills.findScaffoldSlot(mob, false, st -> false) >= 0);
        if (plan == null) {
            dir = dir.getClockWise();
            if (++stuckTurns >= 4) return SkillResult.fail("blocked");
            return SkillResult.running();
        }
        pending.addAll(plan.toClear());
        bridgeCell = plan.bridgeCell();
        bridgeRun = plan.bridgeCell() != null ? bridgeRun + 1 : 0;
        walkStand = plan.stand();
        walkTicks = 0;
        dir = Direction.from2DDataValue(plan.dirData());
        return SkillResult.running();
    }

    /** Plans one liquid-safe tunnel/staircase step ({@code dyStep} -1 down, 0 level, +1 up). */
    public static StepPlan planStep(
            ServerLevel level,
            CompanionEntity mob,
            boolean deep,
            MineTask.Phase phase,
            Direction first,
            int dyStep,
            boolean allowTurn,
            int bridgeRun,
            boolean hasScaffold) {
        Direction[] order = allowTurn
                ? new Direction[]{first, first.getClockWise(), first.getCounterClockWise(), first.getOpposite()}
                : new Direction[]{first};
        BlockPos me = mob.blockPosition();
        for (Direction d : order) {
            BlockPos stand = me.relative(d).above(dyStep);
            List<BlockPos> cells = new ArrayList<>(6);
            cells.add(stand);
            cells.add(stand.above());
            if (dyStep == 0 && phase == MineTask.Phase.BRANCH) cells.add(stand.above(2));
            if (dyStep < 0) cells.add(stand.above(2));
            if (dyStep > 0) {
                cells.add(me.above(2));
                cells.add(me.above(3));
            }
            boolean bridge = dyStep == 0 && deep && bridgeRun < BridgeSkill.MAX_BRIDGE_RUN && hasScaffold
                    && level.getBlockState(stand.below()).isAir();
            if (!ObstacleSkills.isSafeStep(level, stand, cells, bridge)) continue;
            List<BlockPos> toClear = new ArrayList<>(cells.size());
            for (BlockPos c : cells) {
                if (!ObstacleSkills.isPassable(level, c)) toClear.add(c.immutable());
            }
            return new StepPlan(
                    stand.immutable(),
                    bridge ? stand.below().immutable() : null,
                    toClear,
                    d.get2DDataValue());
        }
        return null;
    }

    public static boolean atSurface(ServerLevel level, BlockPos p) {
        int surf = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, p.getX(), p.getZ());
        return p.getY() >= surf - 1 || level.canSeeSky(p.above());
    }

    /** Returns a reachable natural down-slope path (6, 16, or 32 blocks below), or null. */
    public static Path walkDownSlopePath(ServerLevel level, CompanionEntity mob) {
        BlockPos me = mob.blockPosition();
        for (int depth : new int[]{6, 16, 32}) {
            BlockPos down = me.below(depth);
            Path p = mob.getNavigation().createPath(down, 2);
            if (p != null && p.canReach()) return p;
        }
        return null;
    }

    public static boolean isCaveCell(ServerLevel level, BlockPos c) {
        if (!ObstacleSkills.isPassable(level, c) || !ObstacleSkills.isPassable(level, c.above())) return false;
        if (level.getBlockState(c.below()).getCollisionShape(level, c.below()).isEmpty()) return false;
        int air = 0;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            if (ObstacleSkills.isPassable(level, c.relative(d))) air++;
        }
        return air >= 2 || ObstacleSkills.isPassable(level, c.above(2));
    }

    public static BlockPos findCaveSpot(ServerLevel level, BlockPos around) {
        for (int dy = -5; dy <= 8; dy++) {
            BlockPos c = around.above(dy);
            if (ObstacleSkills.isPassable(level, c) && ObstacleSkills.isPassable(level, c.above())
                    && !level.getBlockState(c.below()).getCollisionShape(level, c.below()).isEmpty()) {
                return c;
            }
        }
        return null;
    }

    public static int digTrays(
            ServerLevel level,
            CompanionEntity mob,
            MineTask t,
            Deque<BlockPos> pending,
            Deque<BlockPos> vein,
            Predicate<BlockState> matcher) {
        if (pending.size() > 12) return 0;
        Direction cat = Direction.from2DDataValue(t.dirData);
        BlockPos me = mob.blockPosition();
        int queued = 0;
        for (Direction side : new Direction[]{cat.getClockWise(), cat.getCounterClockWise()}) {
            for (int depth = 1; depth <= 4; depth++) {
                boolean open = true;
                for (int h = 0; h <= 1; h++) {
                    BlockPos c = me.relative(side, depth).above(h);
                    if (pending.contains(c) || vein.contains(c)) continue;
                    if (ObstacleSkills.isPassable(level, c)) continue;
                    if (matcher.test(level.getBlockState(c))) {
                        vein.add(c);
                        continue;
                    }
                    if (!ObstacleSkills.isSafeToBreakForMining(level, c)) {
                        open = false;
                        break;
                    }
                    pending.add(c);
                    queued++;
                }
                if (!open) break;
            }
        }
        return queued;
    }

    public static void probe(
            ServerLevel level,
            CompanionEntity mob,
            MineTask t,
            Iterable<Direction> dirs,
            Deque<BlockPos> vein,
            Predicate<BlockState> matcher,
            Consumer<String> diag) {
        BlockPos me = mob.blockPosition();
        for (Direction side : dirs) {
            for (int depth = 1; depth <= 2; depth++) {
                for (int h = 0; h <= 1; h++) {
                    BlockPos c = me.relative(side, depth).above(h);
                    if (vein.size() >= 24) return;
                    if (!vein.contains(c) && matcher.test(level.getBlockState(c))) {
                        vein.add(c);
                        diag.accept("probe: " + t.blockId + " spotted " + depth + " behind the " + side + " wall at " + c);
                    }
                }
            }
        }
    }
}
