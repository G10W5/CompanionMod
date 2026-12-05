package com.example.companionmod.entity.skill;

import com.example.companionmod.compat.McCompat;
import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.CompanionProtection;
import com.example.companionmod.entity.actor.PlayerActor;
import com.example.companionmod.entity.movement.MovementRules;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;

/** Plants carried saplings on spaced dirt blocks with overhead room near the anchor. */
public class PlantSkill implements CompanionSkill {
    private static final int RADIUS = 12;

    private final boolean jobMode;
    private final int maxPlant;
    private final Set<BlockPos> badSpots = new HashSet<>();
    private BlockPos spot;
    private int scanCooldown, walkTicks, planted;

    public PlantSkill() {
        this(true, Integer.MAX_VALUE);
    }

    public PlantSkill(int maxPlant) {
        this(false, Math.max(1, maxPlant));
    }

    private PlantSkill(boolean jobMode, int maxPlant) {
        this.jobMode = jobMode;
        this.maxPlant = maxPlant;
    }

    @Override
    public String name() {
        return "plant";
    }

    @Override
    public String statusLabel() {
        return "Planting";
    }

    @Override
    public void start(ServerLevel level, CompanionEntity mob) {
        spot = null;
        scanCooldown = 0;
        walkTicks = 0;
        planted = 0;
        badSpots.clear();
    }

    @Override
    public void stop(ServerLevel level, CompanionEntity mob) {
        mob.getNavigation().stop();
    }

    @Override
    public SkillResult tick(ServerLevel level, CompanionEntity mob) {
        int slot = saplingSlot(mob);
        if (slot < 0) {
            if (jobMode) {
                mob.speak(planted > 0 ? "Planted " + planted + (planted == 1 ? " sapling." : " saplings.")
                        : (mob.plantFilter().isBlank() ? "I don't have any saplings to plant."
                        : "I don't have any " + mob.plantFilter().replace('_', ' ') + " to plant."));
                mob.endPlant();
            }
            return planted > 0 ? SkillResult.success("Planted " + planted + " saplings") : SkillResult.fail("no_saplings");
        }
        BlockState sapling = ((BlockItem) mob.storage().getItem(slot).getItem()).getBlock().defaultBlockState();
        if (spot == null || !valid(level, mob, spot, sapling)) {
            if (--scanCooldown > 0) return SkillResult.running();
            scanCooldown = 10;
            spot = findSpot(level, mob, sapling);
            walkTicks = 0;
            if (spot == null) {
                if (jobMode) {
                    mob.speak(planted > 0 ? "Planted " + planted + (planted == 1 ? " sapling." : " saplings.")
                            : "I can't find a good spot to plant here.");
                    mob.endPlant();
                }
                return planted > 0 ? SkillResult.success("Planted " + planted + " saplings") : SkillResult.fail("no_spots");
            }
        }
        Vec3 c = Vec3.atBottomCenterOf(spot);
        if (mob.distanceToSqr(c) > 6.25) {
            if (++walkTicks > 160) {
                badSpots.add(spot);
                spot = null;
                return SkillResult.running();
            }
            if (mob.getNavigation().isDone() && mob.onGround()) {
                mob.getNavigation().moveTo(c.x, c.y, c.z, 1.0);
            }
            return SkillResult.running();
        }
        mob.getNavigation().stop();
        mob.companionLook().lookAt(MovementRules.LookPriority.ACTION, c, 8);
        if (PlayerActor.placeBlockFromSlot(level, mob, slot, spot)) {
            planted++;
        }
        spot = null;
        if (!jobMode && planted >= maxPlant) {
            return SkillResult.success("Planted " + planted + " saplings");
        }
        return SkillResult.running();
    }

    private static int saplingSlot(CompanionEntity mob) {
        String f = mob.plantFilter();
        for (int i = 0; i < CompanionEntity.INV_SIZE; i++) {
            ItemStack s = mob.storage().getItem(i);
            if (s.isEmpty() || !(s.getItem() instanceof BlockItem bi)) continue;
            if (!bi.getBlock().defaultBlockState().is(McCompat.SAPLINGS_TAG)) continue;
            if (f.isBlank() || BuiltInRegistries.ITEM.getKey(s.getItem()).getPath().contains(f)) return i;
        }
        return -1;
    }

    private BlockPos findSpot(ServerLevel level, CompanionEntity mob, BlockState sapling) {
        BlockPos centre = mob.anchor();
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.betweenClosed(centre.offset(-RADIUS, -3, -RADIUS), centre.offset(RADIUS, 3, RADIUS))) {
            if (!level.getBlockState(p.below()).is(BlockTags.DIRT)) continue;
            double d = mob.distanceToSqr(p.getX() + 0.5, p.getY(), p.getZ() + 0.5);
            if (d >= bestD || !valid(level, mob, p, sapling)) continue;
            bestD = d;
            best = p.immutable();
        }
        return best;
    }

    private boolean valid(ServerLevel level, CompanionEntity mob, BlockPos p, BlockState sapling) {
        if (badSpots.contains(p)) return false;
        BlockState here = level.getBlockState(p);
        if (!here.isAir() && !here.canBeReplaced()) return false;
        if (!level.getBlockState(p.below()).is(BlockTags.DIRT) || !sapling.canSurvive(level, p)) return false;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                for (int dy = 0; dy <= 1; dy++) {
                    BlockState n = level.getBlockState(p.offset(dx, dy, dz));
                    if (n.is(McCompat.SAPLINGS_TAG) || n.is(BlockTags.LOGS)) return false;
                }
            }
        }
        for (int dy = 1; dy <= 5; dy++) {
            BlockState a = level.getBlockState(p.above(dy));
            if (!a.isAir() && !a.is(BlockTags.LEAVES) && !a.canBeReplaced()) return false;
        }
        return CompanionProtection.canModify(level, mob, p);
    }
}
