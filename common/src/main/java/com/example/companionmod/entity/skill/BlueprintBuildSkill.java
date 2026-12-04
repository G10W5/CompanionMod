package com.example.companionmod.entity.skill;

import com.example.companionmod.build.Blk;
import com.example.companionmod.build.BlkState;
import com.example.companionmod.build.BuildRunner;
import com.example.companionmod.entity.BlueprintSupply;
import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.CompanionProtection;
import com.example.companionmod.entity.actor.PlayerActor;
import com.example.companionmod.entity.task.BuildJob;
import com.example.companionmod.world.BuildSources;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Executes active schematic {@link BuildJob} builds via {@link BuildRunner} and {@link PlayerActor}. */
public class BlueprintBuildSkill implements CompanionSkill {
    private static final int PLACE_PER_TICK = 3, SCAN_PER_TICK = 400;
    private static final double REACH = PlayerActor.BLOCK_REACH;
    private static final int MAX_STALLS = 6, REPOSITION_TICKS = 80;

    private final CompanionEntity mob;
    private final BlueprintSupply supply;
    private final McEnv env = new McEnv();
    private ServerLevel level;

    private BuildRunner.Status waiting;
    private int waitTicks, speakCooldown;
    private long lastTarget = Long.MIN_VALUE;
    private int moveTicks;
    private BlockPos standTarget;
    private int repositionTicks;
    private int stallAttempts, seenPlaced = -1;

    public BlueprintBuildSkill(CompanionEntity mob) {
        this.mob = mob;
        this.supply = new BlueprintSupply(mob);
    }

    @Override
    public String name() {
        return "blueprint_build";
    }

    @Override
    public String statusLabel() {
        BuildJob job = mob.blueprint();
        return job.exists() ? job.describe() : "Building";
    }

    @Override
    public void start(ServerLevel level, CompanionEntity mob) {
        this.level = level;
        waiting = null;
        waitTicks = 0;
        standTarget = null;
        lastTarget = Long.MIN_VALUE;
        repositionTicks = 0;
        stallAttempts = 0;
        seenPlaced = -1;
    }

    @Override
    public void stop(ServerLevel level, CompanionEntity mob) {
        mob.getNavigation().stop();
    }

    @Override
    public SkillResult tick(ServerLevel level, CompanionEntity mob) {
        this.level = level;
        BuildJob job = mob.blueprint();
        if (!job.exists()) return SkillResult.fail("no_blueprint");

        if (job.runner == null) {
            if (!BuildSources.prepare(job)) {
                mob.speak(job.error.isBlank() ? "I cannot read that design." : job.error);
                job.cancel();
                return SkillResult.fail("bad_blueprint");
            }
            supply.setCenter(job.center());
            job.runner = new BuildRunner(job.list, job.cx, job.cy, job.cz, env);
            job.runner.placed = job.placedTotal;
        }
        supply.beginTick(level);
        BuildRunner r = job.runner;

        if (repositionTicks > 0) {
            if (--repositionTicks == 40 && lastTarget != Long.MIN_VALUE) {
                BlockPos t = BlockPos.of(lastTarget);
                mob.getNavigation().moveTo(t.getX() + 0.5, t.getY(), t.getZ() + 0.5, 1.25);
            }
            if (repositionTicks > 0) return SkillResult.running();
            r.resume();
        }

        if (waiting != null) {
            if (--waitTicks > 0) return SkillResult.running();
            if (waiting == BuildRunner.Status.WAITING_MATERIALS) {
                if (!suppliesArrived(r)) {
                    waitTicks = 40;
                    announceMissing(r);
                    return SkillResult.running();
                }
            }
            waiting = null;
            r.resume();
        }

        BuildRunner.Status st = r.tick(PLACE_PER_TICK, SCAN_PER_TICK);
        job.placedTotal = r.placed;
        return switch (st) {
            case WORKING -> SkillResult.running();
            case WAITING_MATERIALS -> {
                waiting = st;
                waitTicks = 40;
                mob.getNavigation().stop();
                speakCooldown = 0;
                announceMissing(r);
                yield SkillResult.running();
            }
            case WAITING_ENTITY -> {
                waiting = st;
                waitTicks = 20;
                mob.getNavigation().stop();
                yield SkillResult.running();
            }
            case STALLED -> onStall(job, r);
            case DONE -> {
                finish(job, r);
                yield SkillResult.success("Build finished");
            }
        };
    }

    private SkillResult onStall(BuildJob job, BuildRunner r) {
        if (r.placed != seenPlaced) {
            seenPlaced = r.placed;
            stallAttempts = 0;
        }
        stallAttempts++;
        mob.getNavigation().stop();
        if (stallAttempts > MAX_STALLS) {
            job.pause();
            mob.speak("I can't make progress on this build. I'll wait here.");
            if (mob.getOwner() instanceof ServerPlayer sp) {
                sp.sendSystemMessage(Component.literal("[Companion] Build paused at " + r.percent() + "% - "
                        + stallWhy(r) + ". Say 'continue' (or /cbuild resume) to try again."));
            }
            return SkillResult.fail("stalled");
        }
        mob.speak(stallSpeak(r));
        reposition();
        repositionTicks = REPOSITION_TICKS;
        return SkillResult.running();
    }

    private void reposition() {
        BlockPos target = lastTarget == Long.MIN_VALUE ? mob.blockPosition() : BlockPos.of(lastTarget);
        double dx = mob.getX() - (target.getX() + 0.5);
        double dz = mob.getZ() - (target.getZ() + 0.5);
        double len = Math.max(0.001, Math.sqrt(dx * dx + dz * dz));
        BlockPos away = mob.blockPosition().offset((int) Math.round(4.0 * dx / len), 0, (int) Math.round(4.0 * dz / len));
        mob.getNavigation().moveTo(away.getX() + 0.5, away.getY(), away.getZ() + 0.5, 1.25);
    }

    private static String stallSpeak(BuildRunner r) {
        if (r.entityStalled) return "Something is standing in the way and won't move. Let me try again.";
        if (r.reachStall > 0) return "I can't quite reach " + n(r.reachStall) + ". Trying another angle.";
        if (r.blockedStall > 0) return "Something I can't move is blocking " + n(r.blockedStall) + ".";
        if (r.protStall > 0) return n(r.protStall) + " are protected - I can't build there.";
        return "I'm stuck on this build. Trying another way.";
    }

    private static String stallWhy(BuildRunner r) {
        StringBuilder sb = new StringBuilder();
        if (r.entityStalled) append(sb, "a creature won't move");
        if (r.reachStall > 0) append(sb, "I can't reach " + n(r.reachStall));
        if (r.blockedStall > 0) append(sb, n(r.blockedStall) + " blocked by un-replaceable blocks");
        if (r.protStall > 0) append(sb, n(r.protStall) + " protected");
        return sb.length() == 0 ? "no progress" : sb.toString();
    }

    private static void append(StringBuilder sb, String part) {
        if (sb.length() > 0) sb.append(", ");
        sb.append(part);
    }

    private static String n(int count) {
        return count + " spot" + (count == 1 ? "" : "s");
    }

    private boolean suppliesArrived(BuildRunner r) {
        for (String id : r.missing().keySet()) if (supply.have(id) > 0) return true;
        return false;
    }

    private void announceMissing(BuildRunner r) {
        if (--speakCooldown > 0) return;
        speakCooldown = 15;
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (Map.Entry<String, Integer> e : r.missing().entrySet()) {
            if (n++ == 3) {
                sb.append(", and more");
                break;
            }
            sb.append(n > 1 ? ", " : "").append(e.getValue()).append(' ').append(pretty(e.getKey()));
        }
        mob.speak("I need " + sb + " to finish. Put them in my bag or a chest nearby.");
    }

    private void finish(BuildJob job, BuildRunner r) {
        String text = "Build finished! Placed " + r.placed + " blocks."
                + (r.skipped > 0 ? " " + r.skipped + " cells could not be filled (unknown blocks in the design)." : "")
                + (r.blocked > 0 ? " " + r.blocked + " spots are protected." : "");
        mob.speak("Build finished!");
        if (mob.getOwner() instanceof ServerPlayer sp) sp.sendSystemMessage(Component.literal("[Companion] " + text));
        job.cancel();
    }

    private static String pretty(String id) {
        return id.substring(id.indexOf(':') + 1).replace('_', ' ');
    }

    private final class McEnv implements BuildRunner.Env {
        private BlockState state(Blk b) {
            BuildJob job = mob.blueprint();
            BlockState s = job.states.get(b);
            if (s == null && !job.states.containsKey(b)) {
                s = BlkState.toState(b);
                job.states.put(b, s);
            }
            return s;
        }

        @Override
        public BuildRunner.Inspect inspect(int x, int y, int z, Blk want) {
            BlockPos pos = new BlockPos(x, y, z);
            if (!level.hasChunkAt(pos)) return BuildRunner.Inspect.UNLOADED;
            BlockState ws = state(want);
            if (ws == null) return BuildRunner.Inspect.UNKNOWN_BLOCK;
            BlockState there = level.getBlockState(pos);
            if (there.getBlock() == ws.getBlock()) return BuildRunner.Inspect.ALREADY;
            if (!overwritable(level, pos, there)) return BuildRunner.Inspect.OCCUPIED;
            if (!CompanionProtection.canModify(level, mob, pos)) return BuildRunner.Inspect.PROTECTED;
            List<LivingEntity> inside = level.getEntitiesOfClass(LivingEntity.class, new AABB(pos));
            if (!inside.isEmpty()) {
                if (inside.contains(mob)) {
                    if (canPillarJump(pos, ws)) return BuildRunner.Inspect.FREE;
                    relocate(pos);
                }
                return BuildRunner.Inspect.ENTITY;
            }
            return BuildRunner.Inspect.FREE;
        }

        @Override
        public boolean creative() {
            return mob.getOwner() instanceof Player p && p.isCreative();
        }

        @Override public String itemId(Blk b) { return BlkState.itemId(b); }
        @Override public int have(String itemId) { return supply.have(itemId); }
        @Override public void take(String itemId, int count) { supply.take(itemId, count); }

        @Override
        public BuildRunner.Reach reach(int x, int y, int z) {
            BlockPos pos = new BlockPos(x, y, z);
            long key = pos.asLong();
            if (key != lastTarget) {
                lastTarget = key;
                moveTicks = 0;
                standTarget = null;
            }
            if (mob.distanceToSqr(x + 0.5, y + 0.5, z + 0.5) <= REACH * REACH) return BuildRunner.Reach.IN_REACH;
            if (++moveTicks > 300) return BuildRunner.Reach.GAVE_UP;
            if (standTarget == null) standTarget = findStand(pos);
            if (standTarget == null) {
                mob.getNavigation().moveTo(x + 0.5, y, z + 0.5, 1.15);
                return BuildRunner.Reach.MOVING;
            }
            boolean far = Math.abs(standTarget.getY() - mob.getY()) > 2.0
                    || mob.distanceToSqr(Vec3.atCenterOf(standTarget)) > 16 * 16;
            if (far || moveTicks > 80) hopTo(standTarget);
            else mob.getNavigation().moveTo(standTarget.getX() + 0.5, standTarget.getY(), standTarget.getZ() + 0.5, 1.2);
            return BuildRunner.Reach.MOVING;
        }

        @Override
        public void place(int x, int y, int z, Blk want) {
            BlockState ws = state(want);
            if (ws == null) return;
            BlockPos pos = new BlockPos(x, y, z);
            boolean steppedOn = pos.equals(mob.blockPosition());
            if (PlayerActor.placeBlueprintState(level, mob, pos, ws, creative()) && steppedOn) {
                hopTo(pos.above());
            }
        }
    }

    private static boolean overwritable(ServerLevel level, BlockPos pos, BlockState s) {
        if (s.isAir() || s.canBeReplaced()) return true;
        if (s.is(BlockTags.DIRT) || s.is(BlockTags.SAND) || s.is(BlockTags.BASE_STONE_OVERWORLD)
                || s.is(BlockTags.LEAVES) || s.is(BlockTags.LOGS)) return true;
        if (!s.getFluidState().isEmpty()) return false;
        if (s.hasBlockEntity()) return false;
        return s.getCollisionShape(level, pos).isEmpty();
    }

    private void hopTo(BlockPos p) {
        if (!passable(p) || !passable(p.above())) {
            mob.getNavigation().moveTo(p.getX() + 0.5, p.getY(), p.getZ() + 0.5, 1.2);
            return;
        }
        mob.getNavigation().stop();
        mob.setPos(p.getX() + 0.5, p.getY(), p.getZ() + 0.5);
        mob.setDeltaMovement(Vec3.ZERO);
    }

    private void relocate(BlockPos around) {
        BlockPos s = findStand(around, mob.blockPosition());
        if (s != null) hopTo(s);
    }

    private boolean canPillarJump(BlockPos pos, BlockState wanted) {
        if (!pos.equals(mob.blockPosition())) return false;
        BlockPos below = pos.below();
        if (passable(below) || !level.getFluidState(below).isEmpty()) return false;
        if (wanted.getCollisionShape(level, pos).max(Direction.Axis.Y) < 0.9) return false;
        return passable(pos.above()) && passable(pos.above(2));
    }

    private BlockPos findStand(BlockPos target) {
        return findStand(target, null);
    }

    private BlockPos findStand(BlockPos target, BlockPos exclude) {
        BlockPos strict = findStand(target, true, exclude);
        return strict != null ? strict : findStand(target, false, exclude);
    }

    private BlockPos findStand(BlockPos target, boolean strict, BlockPos exclude) {
        Set<Long> cells = mob.blueprint().cells;
        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -3; dx <= 3; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    BlockPos c = target.offset(dx, dy, dz);
                    if (c.equals(target)) continue;
                    if (exclude != null && (c.equals(exclude) || c.equals(exclude.above()))) continue;
                    if (strict && (cells.contains(c.asLong()) || cells.contains(c.above().asLong()))) continue;
                    if (!passable(c) || !passable(c.above())) continue;
                    BlockPos below = c.below();
                    if (passable(below) || !level.getFluidState(below).isEmpty()) continue;
                    double score = c.distSqr(target) + 0.05 * c.distSqr(mob.blockPosition())
                            + (cells.contains(c.asLong()) ? 4.0 : 0.0);
                    if (score < bestScore) {
                        bestScore = score;
                        best = c.immutable();
                    }
                }
            }
        }
        return best;
    }

    private boolean passable(BlockPos p) {
        return level.getBlockState(p).getCollisionShape(level, p).isEmpty() && level.getFluidState(p).isEmpty();
    }
}
