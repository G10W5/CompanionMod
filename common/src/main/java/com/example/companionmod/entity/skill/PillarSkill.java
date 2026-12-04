package com.example.companionmod.entity.skill;

import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.actor.PlayerActor;
import com.example.companionmod.entity.movement.ObstacleSkills;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Tower-pillaring skill: approaches the foot of a high target, jumps and places blocks underneath
 * using player rules, clears overhead leaves/blocks when safe, and tears temporary towers back down.
 */
public class PillarSkill implements CompanionSkill {
    public static final int MAX_SCAFFOLD = 24;

    private final Deque<BlockPos> scaffold = new ArrayDeque<>();
    private final BlockBreaker breaker = new BlockBreaker();
    private final boolean standaloneAllowLogs;
    private final boolean reclaimAfter;

    private BlockPos target;
    private BlockPos jumpCell;
    private int airTicks;
    private int placed;
    private int cleanupWait;
    private boolean climbingDone;
    private int walkTicks;
    private boolean walkingToFoot;

    public PillarSkill() {
        this(null, false, false);
    }

    public PillarSkill(BlockPos target, boolean allowLogs, boolean reclaimAfter) {
        this.target = target == null ? null : target.immutable();
        this.standaloneAllowLogs = allowLogs;
        this.reclaimAfter = reclaimAfter;
    }

    @Override
    public String name() {
        return "pillar";
    }

    @Override
    public String statusLabel() {
        return "Climbing";
    }

    public boolean hasTarget() {
        return target != null;
    }

    public BlockPos target() {
        return target;
    }

    public boolean containsScaffold(BlockPos pos) {
        return scaffold.contains(pos);
    }

    public boolean hasScaffoldBlocks() {
        return !scaffold.isEmpty();
    }

    public int placedCount() {
        return placed;
    }

    public void resetPlacedCount() {
        placed = 0;
    }

    public void endPillar() {
        target = null;
        jumpCell = null;
        airTicks = 0;
        walkingToFoot = false;
        walkTicks = 0;
    }

    public void clearAll() {
        endPillar();
        scaffold.clear();
        placed = 0;
        cleanupWait = 0;
        climbingDone = false;
    }

    public void onGiveUp(BlockPos badTarget) {
        if (badTarget != null && badTarget.equals(target)) endPillar();
    }

    @Override
    public void start(ServerLevel level, CompanionEntity mob) {
        jumpCell = null;
        airTicks = 0;
        placed = 0;
        cleanupWait = 0;
        climbingDone = false;
        walkTicks = 0;
        walkingToFoot = false;
    }

    @Override
    public void stop(ServerLevel level, CompanionEntity mob) {
        breaker.cancel(level, mob);
        mob.getNavigation().stop();
        jumpCell = null;
        walkingToFoot = false;
    }

    @Override
    public SkillResult tick(ServerLevel level, CompanionEntity mob) {
        if (target == null) return SkillResult.fail("no_target");
        if (breaker.isActive()) {
            BlockBreaker.Result r = breaker.tick(level, mob);
            if (r == BlockBreaker.Result.FAILED) return SkillResult.fail("blocked");
            return SkillResult.running();
        }
        if (climbingDone) {
            if (!reclaimAfter || !cleanupScaffold(level, mob, breaker, c -> mob.getEyePosition().distanceToSqr(c) <= PlayerActor.BLOCK_REACH_SQ)) {
                return SkillResult.success("Reached height");
            }
            return SkillResult.running();
        }
        if (walkingToFoot) {
            BlockPos foot = groundBelow(level, target, st -> false).above();
            int h = Math.max(Math.abs(target.getX() - mob.blockPosition().getX()),
                    Math.abs(target.getZ() - mob.blockPosition().getZ()));
            if (h <= 2 || mob.blockPosition().distSqr(foot) <= 4.0) {
                walkingToFoot = false;
                mob.getNavigation().stop();
            } else if (++walkTicks > 120 || mob.getNavigation().isDone()) {
                return SkillResult.fail("unreachable");
            } else {
                return SkillResult.running();
            }
        }
        int h = Math.max(Math.abs(target.getX() - mob.blockPosition().getX()),
                Math.abs(target.getZ() - mob.blockPosition().getZ()));
        if (h > 2) {
            BlockPos foot = groundBelow(level, target, st -> false).above();
            Path p = mob.getNavigation().createPath(foot, 2);
            if (p == null || !p.canReach()) return SkillResult.fail("unreachable");
            walkingToFoot = true;
            walkTicks = 0;
            mob.getNavigation().moveTo(p, 1.0);
            return SkillResult.running();
        }
        Deque<BlockPos> headroom = new ArrayDeque<>();
        SkillResult res = tickMiningPillar(
                level, mob, reclaimAfter, standaloneAllowLogs, st -> false,
                pos -> true, headroom, pos -> {}, msg -> {});
        if (!headroom.isEmpty()) {
            if (!breaker.start(level, mob, headroom.poll())) {
                return SkillResult.fail("blocked");
            }
            return SkillResult.running();
        }
        if (res.succeeded()) {
            if (reclaimAfter && !scaffold.isEmpty()) {
                climbingDone = true;
                return SkillResult.running();
            }
            return res;
        }
        return res;
    }

    /** Mining-integrated pillar climb: checks headroom/reach, jumps, and places via PlayerActor. */
    public SkillResult tickMiningPillar(
            ServerLevel level,
            CompanionEntity mob,
            boolean recordTempScaffold,
            boolean allowLogs,
            Predicate<BlockState> exclude,
            Predicate<BlockPos> stillValidTarget,
            Deque<BlockPos> headroomQueue,
            Consumer<BlockPos> onPlaced,
            Consumer<String> diag) {
        if (target == null || !stillValidTarget.test(target)) {
            diag.accept("pillar end: target gone");
            endPillar();
            return SkillResult.fail("target_gone");
        }
        double feetY = mob.onGround() || jumpCell == null ? mob.getY() : jumpCell.getY();
        Vec3 standEye = new Vec3(mob.getX(), feetY + 1.62, mob.getZ());
        if (standEye.distanceToSqr(Vec3.atCenterOf(target)) <= PlayerActor.BLOCK_REACH_SQ) {
            diag.accept("pillar done: target in standing reach");
            endPillar();
            return SkillResult.success();
        }
        if (target.getY() <= mob.blockPosition().getY() + 1) {
            diag.accept("pillar end: target no longer above us");
            endPillar();
            return SkillResult.success();
        }
        mob.getNavigation().stop();
        if (jumpCell == null) {
            if (!mob.onGround()) return SkillResult.running();
            if (scaffold.size() >= MAX_SCAFFOLD || placed >= MAX_SCAFFOLD) {
                diag.accept("pillar end: scaffold limit " + placed);
                return SkillResult.fail("too_high");
            }
            BlockPos feet = mob.blockPosition();
            for (int up = 2; up <= 3; up++) {
                BlockPos h = feet.above(up);
                if (ObstacleSkills.isPassable(level, h)) continue;
                if (ObstacleSkills.isSafeToBreakForMining(level, h)) {
                    headroomQueue.add(h.immutable());
                    return SkillResult.running();
                }
                diag.accept("pillar end: unbreakable headroom at " + h);
                return SkillResult.fail("blocked");
            }
            if (ObstacleSkills.findScaffoldSlot(mob, allowLogs, exclude) < 0) {
                diag.accept("pillar end: no scaffold block in bag");
                return SkillResult.fail("no_scaffold");
            }
            jumpCell = feet.immutable();
            airTicks = 0;
            diag.accept("tower jump #" + placed + " from y=" + String.format(java.util.Locale.ROOT, "%.1f", mob.getY())
                    + " to cell y=" + jumpCell.getY());
            mob.getJumpControl().jump();
            return SkillResult.running();
        }

        airTicks++;
        if (mob.getY() >= jumpCell.getY() + 1.0
                || (mob.getY() >= jumpCell.getY() + 0.96 && mob.getDeltaMovement().y > -0.05)) {
            if (mob.getY() < jumpCell.getY() + 1.01) {
                mob.setPos(mob.getX(), jumpCell.getY() + 1.01, mob.getZ());
            }
            if (ObstacleSkills.isPassable(level, jumpCell)) {
                int slot = ObstacleSkills.findScaffoldSlot(mob, allowLogs, exclude);
                if (slot < 0) {
                    diag.accept("pillar FAILED: bag ran out of scaffold blocks mid-climb");
                    return SkillResult.fail("no_scaffold");
                }
                if (!PlayerActor.placeBlockFromSlot(level, mob, slot, jumpCell)) {
                    diag.accept("pillar FAILED: placement refused");
                    return SkillResult.fail("blocked");
                }
                placed++;
                if (recordTempScaffold) scaffold.addLast(jumpCell);
                onPlaced.accept(jumpCell);
                diag.accept("pillar: placed block #" + placed + " into " + jumpCell);
            } else {
                diag.accept("pillar: cell occupied while airborne (" + jumpCell + ")");
            }
            jumpCell = null;
        } else if (airTicks > 25) {
            diag.accept("TOWER JUMP DID NOT LIFT: y=" + String.format(java.util.Locale.ROOT, "%.2f", mob.getY())
                    + " cell=" + jumpCell.getY() + " ground=" + mob.onGround() + " water=" + mob.isInWater());
            jumpCell = null;
        }
        return SkillResult.running();
    }

    public boolean prepareApproach(BlockPos target, boolean resetCount) {
        if (this.target == null && resetCount) placed = 0;
        this.target = target.immutable();
        this.jumpCell = null;
        this.airTicks = 0;
        return true;
    }

    /** Climbs down by breaking the top block we placed and recovers the block. true = still busy. */
    public boolean cleanupScaffold(
            ServerLevel level,
            CompanionEntity mob,
            BlockBreaker breaker,
            Predicate<Vec3> inReach) {
        while (!scaffold.isEmpty() && level.getBlockState(scaffold.peekLast()).isAir()) {
            scaffold.pollLast();
        }
        if (scaffold.isEmpty()) {
            cleanupWait = 0;
            return false;
        }
        BlockPos top = scaffold.peekLast();
        if (!inReach.test(Vec3.atCenterOf(top))) {
            if (++cleanupWait > 120) {
                scaffold.clear();
                cleanupWait = 0;
                return false;
            }
            mob.getNavigation().moveTo(top.getX() + 0.5, top.getY(), top.getZ() + 0.5, 1.0);
            return true;
        }
        cleanupWait = 0;
        if (!breaker.start(level, mob, top)) {
            scaffold.pollLast();
        }
        return true;
    }

    /** Solid ground under the target's column (skips air, leaves, and matching target material). */
    public static BlockPos groundBelow(ServerLevel level, BlockPos target, Predicate<BlockState> skipMaterial) {
        BlockPos g = target;
        while (g.getY() > level.getMinY()) {
            BlockState st = level.getBlockState(g);
            if (st.getCollisionShape(level, g).isEmpty() || skipMaterial.test(st) || st.is(BlockTags.LEAVES)) {
                g = g.below();
            } else {
                break;
            }
        }
        return g;
    }
}
