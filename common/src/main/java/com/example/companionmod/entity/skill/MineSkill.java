package com.example.companionmod.entity.skill;

import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.CompanionProtection;
import com.example.companionmod.entity.actor.PlayerActor;
import com.example.companionmod.entity.movement.ObstacleSkills;
import com.example.companionmod.entity.task.MineTask;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Full surface gathering + deep vein/branch mining skill, built by composing {@link BlockBreaker},
 * {@link BridgeSkill}, {@link PillarSkill}, and {@link DigShaftSkill}.
 */
public class MineSkill implements CompanionSkill {
    private static final org.slf4j.Logger LOG = LogUtils.getLogger();
    private static final double REACH_SQ = PlayerActor.BLOCK_REACH_SQ;
    private static final int LEG_LEN = 36, SIDE_LEN = 3, MAX_LEGS = 8;
    private static final int WALK_STAND = 0, WALK_REACH = 1, WALK_FREE = 2, WALK_EXPLORE = 3;
    private static final int MAX_EXPLORE_LEGS = 30, SIGHT_RADIUS = 56, SIGHT_MIN = 16;

    private static final Map<Block, Boolean> MATCH_CACHE = new HashMap<>();
    private static String matchCacheId = "";

    private final BlockBreaker breaker = new BlockBreaker();
    private final PillarSkill pillar = new PillarSkill();
    private final Deque<BlockPos> pending = new ArrayDeque<>();
    private final Deque<BlockPos> vein = new ArrayDeque<>();
    private final Set<BlockPos> unreachable = new HashSet<>();
    private final Deque<BlockPos> explored = new ArrayDeque<>();
    private final Map<BlockPos, Integer> approachTries = new HashMap<>();

    private BlockPos walkTo, oreTarget, stepStand, approachTarget, bridgeCell;
    private int walkMode, walkTicks, stuck, wanderTries, torchCooldown;
    private int bridgeRun, walkRetries, branchBoxed, standStall, lastTaskSerial, watchMined;
    private int lastDescendY = Integer.MIN_VALUE;
    private boolean torchWarned, taskWasPaused, descendResume;
    private long lastProgress, lastSpeak, nextScanAt, nextSightAt, nextExploreAt, nextProbeAt;
    private long lastUnreachableClear, softRecoverAt, lastDiagLog, lastDescendDrop, watchAt, lastWaitLog, walkBestTick;
    private long caveSearchUntil, nextCaveAt;
    private double bestH = Double.MAX_VALUE;
    private double walkBestD = Double.MAX_VALUE;
    private Vec3 watchPos;
    private String waitingFor;
    private String lastDiag = "";

    @Override
    public String name() {
        return "mine";
    }

    @Override
    public String statusLabel() {
        return stateName();
    }

    public String stateName() {
        return breaker.isActive() ? "digging"
                : walkTo != null ? "walking"
                : pillar.hasTarget() ? "climbing"
                : !pending.isEmpty() ? "clearing"
                : "planning";
    }

    @Override
    public void start(ServerLevel level, CompanionEntity mob) {
        resetTransient();
        lastProgress = level.getGameTime();
    }

    @Override
    public void stop(ServerLevel level, CompanionEntity mob) {
        breaker.cancel(level, mob);
        resetTransient();
        mob.getNavigation().stop();
    }

    private void resetTransient() {
        pending.clear();
        vein.clear();
        walkTo = oreTarget = stepStand = null;
        walkTicks = stuck = wanderTries = 0;
        nextScanAt = nextSightAt = nextExploreAt = 0;
        explored.clear();
        approachTries.clear();
        approachTarget = bridgeCell = null;
        pillar.endPillar();
        watchAt = 0;
        caveSearchUntil = 0;
        nextCaveAt = 0;
        torchWarned = false;
        branchBoxed = 0;
        lastDescendY = Integer.MIN_VALUE;
        lastDiag = "";
        unreachable.clear();
    }

    private void diag(String s) {
        if (!s.equals(lastDiag)) {
            lastDiag = s;
            LOG.info("[companionmod] seek: {}", s);
        }
    }

    @Override
    public SkillResult tick(ServerLevel level, CompanionEntity mob) {
        MineTask t = mob.mineTask();
        long now = level.getGameTime();
        if (t.serial != lastTaskSerial) {
            lastTaskSerial = t.serial;
            resetTransient();
        }
        if (!t.paused && now >= nextProbeAt) {
            nextProbeAt = now + 40;
            DigShaftSkill.probe(level, mob, t, Direction.Plane.HORIZONTAL, vein, st -> matches(t, st), this::diag);
        }
        if (t.paused) taskWasPaused = true;
        else if (taskWasPaused) {
            taskWasPaused = false;
            descendResume = true;
        }

        long idle = now - lastProgress;
        if (idle > 200 && now - lastDiagLog > 200) {
            lastDiagLog = now;
            LOG.warn("[companionmod] mining stall ({}s idle): phase={} ore={} walk={} mode={} breaking={} pending={} pillar={} ground={} marked={}",
                    idle / 20, t.phase, oreTarget, walkTo, walkMode, breaker.target(), pending.size(), pillar.target(), mob.onGround(), unreachable.size());
        }
        if (idle > 160 && idle <= 500 && softRecoverAt != lastProgress) {
            softRecoverAt = lastProgress;
            LOG.warn("[companionmod] soft recovery after {}s idle, state={}", idle / 20, stateName());
            breaker.cancel(level, mob);
            if (approachTarget != null) giveUp(approachTarget);
            pending.clear();
            stepStand = walkTo = null;
            nextScanAt = 0;
            pillar.endPillar();
            bridgeCell = null;
            mob.getNavigation().stop();
            return SkillResult.running();
        }
        if (idle > 500) {
            lastProgress = now;
            LOG.warn("[companionmod] hard re-plan after {}s idle (stuck={}), state={}", idle / 20, stuck, stateName());
            breaker.cancel(level, mob);
            pending.clear();
            stepStand = walkTo = oreTarget = null;
            mob.getNavigation().stop();
            if (++stuck >= 4) {
                t.pause();
                say(level, mob, "I'm stuck (" + stateName() + "). Say 'continue' and I'll try again.", true);
                return SkillResult.fail("stalled");
            }
            t.dirData = Direction.from2DDataValue(t.dirData).getClockWise().get2DDataValue();
            return SkillResult.running();
        }
        if (now - lastUnreachableClear >= 600) {
            lastUnreachableClear = now;
            unreachable.clear();
        }
        if (now - watchAt >= 600) {
            if (watchAt != 0 && !t.paused && t.mined == watchMined
                    && watchPos != null && mob.position().distanceToSqr(watchPos) < 4.0) {
                watchAt = now;
                if (waitingFor != null) {
                    say(level, mob, "I'm waiting for " + waitingFor + " to get out of the way.", false);
                    watchMined = t.mined;
                    watchPos = mob.position();
                } else {
                    t.pause();
                    say(level, mob, "I'm stuck, something's blocking me. Say 'continue' when I'm free.", true);
                    breaker.cancel(level, mob);
                    pending.clear();
                    stepStand = walkTo = oreTarget = null;
                    mob.getNavigation().stop();
                    return SkillResult.fail("blocked");
                }
            }
            watchAt = now;
            watchMined = t.mined;
            watchPos = mob.position();
        }
        if (t.phase != MineTask.Phase.SEARCH && --torchCooldown <= 0) {
            torchCooldown = 60;
            if (level.getMaxLocalRawBrightness(mob.blockPosition()) < 8) {
                boolean placed = mob.placeTorch();
                if (!placed && !torchWarned && !mob.hasTorches()) {
                    torchWarned = true;
                    say(level, mob, "I'm out of torches. It's getting dark down here.", true);
                }
            }
        }
        if (breaker.isActive()) {
            BlockPos breakingPos = breaker.target();
            BlockState st = level.getBlockState(breakingPos);
            BlockBreaker.Result res = breaker.tick(level, mob);
            if (res == BlockBreaker.Result.BROKEN) {
                boolean hit = matches(t, st) && !pillar.containsScaffold(breakingPos);
                nextScanAt = 0;
                lastProgress = now;
                stuck = 0;
                mob.collectNearbyItems();
                if (hit && !t.deep()) replantAfterChop(level, mob, breakingPos, st);
                if (hit) onMined(level, t, breakingPos);
            } else if (res == BlockBreaker.Result.FAILED) {
                unreachable.add(breakingPos);
            }
            return SkillResult.running();
        }

        BlockPos meNow = mob.blockPosition();
        BlockPos buried = !level.getBlockState(meNow).getCollisionShape(level, meNow).isEmpty() ? meNow
                : !level.getBlockState(meNow.above()).getCollisionShape(level, meNow.above()).isEmpty() ? meNow.above() : null;
        if (buried != null && ObstacleSkills.isSafeToBreakForMining(level, buried)) {
            diag("buried: clearing " + buried + " around my own cell");
            walkTo = null;
            mob.getNavigation().stop();
            pending.addFirst(buried);
            return SkillResult.running();
        }
        if (walkTo != null) {
            walk(level, mob, now);
            return SkillResult.running();
        }
        if (!pending.isEmpty()) {
            BlockPos head = pending.peek();
            BlockPos up = head;
            while (level.getBlockState(up.above()).getBlock() instanceof FallingBlock) up = up.above();
            if (up != head) {
                diag("falling cover: mining " + up + " first, or it lands in the " + head + " hole");
                startBreak(level, mob, up);
                return SkillResult.running();
            }
            if (mob.getEyePosition().distanceToSqr(Vec3.atCenterOf(head)) > REACH_SQ + 8) {
                diag("pending: dropping out-of-reach cell " + head);
                pending.poll();
                return SkillResult.running();
            }
            startBreak(level, mob, pending.poll());
            return SkillResult.running();
        }
        if (pillar.hasTarget()) {
            BlockPos target = pillar.target();
            SkillResult pr = pillar.tickMiningPillar(
                    level, mob, !t.deep(), !t.deep(), st -> matches(t, st),
                    pos -> matches(t, level.getBlockState(pos)) && !unreachable.contains(pos),
                    pending,
                    placed -> {
                        lastProgress = now;
                        mob.noteMiningProgress();
                    },
                    this::diag);
            if (pr.failed()) {
                if ("no_scaffold".equals(pr.reason())) {
                    say(level, mob, "I need dirt or cobblestone to climb up there.", true);
                } else if ("too_high".equals(pr.reason())) {
                    say(level, mob, "That's too high to build up to.", true);
                }
                if (target != null && !"target_gone".equals(pr.reason())) giveUp(target);
            }
            return SkillResult.running();
        }
        if (!mob.onGround() && !mob.isInWater()) return SkillResult.running();
        if (stepStand != null) {
            if (bridgeCell != null) {
                BlockPos b = bridgeCell;
                bridgeCell = null;
                if (ObstacleSkills.isPassable(level, b)) {
                    if (!BridgeSkill.placeBridgeCell(level, mob, b, !t.deep(), st -> matches(t, st))) {
                        stepStand = null;
                        return SkillResult.running();
                    }
                    lastProgress = now;
                }
            }
            walkTo = stepStand;
            walkMode = WALK_STAND;
            walkTicks = 0;
            stepStand = null;
            mob.getNavigation().moveTo(walkTo.getX() + 0.5, walkTo.getY(), walkTo.getZ() + 0.5, 1.0);
            return SkillResult.running();
        }
        return decide(level, mob, t);
    }

    private SkillResult decide(ServerLevel level, CompanionEntity mob, MineTask t) {
        if (t.mined >= t.want) {
            if (pillar.cleanupScaffold(level, mob, breaker, c -> inReach(mob, c)) || breaker.isActive()) {
                return SkillResult.running();
            }
            String msg = "That's " + t.mined + " " + CompanionEntity.prettyBlockId(t.blockId) + " for you.";
            t.finish();
            mob.speak(msg);
            resetTransient();
            return SkillResult.success(msg);
        }
        while (!vein.isEmpty() && !matches(t, level.getBlockState(vein.peek()))) vein.poll();
        if (!vein.isEmpty()) {
            approach(level, mob, t, vein.peek());
            return SkillResult.running();
        }

        long now = level.getGameTime();
        if (oreTarget != null && !matches(t, level.getBlockState(oreTarget))) {
            oreTarget = null;
            nextScanAt = 0;
        }
        if (t.phase != MineTask.Phase.DESCEND && oreTarget == null && now >= nextScanAt) {
            nextScanAt = now + 10;
            oreTarget = scan(level, mob, t);
            if (oreTarget != null) wanderTries = 0;
        }
        if (oreTarget != null) {
            approach(level, mob, t, oreTarget);
            return SkillResult.running();
        }

        if (pillar.cleanupScaffold(level, mob, breaker, c -> inReach(mob, c)) || breaker.isActive()) {
            return SkillResult.running();
        }

        int y = mob.blockPosition().getY();
        switch (t.phase) {
            case SEARCH -> {
                if (t.deep() && y > t.ty) {
                    t.phase = MineTask.Phase.DESCEND;
                    say(level, mob, "Nothing on the surface. Heading down to y=" + t.ty + ".", true);
                } else if (t.deep()) {
                    t.phase = MineTask.Phase.BRANCH;
                    caveSearchUntil = now + 1800;
                    nextCaveAt = 0;
                    say(level, mob, "This depth looks right. Checking the caves first.", true);
                } else {
                    if (!searchSurface(level, mob, t)) {
                        return SkillResult.fail("not_found");
                    }
                }
            }
            case DESCEND -> {
                if (y <= t.ty || y <= level.getMinY() + 6) {
                    t.phase = MineTask.Phase.BRANCH;
                    t.leg = 0;
                    t.legLen = 0;
                    lastDescendY = Integer.MIN_VALUE;
                    caveSearchUntil = now + 1800;
                    nextCaveAt = 0;
                    say(level, mob, "This depth looks right. Checking the caves first.", true);
                } else {
                    if (lastDescendY == Integer.MIN_VALUE || y < lastDescendY) {
                        lastDescendY = y;
                        lastDescendDrop = now;
                    }
                    if (now >= nextCaveAt) {
                        nextCaveAt = now + 20;
                        if (caveDetour(level, mob, t)) return SkillResult.running();
                    }
                    boolean trySlope = (now - lastDescendDrop < 40) || descendResume;
                    descendResume = false;
                    if (trySlope && walkDownSlope(level, mob)) {
                        diag("descending by walking (y=" + y + " -> ty=" + t.ty + ")");
                    } else if (!planStep(level, mob, t, Direction.from2DDataValue(t.dirData), -1, true)) {
                        diag("cannot dig down at y=" + y + " dir=" + t.dirData + " stuck=" + stuck);
                        t.dirData = Direction.from2DDataValue(t.dirData).getClockWise().get2DDataValue();
                        if (++stuck >= 4) {
                            t.pause();
                            say(level, mob, "I can't dig down safely here. Move me and say 'continue'.", true);
                            return SkillResult.fail("blocked");
                        }
                    } else {
                        diag("digging stairs down (y=" + y + " -> ty=" + t.ty + ")");
                    }
                }
            }
            case BRANCH -> {
                if (now < caveSearchUntil && caveExplore(level, mob, t, now)) return SkillResult.running();
                branch(level, mob, t);
            }
            case ASCEND -> {
                if (DigShaftSkill.atSurface(level, mob.blockPosition())) {
                    t.finish();
                    mob.speak("I'm up.");
                    resetTransient();
                    return SkillResult.success("Reached surface");
                }
                if (!planStep(level, mob, t, Direction.from2DDataValue(t.dirData), 1, true)) {
                    t.dirData = Direction.from2DDataValue(t.dirData).getClockWise().get2DDataValue();
                    if (++stuck >= 4) {
                        t.pause();
                        say(level, mob, "I can't dig up safely here. Move me and say 'continue'.", true);
                        return SkillResult.fail("blocked");
                    }
                }
            }
        }
        return SkillResult.running();
    }

    private void branch(ServerLevel level, CompanionEntity mob, MineTask t) {
        if (mob.blockPosition().getY() < t.ty) {
            if (planStep(level, mob, t, Direction.from2DDataValue(t.dirData), 1, true)) {
                diag("branch: climbing back to lane y=" + t.ty + " (was y=" + mob.blockPosition().getY() + ")");
                return;
            }
        }
        Direction d = Direction.from2DDataValue(t.dirData);
        int len = (t.leg % 2 == 0) ? LEG_LEN : SIDE_LEN;
        if (t.legLen >= len) {
            t.leg++;
            t.legLen = 0;
            if (t.leg >= MAX_LEGS) {
                t.leg = 0;
                t.legLen = 0;
                t.dirData = d.getOpposite().get2DDataValue();
                return;
            }
            t.dirData = d.getClockWise().get2DDataValue();
            return;
        }
        if (planStep(level, mob, t, d, 0, false)) {
            t.legLen++;
            branchBoxed = 0;
            if (t.legLen % 3 == 0) {
                int queued = DigShaftSkill.digTrays(level, mob, t, pending, vein, st -> matches(t, st));
                if (queued > 0) {
                    diag("branch: digging side trays (" + queued + " new, 3rd block, reach 4) at " + mob.blockPosition());
                }
            }
            return;
        }
        if (planStep(level, mob, t, d.getClockWise(), 0, false)
                || planStep(level, mob, t, d.getCounterClockWise(), 0, false)
                || planStep(level, mob, t, d, -1, false)
                || planStep(level, mob, t, d, 1, false)) {
            t.dirData = d.get2DDataValue();
            t.legLen++;
            branchBoxed = 0;
            return;
        }
        BlockPos ahead = mob.blockPosition().relative(d, 8);
        Path p = mob.getNavigation().createPath(ahead, 2);
        if (p != null && p.canReach()) {
            walkTo = ahead;
            walkMode = WALK_FREE;
            walkTicks = 0;
            mob.getNavigation().moveTo(p, 1.0);
            t.legLen += 4;
            branchBoxed = 0;
            return;
        }
        if (branchBoxed++ < 2) {
            diag("branch: all 4 directions refused at " + mob.blockPosition() + " (rotation " + branchBoxed + ")");
            t.dirData = d.getClockWise().get2DDataValue();
            return;
        }
        branchBoxed = 0;
        t.legLen = len;
    }

    private boolean caveDetour(ServerLevel level, CompanionEntity mob, MineTask t) {
        BlockPos me = mob.blockPosition();
        Direction lane = Direction.from2DDataValue(t.dirData);
        for (int dist = 2; dist <= 8; dist++) {
            for (Direction d : Direction.Plane.HORIZONTAL) {
                BlockPos c = me.relative(d, dist).immutable();
                if ((d == lane || d == lane.getOpposite()) && dist <= 3) continue;
                if (explored.contains(c) || unreachable.contains(c)) continue;
                if (!level.hasChunk(c.getX() >> 4, c.getZ() >> 4)) continue;
                if (!DigShaftSkill.isCaveCell(level, c)) continue;
                Path p = mob.getNavigation().createPath(c, 2);
                if (p != null && p.canReach()) {
                    remember(c);
                    diag("cave found on the way down at " + c + " - exploring before descending");
                    startExplore(mob, c, p);
                    return true;
                }
                diag("cave behind the wall at " + c + " - digging in before descending");
                tunnelToward(level, mob, t, c);
                return true;
            }
        }
        return false;
    }

    private boolean caveExplore(ServerLevel level, CompanionEntity mob, MineTask t, long now) {
        if (walkTo != null || breaker.isActive() || !pending.isEmpty()) return true;
        if (now >= caveSearchUntil) {
            diag("branch: cave search window over - strip mining as the last resort");
            return false;
        }
        if (now < nextCaveAt) return true;
        nextCaveAt = now + 40;
        BlockPos me = mob.blockPosition();
        for (int i = 0; i < 10; i++) {
            double ang = mob.getRandom().nextDouble() * Math.PI * 2;
            double dist = 14 + mob.getRandom().nextDouble() * 30;
            int x = me.getX() + (int) (Math.cos(ang) * dist), z = me.getZ() + (int) (Math.sin(ang) * dist);
            if (!level.hasChunk(x >> 4, z >> 4)) continue;
            BlockPos spot = DigShaftSkill.findCaveSpot(level, new BlockPos(x, t.ty, z));
            if (spot == null || explored.contains(spot)) continue;
            Path p = mob.getNavigation().createPath(spot, 2);
            if (p == null || !p.canReach()) continue;
            remember(spot);
            diag("branch: exploring a cave at " + spot + " before strip mining");
            startExplore(mob, spot, p);
            return true;
        }
        diag("branch: no reachable cave near " + me + " - strip mining");
        return false;
    }

    private boolean searchSurface(ServerLevel level, CompanionEntity mob, MineTask t) {
        long now = level.getGameTime();
        if (now >= nextSightAt) {
            nextSightAt = now + 40;
            BlockPos seen = farSight(level, mob, t);
            if (seen != null) {
                BlockPos me = mob.blockPosition();
                BlockPos foot = PillarSkill.groundBelow(level, seen, st -> matches(t, st)).above();
                double dx = foot.getX() - me.getX(), dz = foot.getZ() - me.getZ();
                double hd = Math.sqrt(dx * dx + dz * dz);
                BlockPos wp = foot;
                if (hd > 24) {
                    int wx = me.getX() + (int) (dx / hd * 24), wz = me.getZ() + (int) (dz / hd * 24);
                    if (level.hasChunk(wx >> 4, wz >> 4)) {
                        wp = new BlockPos(wx, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, wx, wz), wz);
                    }
                }
                Path p = mob.getNavigation().createPath(wp, 2);
                if (p != null && p.canReach()) {
                    startExplore(mob, wp, p);
                    return true;
                }
                unreachable.add(seen.immutable());
            }
        }
        return exploreSomewhereNew(level, mob, t);
    }

    private BlockPos farSight(ServerLevel level, CompanionEntity mob, MineTask t) {
        BlockPos o = mob.blockPosition();
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        BlockPos best = null;
        double bestD = Double.MAX_VALUE, minSq = SIGHT_MIN * SIGHT_MIN;
        for (int x = o.getX() - SIGHT_RADIUS; x <= o.getX() + SIGHT_RADIUS; x++) {
            for (int z = o.getZ() - SIGHT_RADIUS; z <= o.getZ() + SIGHT_RADIUS; z++) {
                double d = (double) (x - o.getX()) * (x - o.getX()) + (double) (z - o.getZ()) * (z - o.getZ());
                if (d < minSq || d >= bestD) continue;
                if (!level.hasChunk(x >> 4, z >> 4)) continue;
                int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
                m.set(x, y, z);
                if (!matches(t, level.getBlockState(m)) || unreachable.contains(m)) continue;
                bestD = d;
                best = m.immutable();
            }
        }
        return best;
    }

    private boolean exploreSomewhereNew(ServerLevel level, CompanionEntity mob, MineTask t) {
        long now = level.getGameTime();
        if (now < nextExploreAt) return true;
        if (wanderTries == 4) unreachable.clear();
        if (++wanderTries > MAX_EXPLORE_LEGS) {
            t.pause();
            say(level, mob, "I can't find any " + CompanionEntity.prettyBlockId(t.blockId) + " around here.", true);
            return false;
        }
        BlockPos me = mob.blockPosition();
        remember(me);

        record Cand(BlockPos pos, double score) {}
        List<Cand> cands = new ArrayList<>();
        for (int i = 0; i < 14; i++) {
            double ang = mob.getRandom().nextDouble() * Math.PI * 2;
            double dist = 20 + mob.getRandom().nextDouble() * 16 + Math.min(wanderTries, 10);
            int x = me.getX() + (int) (Math.cos(ang) * dist), z = me.getZ() + (int) (Math.sin(ang) * dist);
            if (!level.hasChunk(x >> 4, z >> 4)) continue;
            BlockPos dest = new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z);
            if (!level.getFluidState(dest).isEmpty() || !level.getFluidState(dest.below()).isEmpty()) continue;
            double nearest = 48;
            for (BlockPos e : explored) nearest = Math.min(nearest, Math.sqrt(e.distSqr(dest)));
            cands.add(new Cand(dest, nearest + mob.getRandom().nextDouble() * 6));
        }
        cands.sort((a, b) -> Double.compare(b.score(), a.score()));
        for (int i = 0; i < Math.min(4, cands.size()); i++) {
            Path p = mob.getNavigation().createPath(cands.get(i).pos(), 2);
            if (p != null && p.canReach()) {
                startExplore(mob, cands.get(i).pos(), p);
                return true;
            }
        }
        nextExploreAt = now + 20;
        return true;
    }

    private void startExplore(CompanionEntity mob, BlockPos dest, Path p) {
        remember(dest);
        walkTo = dest;
        walkMode = WALK_EXPLORE;
        walkTicks = 0;
        mob.getNavigation().moveTo(p, 1.0);
    }

    private void remember(BlockPos p) {
        explored.addLast(p.immutable());
        while (explored.size() > 24) explored.pollFirst();
    }

    private void approach(ServerLevel level, CompanionEntity mob, MineTask t, BlockPos target) {
        Integer triesN = approachTries.get(target.immutable());
        if (triesN != null && triesN >= 12) {
            diag("approach exhausted after " + triesN + " tries on " + target + ", giving up");
            giveUp(target);
            return;
        }
        approachTarget = target;
        if (inReach(mob, Vec3.atCenterOf(target))) {
            if (lineClear(level, mob, target)) {
                startBreak(level, mob, target);
                return;
            }
            BlockPos blocker = firstBlocker(level, mob, target);
            if (blocker == null) {
                startBreak(level, mob, target);
                return;
            }
            if (approachTries.merge(target.immutable(), 1, Integer::sum) <= 12
                    && ObstacleSkills.isSafeToBreakForMining(level, blocker)) {
                pending.add(blocker);
            } else {
                giveUp(target);
            }
            return;
        }
        BlockPos me = mob.blockPosition();
        boolean climbing = target.getY() - me.getY() >= 2
                && Math.max(Math.abs(target.getX() - me.getX()), Math.abs(target.getZ() - me.getZ())) <= 3;
        if (!climbing && pillar.cleanupScaffold(level, mob, breaker, c -> inReach(mob, c))) return;

        Path p = mob.getNavigation().createPath(target, 1);
        if (p != null && p.canReach()) {
            walkTo = target;
            walkMode = WALK_REACH;
            walkTicks = 0;
            mob.getNavigation().moveTo(p, 1.1);
            return;
        }
        if (tryScaffold(level, mob, t, target)) return;

        double dxT = target.getX() + 0.5 - mob.getX(), dzT = target.getZ() + 0.5 - mob.getZ();
        boolean hugging = dxT * dxT + dzT * dzT <= 2.9;
        if (!hugging) {
            BlockPos base = target.getY() > mob.blockPosition().getY()
                    ? PillarSkill.groundBelow(level, target, st -> matches(t, st)).above()
                    : target;
            BlockPos beside = null;
            Path besidePath = null;
            for (int dy = 0; dy >= -1 && besidePath == null; dy--) {
                for (Direction dir : Direction.Plane.HORIZONTAL) {
                    BlockPos c = base.above(dy).relative(dir);
                    if (level.getBlockState(c.below()).isAir()) continue;
                    if (!ObstacleSkills.isPassable(level, c) || !ObstacleSkills.isPassable(level, c.above())) continue;
                    if (matches(t, level.getBlockState(c))) continue;
                    Path fp = mob.getNavigation().createPath(c, 1);
                    if (fp != null && fp.canReach()) {
                        beside = c.immutable();
                        besidePath = fp;
                        break;
                    }
                }
            }
            if (besidePath != null) {
                walkTo = beside;
                walkMode = WALK_FREE;
                walkTicks = 0;
                approachTries.merge(target.immutable(), 2, Integer::sum);
                mob.getNavigation().moveTo(besidePath, 1.1);
                diag("walking beside target " + target + " -> " + beside);
                return;
            }
        }
        tunnelToward(level, mob, t, target);
    }

    private boolean tryScaffold(ServerLevel level, CompanionEntity mob, MineTask t, BlockPos target) {
        BlockPos me = mob.blockPosition();
        if (target.getY() - me.getY() < 2) return false;
        if (ObstacleSkills.findScaffoldSlot(mob, !t.deep(), st -> matches(t, st)) < 0) {
            say(level, mob, "I can't reach that high. Give me some dirt or cobblestone to climb with.", false);
            diag("scaffold: no climbable blocks in bag for " + target);
            return false;
        }
        int tries = approachTries.merge(target.immutable(), 1, Integer::sum);
        if (tries > 8) {
            diag("scaffold: gave up after " + tries + " tries on " + target);
            return false;
        }
        int h = Math.max(Math.abs(target.getX() - me.getX()), Math.abs(target.getZ() - me.getZ()));
        if (h <= 2) {
            return pillar.prepareApproach(target, true);
        }
        BlockPos foot = PillarSkill.groundBelow(level, target, st -> matches(t, st)).above();
        Path p = mob.getNavigation().createPath(foot, 2);
        if (p == null || !p.canReach()) return false;
        walkTo = foot;
        walkMode = WALK_FREE;
        walkTicks = 0;
        mob.getNavigation().moveTo(p, 1.0);
        return true;
    }

    private void giveUp(BlockPos target) {
        diag("approach: giving up on " + target);
        unreachable.add(target.immutable());
        vein.remove(target);
        if (target.equals(oreTarget)) oreTarget = null;
        pillar.onGiveUp(target);
        pending.clear();
        stepStand = null;
    }

    private BlockPos firstBlocker(ServerLevel level, CompanionEntity mob, BlockPos target) {
        Vec3 eye = mob.getEyePosition(), goal = Vec3.atCenterOf(target), delta = goal.subtract(eye);
        for (int k = 1; k <= 8; k++) {
            BlockPos bp = BlockPos.containing(eye.add(delta.scale(k / 9.0)));
            if (bp.equals(target)) break;
            if (!level.getBlockState(bp).getCollisionShape(level, bp).isEmpty()) return bp.immutable();
        }
        return null;
    }

    private boolean walkDownSlope(ServerLevel level, CompanionEntity mob) {
        Path p = DigShaftSkill.walkDownSlopePath(level, mob);
        if (p == null) return false;
        walkTo = p.getTarget();
        walkMode = WALK_FREE;
        walkTicks = 0;
        mob.getNavigation().moveTo(p, 1.0);
        lastProgress = level.getGameTime();
        return true;
    }

    private void tunnelToward(ServerLevel level, CompanionEntity mob, MineTask t, BlockPos target) {
        BlockPos me = mob.blockPosition();
        int dx = target.getX() - me.getX(), dy = target.getY() - me.getY(), dz = target.getZ() - me.getZ();
        if (!t.deep() && dy >= 2) {
            if (!tryScaffold(level, mob, t, target)) giveUp(target);
            return;
        }
        Direction d;
        if (dx == 0 && dz == 0) d = Direction.from2DDataValue(t.dirData);
        else if (Math.abs(dx) >= Math.abs(dz)) d = dx > 0 ? Direction.EAST : Direction.WEST;
        else d = dz > 0 ? Direction.SOUTH : Direction.NORTH;
        int dyStep = dy < -1 ? -1 : dy > 1 ? 1 : 0;
        if (!planStep(level, mob, t, d, dyStep, true)) {
            if (tryScaffold(level, mob, t, target)) return;
            giveUp(target);
        }
    }

    private boolean planStep(ServerLevel level, CompanionEntity mob, MineTask t, Direction first, int dyStep, boolean allowTurn) {
        boolean hasScaffold = ObstacleSkills.findScaffoldSlot(mob, !t.deep(), st -> matches(t, st)) >= 0;
        DigShaftSkill.StepPlan plan = DigShaftSkill.planStep(
                level, mob, t.deep(), t.phase, first, dyStep, allowTurn, bridgeRun, hasScaffold);
        if (plan == null) return false;
        pending.addAll(plan.toClear());
        bridgeCell = plan.bridgeCell();
        bridgeRun = plan.bridgeCell() != null ? bridgeRun + 1 : 0;
        stepStand = plan.stand();
        t.dirData = plan.dirData();
        return true;
    }

    private static String lvlName(Block b) {
        String s = b.toString();
        int i = s.indexOf(':');
        return i < 0 ? s : s.substring(i + 1);
    }

    private String corridorBlocker(ServerLevel level, CompanionEntity mob, BlockPos w) {
        double dx = w.getX() + 0.5 - mob.getX(), dz = w.getZ() + 0.5 - mob.getZ();
        var box = mob.getBoundingBox().expandTowards(dx, 0, dz).inflate(0.2);
        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, box, o -> o != mob && o.getBbWidth() > 0.35)) {
            return e.getName().getString();
        }
        return null;
    }

    private void startBreak(ServerLevel level, CompanionEntity mob, BlockPos pos) {
        BlockState st = level.getBlockState(pos);
        if (st.isAir()) return;
        if (!CompanionProtection.canModify(level, mob, pos)) {
            unreachable.add(pos);
            oreTarget = null;
            pending.clear();
            stepStand = null;
            say(level, mob, "I'm not allowed to break blocks here.", false);
            return;
        }
        if (!breaker.start(level, mob, pos)) {
            unreachable.add(pos);
            oreTarget = null;
            pending.clear();
            stepStand = null;
        }
    }

    private void onMined(ServerLevel level, MineTask t, BlockPos pos) {
        t.mined++;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    BlockPos n = pos.offset(dx, dy, dz);
                    if (vein.size() < 24 && !vein.contains(n) && matches(t, level.getBlockState(n))) vein.add(n);
                }
            }
        }
        for (Direction axis : Direction.values()) {
            BlockPos behind = pos.relative(axis, 2);
            if (vein.size() < 24 && !vein.contains(behind) && matches(t, level.getBlockState(behind))) vein.add(behind);
        }
    }

    private void walk(ServerLevel level, CompanionEntity mob, long now) {
        walkTicks++;
        if (walkTicks == 1) {
            walkRetries = 0;
            waitingFor = null;
            walkBestD = Double.MAX_VALUE;
            walkBestTick = now;
        }
        double dNow = mob.position().distanceToSqr(Vec3.atCenterOf(walkTo));
        if (dNow < walkBestD - 0.4) {
            walkBestD = dNow;
            walkBestTick = now;
            lastProgress = now;
            stuck = 0;
            mob.noteMiningProgress();
        }
        BlockPos w = walkTo;
        boolean arrived = switch (walkMode) {
            case WALK_REACH -> inReach(mob, Vec3.atCenterOf(w));
            case WALK_FREE, WALK_EXPLORE -> mob.distanceToSqr(Vec3.atCenterOf(w)) < 4.0;
            default -> Math.abs(mob.getX() - (w.getX() + 0.5)) < 0.45
                    && Math.abs(mob.getZ() - (w.getZ() + 0.5)) < 0.45
                    && Math.abs(mob.getY() - w.getY()) < 0.5;
        };
        if (arrived) {
            walkTo = null;
            nextScanAt = 0;
            lastProgress = now;
            mob.getNavigation().stop();
            return;
        }
        PathNavigation nav = mob.getNavigation();
        if (walkTicks > 60 && walkTicks % 40 == 0 && now - walkBestTick > 100) {
            diag("STUCK walking mode=" + walkMode + " retries=" + walkRetries + " navDone=" + nav.isDone()
                    + " ground=" + mob.onGround() + " dy=" + (w.getY() - mob.getY())
                    + " bestD=" + Math.sqrt(walkBestD)
                    + " target=" + w + " at=" + mob.blockPosition());
        }
        if (walkMode == WALK_EXPLORE) {
            if (walkTicks % 10 == 0) {
                BlockPos found = scan(level, mob, mob.mineTask());
                if (found != null) {
                    oreTarget = found;
                    wanderTries = 0;
                    walkTo = null;
                    nav.stop();
                    lastProgress = now;
                    return;
                }
            }
            if ((walkTicks > 10 && nav.isDone()) || walkTicks > 400) {
                walkTo = null;
                nextScanAt = 0;
            }
            return;
        }
        if (walkMode == WALK_STAND) {
            double sdx = w.getX() + 0.5 - mob.getX(), sdz = w.getZ() + 0.5 - mob.getZ();
            double sdy = w.getY() - mob.getY();
            boolean adjacent = Math.abs(sdx) <= 1.6 && Math.abs(sdz) <= 1.6;
            double hNow = Math.hypot(sdx, sdz);
            if (walkTicks <= 1 || hNow < bestH - 0.02) {
                bestH = hNow;
                standStall = 0;
            } else {
                standStall++;
            }
            double wcx = w.getX() + 0.5, wcz = w.getZ() + 0.5;
            if (sdy < -0.3 && hNow < 0.9) {
                double ox = mob.getX() - wcx, oz = mob.getZ() - wcz;
                double ol = Math.sqrt(ox * ox + oz * oz);
                if (ol > 0.05) {
                    ox /= ol;
                    oz /= ol;
                    wcx -= ox * 0.6;
                    wcz -= oz * 0.6;
                }
            }
            mob.getMoveControl().setWantedPosition(wcx, w.getY(), wcz, 1.15);
            if (adjacent && standStall == 6) {
                BlockPos meP = mob.blockPosition();
                var p = mob.getNavigation().createPath(wcx, w.getY(), wcz, 0);
                diag("stand: pathfinder refuses the step, direct walk onto " + w
                        + String.format(" | mob=(%.2f,%.2f,%.2f) hDist=%.2f sdy=%.2f onGround=%s path=%s navDone=%s mode=%s ownerD=%.1f",
                                mob.getX(), mob.getY(), mob.getZ(), hNow, sdy, mob.onGround(),
                                p == null ? "null" : "reach=" + p.canReach(), mob.getNavigation().isDone(),
                                mob.moveMode(), mob.getOwner() == null ? -1 : Math.sqrt(mob.distanceToSqr(mob.getOwner())))
                        + " | target floor=" + lvlName(level.getBlockState(w.below()).getBlock())
                        + " cell=" + ObstacleSkills.isPassable(level, w) + " head=" + ObstacleSkills.isPassable(level, w.above())
                        + " | me floor=" + lvlName(level.getBlockState(meP.below()).getBlock())
                        + " cell=" + ObstacleSkills.isPassable(level, meP) + " head=" + ObstacleSkills.isPassable(level, meP.above())
                        + "/" + ObstacleSkills.isPassable(level, meP.above(2)) + "/" + ObstacleSkills.isPassable(level, meP.above(3))
                        + " | blockedBy=" + corridorBlocker(level, mob, w));
            }
            if (adjacent && standStall > 5) {
                if (sdy > 0.3 && sdy <= 1.6 && mob.onGround()
                        && ObstacleSkills.isPassable(level, mob.blockPosition().above(2))
                        && ObstacleSkills.isPassable(level, mob.blockPosition().above(3))) {
                    mob.getJumpControl().jump();
                }
                if (standStall > 60) {
                    String blocker = corridorBlocker(level, mob, w);
                    if (blocker == null) {
                        diag("stand: giving up the step onto " + w + " after " + standStall + " stall ticks");
                        failWalk(mob);
                    } else {
                        waitingFor = blocker;
                        if (standStall == 100 || standStall % 400 == 0) {
                            diag("stand: waiting for '" + blocker + "' to move out of the corridor to " + w);
                        }
                    }
                }
            }
            if (nav.isDone() && walkTicks % 20 == 0) nav.moveTo(wcx, w.getY(), wcz, 1.15);
            if (walkTicks > 240) {
                if (waitingFor != null) {
                    walkTicks = 200;
                    if (now - lastWaitLog >= 400) {
                        lastWaitLog = now;
                        diag("stand: still waiting for '" + waitingFor + "' to move aside");
                    }
                } else {
                    failWalk(mob);
                    stuck++;
                    if (stuck >= 4) {
                        mob.mineTask().pause();
                        say(level, mob, "I can't get through here. Move me and say 'continue'.", true);
                    }
                }
            }
            return;
        }
        if (walkTicks % 10 == 1 && nav.isDone() && mob.onGround()) {
            if (++walkRetries > 4) {
                failWalk(mob);
                return;
            }
            if (walkRetries == 1 && ObstacleSkills.isPassable(level, mob.blockPosition().above(2))
                    && ObstacleSkills.isPassable(level, mob.blockPosition().above(3))) {
                double dx = w.getX() + 0.5 - mob.getX(), dz = w.getZ() + 0.5 - mob.getZ();
                double dy = w.getY() - mob.getY();
                if (dx * dx + dz * dz < 3.0 && dy > 0.3 && dy <= 1.6) {
                    diag("ledge hop toward " + w + " (dy=" + String.format(java.util.Locale.ROOT, "%.2f", dy) + ")");
                    mob.getJumpControl().jump();
                }
            }
            nav.moveTo(w.getX() + 0.5, w.getY(), w.getZ() + 0.5, walkMode == WALK_FREE ? 1.0 : 1.1);
        }
        if (walkTicks > 160) failWalk(mob);
    }

    private void failWalk(CompanionEntity mob) {
        LOG.warn("[companionmod] walk failed after {}t: mode={} target={} at={} ground={}",
                walkTicks, walkMode, walkTo, mob.blockPosition(), mob.onGround());
        if (walkMode == WALK_REACH && approachTarget != null) giveUp(approachTarget);
        walkTo = null;
        nextScanAt = 0;
    }

    private boolean inReach(CompanionEntity mob, Vec3 c) {
        return mob.getEyePosition().distanceToSqr(c) <= REACH_SQ;
    }

    private boolean inReach(Vec3 c) {
        return true; // Unused directly; 2-arg overload is always used.
    }

    private void replantAfterChop(ServerLevel level, CompanionEntity mob, BlockPos pos, BlockState chopped) {
        if (!chopped.is(BlockTags.LOGS) || !level.getBlockState(pos.below()).is(BlockTags.DIRT)) return;
        if (!level.getBlockState(pos).isAir()) return;
        String path = BuiltInRegistries.BLOCK.getKey(chopped.getBlock()).getPath();
        int cut = path.indexOf("_log");
        if (cut <= 0) cut = path.indexOf("_wood");
        if (cut <= 0) return;
        String wood = path.substring(0, cut);
        String saplingId = wood.equals("mangrove") ? "mangrove_propagule" : wood + "_sapling";
        for (int i = 0; i < CompanionEntity.INV_SIZE; i++) {
            ItemStack s = mob.storage().getItem(i);
            if (s.isEmpty() || !(s.getItem() instanceof BlockItem bi)) continue;
            if (!BuiltInRegistries.ITEM.getKey(s.getItem()).getPath().equals(saplingId)) continue;
            BlockState sap = bi.getBlock().defaultBlockState();
            if (!sap.canSurvive(level, pos) || !CompanionProtection.canModify(level, mob, pos)) return;
            PlayerActor.placeBlockFromSlot(level, mob, i, pos);
            return;
        }
    }

    private BlockPos scan(ServerLevel level, CompanionEntity mob, MineTask t) {
        int r = t.phase == MineTask.Phase.SEARCH ? 22 : 14;
        int down = Math.min(r, 12), up = Math.min(r, 8);
        BlockPos o = mob.blockPosition();
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        for (int x = o.getX() - r; x <= o.getX() + r; x++) {
            for (int z = o.getZ() - r; z <= o.getZ() + r; z++) {
                if (!level.hasChunk(x >> 4, z >> 4)) continue;
                for (int y = o.getY() - down; y <= o.getY() + up; y++) {
                    m.set(x, y, z);
                    if (!matches(t, level.getBlockState(m)) || unreachable.contains(m)) continue;
                    double d = mob.distanceToSqr(x + 0.5, y + 0.5, z + 0.5);
                    boolean exp = exposed(level, m);
                    if (d > 9.0 && !exp) continue;
                    double score = d + Math.max(0, y - (o.getY() + 2)) * 6.0 - (exp ? Math.min(12.0, d) : 0);
                    if (score >= bestD) continue;
                    bestD = score;
                    best = m.immutable();
                }
            }
        }
        return best;
    }

    private boolean exposed(ServerLevel level, BlockPos p) {
        for (Direction d : Direction.values()) {
            BlockPos n = p.relative(d);
            if (level.getBlockState(n).getCollisionShape(level, n).isEmpty()) return true;
        }
        return false;
    }

    private boolean lineClear(ServerLevel level, CompanionEntity mob, BlockPos target) {
        Vec3 eye = mob.getEyePosition(), goal = Vec3.atCenterOf(target), delta = goal.subtract(eye);
        for (int k = 1; k <= 8; k++) {
            BlockPos bp = BlockPos.containing(eye.add(delta.scale(k / 9.0)));
            if (bp.equals(target)) break;
            if (!level.getBlockState(bp).getCollisionShape(level, bp).isEmpty()) return false;
        }
        return true;
    }

    private static boolean matches(MineTask t, BlockState state) {
        if (state.isAir()) return false;
        if (!t.blockId.equals(matchCacheId)) {
            MATCH_CACHE.clear();
            matchCacheId = t.blockId;
        }
        return MATCH_CACHE.computeIfAbsent(state.getBlock(), b -> matchesSlow(t.blockId, b));
    }

    private static boolean matchesSlow(String bid, Block block) {
        String path = BuiltInRegistries.BLOCK.getKey(block).getPath();
        if (path.equals(bid)) return true;
        if (bid.endsWith("_ore") && path.endsWith(bid)) return true;
        return switch (bid) {
            case "log", "wood" -> path.endsWith("_log") || path.endsWith("_wood");
            case "planks", "plank" -> path.endsWith("_planks");
            case "leaves" -> path.endsWith("_leaves");
            case "wool" -> path.endsWith("_wool");
            default -> false;
        };
    }

    private void say(ServerLevel level, CompanionEntity mob, String msg, boolean force) {
        long now = level.getGameTime();
        if (force || now - lastSpeak > 100) {
            mob.speak(msg);
            lastSpeak = now;
        }
    }
}
