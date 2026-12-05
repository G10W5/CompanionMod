package com.example.companionmod.entity.skill;

import com.example.companionmod.compat.McCompat;
import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.CompanionProtection;
import com.example.companionmod.entity.actor.PlayerActor;
import com.example.companionmod.entity.movement.MovementRules;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.Map;

/** Harvests mature crops near the companion's anchor, picks up drops, and replants from inventory. */
public class FarmSkill implements CompanionSkill {
    private static final int RADIUS = 14;
    private static final Map<Block, Item> SEEDS = Map.of(
            Blocks.WHEAT, Items.WHEAT_SEEDS,
            Blocks.CARROTS, Items.CARROT,
            Blocks.POTATOES, Items.POTATO,
            Blocks.BEETROOTS, Items.BEETROOT_SEEDS,
            Blocks.NETHER_WART, Items.NETHER_WART);

    private final boolean jobMode;
    private final int maxHarvests;
    private final int radius;
    private final boolean leashed;
    private BlockPos target;
    private int scanCooldown, speakCooldown, harvested, walkTicks;
    private boolean reportedDone;

    public FarmSkill() {
        this(true, Integer.MAX_VALUE);
    }

    public FarmSkill(int maxHarvests) {
        this(false, Math.max(1, maxHarvests));
    }

    private FarmSkill(boolean jobMode, int maxHarvests) {
        this(jobMode, maxHarvests, RADIUS, false);
    }

    private FarmSkill(boolean jobMode, int maxHarvests, int radius, boolean leashed) {
        this.jobMode = jobMode;
        this.maxHarvests = maxHarvests;
        this.radius = Math.max(1, radius);
        this.leashed = leashed;
    }

    /** Idle-life chore: harvest + replant up to {@code maxHarvests} ripe crops within {@code radius} of the stay anchor. */
    public static FarmSkill idle(int radius, int maxHarvests) {
        return new FarmSkill(false, Math.max(1, maxHarvests), radius, true);
    }

    @Override
    public String name() {
        return "farm";
    }

    @Override
    public String statusLabel() {
        return "Farming";
    }

    @Override
    public void start(ServerLevel level, CompanionEntity mob) {
        scanCooldown = 0;
        speakCooldown = 0;
        harvested = 0;
        walkTicks = 0;
        reportedDone = false;
        target = null;
    }

    @Override
    public void stop(ServerLevel level, CompanionEntity mob) {
        mob.getNavigation().stop();
        if (jobMode && !reportedDone && mob.farmUntil() <= level.getGameTime()) {
            reportedDone = true;
            mob.speak("Done farming.");
        }
    }

    @Override
    public SkillResult tick(ServerLevel level, CompanionEntity mob) {
        if (target == null || !mature(level, target)) {
            if (--scanCooldown > 0) return SkillResult.running();
            scanCooldown = 20;
            target = findCrop(level, mob);
            if (target == null) {
                if (!jobMode) {
                    return harvested > 0
                            ? SkillResult.success("Harvested " + harvested + " crops")
                            : SkillResult.fail("no_crops");
                }
                if (--speakCooldown <= 0) {
                    speakCooldown = 100;
                    mob.speak("No ripe crops around here.");
                }
                return SkillResult.running();
            }
        }
        if (mob.distanceToSqr(Vec3.atCenterOf(target)) > PlayerActor.BLOCK_REACH_SQ) {
            mob.getNavigation().moveTo(target.getX() + 0.5, target.getY(), target.getZ() + 0.5, 1.1);
            if (leashed && ++walkTicks > 200) {
                return harvested > 0
                        ? SkillResult.success("Harvested " + harvested + " crops")
                        : SkillResult.fail("unreachable");
            }
            return SkillResult.running();
        }
        walkTicks = 0;
        mob.getNavigation().stop();
        mob.companionLook().lookAt(MovementRules.LookPriority.ACTION, target, 8);
        BlockState state = level.getBlockState(target);
        BlockPos pos = target;
        target = null;
        if (!(state.getBlock() instanceof CropBlock)) return SkillResult.running();
        if (!CompanionProtection.canModify(level, mob, pos)) return SkillResult.running();
        if (!PlayerActor.destroyBlock(level, mob, pos)) return SkillResult.running();
        McCompat.swing(mob, InteractionHand.MAIN_HAND);
        mob.collectNearbyItems();
        replant(level, mob, pos, state);
        harvested++;
        if (!leashed && --speakCooldown <= 0) {
            speakCooldown = 60;
            mob.speak(new String[]{"Harvesting crops.", "These fields are looking good.", "Nice and ripe."}[mob.getRandom().nextInt(3)]);
        }
        if (!jobMode && harvested >= maxHarvests) {
            return SkillResult.success("Harvested " + harvested + " crops");
        }
        return SkillResult.running();
    }

    public static boolean mature(ServerLevel level, BlockPos p) {
        BlockState s = level.getBlockState(p);
        return s.getBlock() instanceof CropBlock c && c.isMaxAge(s);
    }

    private BlockPos findCrop(ServerLevel level, CompanionEntity mob) {
        BlockPos centre = mob.anchor();
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.betweenClosed(centre.offset(-radius, -3, -radius), centre.offset(radius, 3, radius))) {
            int dx = p.getX() - centre.getX();
            int dz = p.getZ() - centre.getZ();
            if (leashed && dx * dx + dz * dz > radius * radius) continue;
            if (!mature(level, p)) continue;
            double d = mob.distanceToSqr(p.getX() + 0.5, p.getY(), p.getZ() + 0.5);
            if (d < bestD) {
                bestD = d;
                best = p.immutable();
            }
        }
        return best;
    }

    private static void replant(ServerLevel level, CompanionEntity mob, BlockPos pos, BlockState oldState) {
        Item seed = SEEDS.get(oldState.getBlock());
        if (seed == null) return;
        for (int i = 0; i < CompanionEntity.INV_SIZE; i++) {
            if (mob.storage().getItem(i).getItem() == seed) {
                PlayerActor.placeBlockFromSlot(level, mob, i, pos);
                return;
            }
        }
    }
}
