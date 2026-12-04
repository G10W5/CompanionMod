package com.example.companionmod.entity.skill;

import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.movement.MovementRules;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;

import java.util.List;

/** Walks to nearby dropped items and collects them into the companion inventory. */
public class PickupSkill implements CompanionSkill {
    private final boolean finishOnEmpty;
    private final BlockPos areaCenter;
    private final double areaRadiusSq;
    private ItemEntity item;
    private int cooldown;
    private boolean storedAny;
    private double lastDistSq = Double.MAX_VALUE;
    private int noApproachTicks;

    public PickupSkill() {
        this(false);
    }

    public PickupSkill(boolean finishOnEmpty) {
        this(finishOnEmpty, null, 0.0);
    }

    private PickupSkill(boolean finishOnEmpty, BlockPos areaCenter, double areaRadius) {
        this.finishOnEmpty = finishOnEmpty;
        this.areaCenter = areaCenter == null ? null : areaCenter.immutable();
        this.areaRadiusSq = areaRadius * areaRadius;
    }

    /** Idle-life variant: collects loose drops lying within {@code radius} blocks of {@code center}, then finishes. */
    public static PickupSkill withinArea(BlockPos center, double radius) {
        return new PickupSkill(true, center, radius);
    }

    @Override
    public String name() {
        return "pickup";
    }

    @Override
    public String statusLabel() {
        return "Collecting drops";
    }

    public boolean prepareGoalUse(CompanionEntity mob) {
        if (--cooldown > 0) return false;
        cooldown = 10;
        item = nearestItem(mob);
        if (item != null) {
            lastDistSq = Double.MAX_VALUE;
            noApproachTicks = 0;
        }
        return item != null;
    }

    public boolean hasOrRefindItem(CompanionEntity mob) {
        if (item == null || !item.isAlive() || item.getItem().isEmpty()) {
            item = nearestItem(mob);
        }
        return item != null;
    }

    @Override
    public void start(ServerLevel level, CompanionEntity mob) {
        storedAny = false;
        lastDistSq = Double.MAX_VALUE;
        noApproachTicks = 0;
        if (item == null) item = nearestItem(mob);
        if (item != null) mob.getNavigation().moveTo(item, 1.15);
    }

    @Override
    public void stop(ServerLevel level, CompanionEntity mob) {
        mob.getNavigation().stop();
        item = null;
        if (mob.isPickupRequested()) mob.finishPickup(storedAny);
    }

    @Override
    public SkillResult tick(ServerLevel level, CompanionEntity mob) {
        if (item == null || !item.isAlive() || item.getItem().isEmpty()) {
            item = nearestItem(mob);
            if (item == null) {
                if (finishOnEmpty) {
                    return storedAny ? SkillResult.success("Picked up items") : SkillResult.fail("no_items");
                }
                return SkillResult.running();
            }
            lastDistSq = Double.MAX_VALUE;
            noApproachTicks = 0;
            mob.getNavigation().moveTo(item, 1.15);
            return SkillResult.running();
        }

        double distSq = mob.distanceToSqr(item);
        if (distSq <= 4.0) {
            boolean stored = mob.storeItem(item);
            if (stored) {
                storedAny = true;
                mob.collectNearbyItems();
            } else {
                mob.speak("My bag is full.");
                mob.finishPickup(true);
                item = null;
                return SkillResult.fail("bag_full");
            }
            item = null;
            lastDistSq = Double.MAX_VALUE;
            noApproachTicks = 0;
            if (mob.isPickupRequested() && nearestItem(mob) == null) {
                mob.finishPickup(storedAny);
            }
            if (finishOnEmpty && nearestItem(mob) == null) {
                return SkillResult.success("Picked up items");
            }
            return SkillResult.running();
        }

        if (distSq + 0.05 < lastDistSq) {
            lastDistSq = distSq;
            noApproachTicks = 0;
        } else if (++noApproachTicks > 120) {
            item = null;
            lastDistSq = Double.MAX_VALUE;
            noApproachTicks = 0;
            cooldown = 100;
            return finishOnEmpty ? SkillResult.fail("unreachable") : SkillResult.running();
        }
        if (mob.getNavigation().isDone()) mob.getNavigation().moveTo(item, 1.15);
        mob.companionLook().lookAt(MovementRules.LookPriority.PATH_AHEAD, item, 4);
        return SkillResult.running();
    }

    private ItemEntity nearestItem(CompanionEntity mob) {
        double radius = mob.isPickupRequested() ? 12.0 : 10.0;
        List<ItemEntity> items = mob.level().getEntitiesOfClass(
                ItemEntity.class,
                mob.getBoundingBox().inflate(radius),
                e -> e.isAlive() && !e.getItem().isEmpty() && mob.matchesPickup(e) && inArea(e));
        ItemEntity best = null;
        double bestD = Double.MAX_VALUE;
        for (ItemEntity e : items) {
            double d = mob.distanceToSqr(e);
            if (d < bestD) {
                bestD = d;
                best = e;
            }
        }
        return best;
    }

    private boolean inArea(ItemEntity e) {
        if (areaCenter == null) return true;
        double dx = e.getX() - (areaCenter.getX() + 0.5);
        double dz = e.getZ() - (areaCenter.getZ() + 0.5);
        double dy = e.getY() - areaCenter.getY();
        return dx * dx + dz * dz <= areaRadiusSq && Math.abs(dy) <= 5.0;
    }
}
