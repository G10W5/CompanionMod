package com.example.companionmod.entity.ai;

import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.combat.CombatRules;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.RangedAttackMob;
import net.minecraft.world.entity.player.Player;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

/** Thin wrapper: picks targets via {@link CompanionEntity#chooseTarget()} and dynamically retargets closest group threats via {@link CombatRules}. */
public class CompanionTargetGoal extends Goal {
    private final CompanionEntity mob;
    private LivingEntity pending;
    private int cooldown;
    private int retargetTicks;

    public CompanionTargetGoal(CompanionEntity mob) {
        this.mob = mob;
        setFlags(EnumSet.of(Flag.TARGET));
    }

    @Override
    public boolean canUse() {
        if (mob.isInjured()) return false;
        if (--cooldown > 0) return false;
        cooldown = 8;
        pending = mob.chooseTarget();
        return pending != null;
    }

    @Override
    public boolean canContinueToUse() {
        LivingEntity t = mob.getTarget();
        if (t == null || !t.isAlive() || mob.isSitting() || mob.isInjured() || mob.stance() == CompanionEntity.Stance.PASSIVE) return false;
        Player owner = mob.getOwner();
        // No wall hacking: drop hidden targets unless they are fighting us/owner, or the player ordered them explicitly.
        if (!mob.isForced(t) && !mob.getSensing().hasLineOfSight(t)) {
            boolean aggro = t instanceof Mob m
                    && (m.getTarget() == mob || (owner != null && m.getTarget() == owner));
            if (!aggro) return false;
        }
        double leash = mob.moveMode() == CompanionEntity.MoveMode.STAY ? 12 : 28;
        var anchor = (owner != null && mob.moveMode() == CompanionEntity.MoveMode.FOLLOW) ? owner : mob;
        return anchor.distanceToSqr(t) < leash * leash;
    }

    @Override
    public void start() {
        retargetTicks = 5;
        mob.setTarget(pending);
    }

    @Override
    public void tick() {
        LivingEntity cur = mob.getTarget();
        if (cur == null || !cur.isAlive()) return;
        boolean justHurt = mob.hurtTime > 0 && mob.hurtTime == mob.hurtDuration - 1;
        if (--retargetTicks > 0 && !justHurt) return;
        retargetTicks = 5;

        Player owner = mob.getOwner();
        List<LivingEntity> nearby = mob.level().getEntitiesOfClass(
                LivingEntity.class,
                mob.getBoundingBox().inflate(12.0),
                e -> mob.isValidTarget(e, owner) && (mob.getSensing().hasLineOfSight(e)
                        || (e instanceof Mob m && (m.getTarget() == mob || (owner != null && m.getTarget() == owner)))
                        || mob.distanceToSqr(e) <= 16.0));
        if (nearby.size() <= 1) return;

        List<CombatRules.Threat> threats = new ArrayList<>(nearby.size());
        for (LivingEntity e : nearby) {
            boolean fusing = e instanceof Creeper c && c.getSwellDir() > 0;
            boolean ranged = e instanceof RangedAttackMob;
            boolean tgtComp = e instanceof Mob m && m.getTarget() == mob;
            boolean tgtOwn = e instanceof Mob m && owner != null && m.getTarget() == owner;
            threats.add(new CombatRules.Threat(
                    e.getId(), e.getX(), e.getZ(), mob.distanceToSqr(e),
                    fusing, ranged, tgtComp, tgtOwn, mob.getSensing().hasLineOfSight(e)));
        }
        int chosenId = CombatRules.pickClosestThreat(cur.getId(), mob.distanceToSqr(cur), mob.isForced(cur), threats);
        if (chosenId != cur.getId()) {
            for (LivingEntity e : nearby) {
                if (e.getId() == chosenId) {
                    mob.setTarget(e);
                    break;
                }
            }
        }
    }

    @Override
    public void stop() {
        mob.setTarget(null);
        mob.getNavigation().stop();
    }
}
