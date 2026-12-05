package com.example.companionmod.entity.skill;

import com.example.companionmod.compat.McCompat;
import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.movement.MovementRules;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.FluidState;

/** Fishes at the nearest water edge near the companion anchor and stores catches in inventory. */
public class FishSkill implements CompanionSkill {
    private static final int CAST_TICKS = 30, MIN_WAIT = 50, MAX_WAIT = 140;

    private final boolean jobMode;
    private final int maxCatches;
    private BlockPos standAt, waterAt;
    private int phase, phaseTicks, scanCooldown, speakCooldown, catches;

    public FishSkill() {
        this(true, Integer.MAX_VALUE);
    }

    public FishSkill(int maxCatches) {
        this(false, Math.max(1, maxCatches));
    }

    private FishSkill(boolean jobMode, int maxCatches) {
        this.jobMode = jobMode;
        this.maxCatches = maxCatches;
    }

    @Override
    public String name() {
        return "fish";
    }

    @Override
    public String statusLabel() {
        return "Fishing";
    }

    @Override
    public void start(ServerLevel level, CompanionEntity mob) {
        phase = 0;
        phaseTicks = 20;
        standAt = waterAt = null;
        scanCooldown = 0;
        speakCooldown = 0;
        catches = 0;
    }

    @Override
    public void stop(ServerLevel level, CompanionEntity mob) {
        mob.getNavigation().stop();
        if (jobMode && mob.fishUntil() <= level.getGameTime()) mob.speak("Done fishing.");
    }

    @Override
    public SkillResult tick(ServerLevel level, CompanionEntity mob) {
        if (waterAt == null || level.getFluidState(waterAt).isEmpty()) {
            if (--scanCooldown > 0) return SkillResult.running();
            scanCooldown = 40;
            standAt = findWaterStand(level, mob);
            if (standAt == null || waterAt == null) {
                if (!jobMode) return SkillResult.fail("no_water");
                if (--speakCooldown <= 0) {
                    speakCooldown = 120;
                    mob.speak("I need to be near water to fish.");
                }
                return SkillResult.running();
            }
        }
        if (mob.distanceToSqr(standAt.getX() + 0.5, standAt.getY(), standAt.getZ() + 0.5) > 2.5 * 2.5) {
            mob.getNavigation().moveTo(standAt.getX() + 0.5, standAt.getY(), standAt.getZ() + 0.5, 1.1);
            return SkillResult.running();
        }
        mob.getNavigation().stop();
        mob.companionLook().lookAt(MovementRules.LookPriority.ACTION, waterAt, 8);

        if (--phaseTicks > 0) return SkillResult.running();
        switch (phase) {
            case 0 -> {
                phase = 1;
                phaseTicks = CAST_TICKS;
                McCompat.swing(mob, InteractionHand.MAIN_HAND);
                mob.playSound(SoundEvents.FISHING_BOBBER_THROW, 1.0f, 1.0f);
            }
            case 1 -> {
                phase = 2;
                phaseTicks = MIN_WAIT + mob.getRandom().nextInt(MAX_WAIT - MIN_WAIT);
            }
            case 2 -> {
                phase = 3;
                phaseTicks = 1;
            }
            default -> {
                phase = 0;
                phaseTicks = 25 + mob.getRandom().nextInt(20);
                mob.playSound(SoundEvents.FISHING_BOBBER_RETRIEVE, 1.0f, 1.0f);
                catchSomething(level, mob);
                catches++;
                if (!jobMode && catches >= maxCatches) {
                    return SkillResult.success("Caught " + catches + " fish");
                }
            }
        }
        return SkillResult.running();
    }

    private BlockPos findWaterStand(ServerLevel level, CompanionEntity mob) {
        BlockPos centre = mob.anchor();
        BlockPos bestStand = null;
        BlockPos bestWater = null;
        double bestD = Double.MAX_VALUE;
        for (BlockPos s : BlockPos.betweenClosed(centre.offset(-16, -4, -16), centre.offset(16, 4, 16))) {
            if (!level.getBlockState(s).isAir() || !level.getBlockState(s.above()).isAir()) continue;
            if (!level.getBlockState(s.below()).isFaceSturdy(level, s.below(), Direction.UP)) continue;
            BlockPos water = findAdjacentSurfaceWater(level, s);
            if (water == null) continue;
            double d = mob.distanceToSqr(s.getX() + 0.5, s.getY(), s.getZ() + 0.5);
            if (d < bestD) {
                bestD = d;
                bestStand = s.immutable();
                bestWater = water;
            }
        }
        waterAt = bestWater;
        return bestStand;
    }

    private static BlockPos findAdjacentSurfaceWater(ServerLevel level, BlockPos s) {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos w = s.relative(d);
            FluidState f = level.getFluidState(w);
            if (!f.isEmpty() && f.typeHolder().is(FluidTags.WATER) && level.getFluidState(w.above()).isEmpty()) {
                return w.immutable();
            }
        }
        return null;
    }

    private void catchSomething(ServerLevel level, CompanionEntity mob) {
        ItemStack caught;
        String what;
        float r = mob.getRandom().nextFloat();
        if (r < 0.06f) { caught = new ItemStack(Items.NAME_TAG); what = "a name tag"; }
        else if (r < 0.10f) { caught = new ItemStack(Items.SADDLE); what = "a saddle"; }
        else if (r < 0.13f) { caught = new ItemStack(Items.BOWL); what = "an old bowl"; }
        else if (r < 0.48f) { caught = new ItemStack(Items.COD); what = "a cod"; }
        else if (r < 0.78f) { caught = new ItemStack(Items.SALMON); what = "a salmon"; }
        else if (r < 0.92f) { caught = new ItemStack(Items.TROPICAL_FISH); what = "a tropical fish"; }
        else { caught = new ItemStack(Items.PUFFERFISH); what = "a pufferfish"; }
        mob.storeItem(new ItemEntity(level, mob.getX(), mob.getY() + 0.5, mob.getZ(), caught));
        if (--speakCooldown <= 0) {
            speakCooldown = 40;
            String[] lines = {"Caught " + what + "!", "Nice - " + what + "!", "The fish are biting!", "Got " + what + "."};
            mob.speak(lines[mob.getRandom().nextInt(lines.length)]);
        }
    }
}
