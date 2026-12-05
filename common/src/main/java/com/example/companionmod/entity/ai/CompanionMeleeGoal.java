package com.example.companionmod.entity.ai;

import com.example.companionmod.compat.McCompat;
import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.actor.PlayerActor;
import com.example.companionmod.entity.combat.CombatRules;
import com.example.companionmod.entity.movement.MovementRules.LookPriority;
import com.example.companionmod.entity.movement.ObstacleSkills;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.RangedAttackMob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

/**
 * Smarter player-like combat: swings at real player reach ({@link PlayerActor#ENTITY_REACH_SQ}),
 * evades any fusing creepers in the group, and kites/strafes away from surrounding melee threats
 * during weapon cooldown or crowding instead of standing in the pack.
 */
public class CompanionMeleeGoal extends Goal {
    private static final double[] KITE_ANGLES_DEG = {0.0, 35.0, -35.0, 70.0, -70.0, 110.0, -110.0};

    private final CompanionEntity companion;
    private final double speed;
    private int attackCooldown;
    private int repathCooldown;
    private int strafeSign = 1;
    private int strafeFlipTicks = 35;

    public CompanionMeleeGoal(CompanionEntity companion, double speed, boolean followingTarget) {
        this.companion = companion;
        this.speed = speed;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        LivingEntity target = companion.getTarget();
        return !companion.isInjured()
                && !companion.isSitting()
                && companion.stance() != CompanionEntity.Stance.PASSIVE
                && target != null
                && target.isAlive();
    }

    @Override
    public boolean canContinueToUse() {
        return canUse();
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void start() {
        repathCooldown = 0;
        companion.setAggressive(true);
    }

    @Override
    public void stop() {
        companion.setAggressive(false);
        companion.getNavigation().stop();
        attackCooldown = 0;
        repathCooldown = 0;
    }

    @Override
    public void tick() {
        LivingEntity target = companion.getTarget();
        if (target == null || !target.isAlive()) return;

        if (attackCooldown > 0) attackCooldown--;
        if (--strafeFlipTicks <= 0 || companion.horizontalCollision) {
            strafeSign = -strafeSign;
            strafeFlipTicks = 30 + companion.getRandom().nextInt(25);
        }

        Player owner = companion.getOwner();
        List<LivingEntity> nearbyEntities = companion.level().getEntitiesOfClass(
                LivingEntity.class,
                companion.getBoundingBox().inflate(8.0),
                e -> companion.isValidTarget(e, owner) && (companion.getSensing().hasLineOfSight(e)
                        || (e instanceof Mob m && (m.getTarget() == companion || (owner != null && m.getTarget() == owner)))
                        || companion.distanceToSqr(e) <= 16.0));

        List<CombatRules.Threat> threats = new ArrayList<>(nearbyEntities.size());
        List<CombatRules.Threat> dangerCreepers = new ArrayList<>();
        Creeper nearestCreeper = null;
        double nearestCreeperSq = Double.MAX_VALUE;
        double nearestMeleeSq = Double.MAX_VALUE;

        for (LivingEntity e : nearbyEntities) {
            double dSq = companion.distanceToSqr(e);
            boolean fusing = e instanceof Creeper c && c.getSwellDir() > 0;
            boolean ranged = e instanceof RangedAttackMob;
            boolean tgtComp = e instanceof Mob m && m.getTarget() == companion;
            boolean tgtOwn = e instanceof Mob m && owner != null && m.getTarget() == owner;
            CombatRules.Threat threat = new CombatRules.Threat(
                    e.getId(), e.getX(), e.getZ(), dSq, fusing, ranged, tgtComp, tgtOwn,
                    companion.getSensing().hasLineOfSight(e));
            threats.add(threat);
            if (fusing && dSq <= CombatRules.CREEPER_DANGER_DIST * CombatRules.CREEPER_DANGER_DIST) {
                dangerCreepers.add(threat);
                if (dSq < nearestCreeperSq) {
                    nearestCreeperSq = dSq;
                    nearestCreeper = (Creeper) e;
                }
            }
            if (!ranged || dSq <= CombatRules.CLOSE_CROWD_DIST * CombatRules.CLOSE_CROWD_DIST) {
                if (dSq < nearestMeleeSq) nearestMeleeSq = dSq;
            }
        }
        if (nearestMeleeSq == Double.MAX_VALUE) {
            nearestMeleeSq = companion.distanceToSqr(target);
        }

        if (!dangerCreepers.isEmpty() && nearestCreeper != null) {
            List<CombatRules.Threat> evade = new ArrayList<>(dangerCreepers);
            for (CombatRules.Threat t : threats) {
                if (!t.fusingCreeper() && t.distSq() <= 9.0) evade.add(t);
            }
            double[] dir = CombatRules.computeGroupSpacingVector(companion.getX(), companion.getZ(), evade, 8.5, strafeSign);
            if (dir[0] == 0.0 && dir[1] == 0.0) {
                Vec3 away = companion.position().subtract(nearestCreeper.position());
                double len = Math.hypot(away.x, away.z);
                dir = len > 1e-4 ? new double[]{away.x / len, away.z / len} : new double[]{0.0, 1.0};
            }
            BlockPos escape = pickBestKitePos(dir[0], dir[1], evade, CombatRules.CREEPER_RETREAT_DIST, 5.5, 3.5);
            if (escape != null) {
                companion.getNavigation().moveTo(escape.getX() + 0.5, escape.getY(), escape.getZ() + 0.5, 1.35);
            } else {
                companion.getNavigation().moveTo(
                        companion.getX() + dir[0] * CombatRules.CREEPER_RETREAT_DIST,
                        companion.getY(),
                        companion.getZ() + dir[1] * CombatRules.CREEPER_RETREAT_DIST,
                        1.35);
            }
            companion.companionLook().lookAt(LookPriority.COMBAT, nearestCreeper, 6);
            return;
        }

        companion.companionLook().lookAt(LookPriority.COMBAT, target, 6);

        double targetDistSq = companion.distanceToSqr(target);
        if (attackCooldown <= 0
                && targetDistSq <= PlayerActor.ENTITY_REACH_SQ
                && companion.getSensing().hasLineOfSight(target)) {
            McCompat.swing(companion, InteractionHand.MAIN_HAND, true);
            if (companion.level() instanceof ServerLevel sl) {
                companion.doHurtTarget(sl, target);
            }
            attackCooldown = Math.max(1, companion.attackCooldownTicks());
        }

        boolean targetIsRanged = target instanceof RangedAttackMob;
        if (CombatRules.shouldKite(nearestMeleeSq, attackCooldown, targetIsRanged)) {
            double[] dir = CombatRules.computeGroupSpacingVector(companion.getX(), companion.getZ(), threats, 5.5, strafeSign);
            if (dir[0] == 0.0 && dir[1] == 0.0) {
                double dx = companion.getX() - target.getX();
                double dz = companion.getZ() - target.getZ();
                double len = Math.hypot(dx, dz);
                dir = len > 1e-4 ? new double[]{dx / len, dz / len} : new double[]{0.0, 1.0};
            }
            BlockPos kiteSpot = pickBestKitePos(dir[0], dir[1], threats, 3.2, 2.2, 1.5);
            if (kiteSpot != null) {
                double kx = kiteSpot.getX() + 0.5;
                double kz = kiteSpot.getZ() + 0.5;
                companion.getNavigation().moveTo(kx, kiteSpot.getY(), kz, 1.25);
                if (companion.getNavigation().isDone() || nearestMeleeSq <= 5.0) {
                    companion.getMoveControl().setWantedPosition(kx, kiteSpot.getY(), kz, 1.25);
                }
            } else {
                double kx = companion.getX() + dir[0] * 2.5;
                double kz = companion.getZ() + dir[1] * 2.5;
                companion.getNavigation().moveTo(kx, companion.getY(), kz, 1.2);
                companion.getMoveControl().setWantedPosition(kx, companion.getY(), kz, 1.2);
            }
            repathCooldown = 0;
            return;
        }

        if (targetDistSq > CombatRules.IDEAL_MAX_DIST * CombatRules.IDEAL_MAX_DIST) {
            if (--repathCooldown <= 0 || companion.getNavigation().isDone()) {
                repathCooldown = 5;
                if (targetIsRanged && targetDistSq > 25.0) {
                    double dx = target.getX() - companion.getX();
                    double dz = target.getZ() - companion.getZ();
                    double len = Math.hypot(dx, dz);
                    if (len > 1e-4) {
                        double px = -dz / len;
                        double pz = dx / len;
                        companion.getNavigation().moveTo(
                                target.getX() + px * 1.8 * strafeSign,
                                target.getY(),
                                target.getZ() + pz * 1.8 * strafeSign,
                                speed);
                        return;
                    }
                }
                companion.getNavigation().moveTo(target, speed);
            }
        } else {
            companion.getNavigation().stop();
        }
    }

    private BlockPos pickBestKitePos(
            double dirX,
            double dirZ,
            List<CombatRules.Threat> threats,
            double... radii) {
        if (!(companion.level() instanceof ServerLevel level)) return null;
        BlockPos bestPos = null;
        double bestMinThreatSq = -1.0;
        for (double dist : radii) {
            for (double angleDeg : KITE_ANGLES_DEG) {
                double rad = Math.toRadians(angleDeg);
                double cos = Math.cos(rad);
                double sin = Math.sin(rad);
                double rx = dirX * cos - dirZ * sin;
                double rz = dirX * sin + dirZ * cos;
                int bx = (int) Math.floor(companion.getX() + rx * dist);
                int bz = (int) Math.floor(companion.getZ() + rz * dist);
                for (int dy = 1; dy >= -1; dy--) {
                    BlockPos cand = new BlockPos(bx, companion.blockPosition().getY() + dy, bz);
                    if (!isSafeCombatStand(level, cand)) continue;
                    double minSq = Double.MAX_VALUE;
                    double cx = cand.getX() + 0.5;
                    double cz = cand.getZ() + 0.5;
                    for (CombatRules.Threat t : threats) {
                        double tdx = cx - t.x();
                        double tdz = cz - t.z();
                        double dSq = tdx * tdx + tdz * tdz;
                        if (t.fusingCreeper()) dSq *= 0.65;
                        if (dSq < minSq) minSq = dSq;
                    }
                    if (minSq > bestMinThreatSq) {
                        bestMinThreatSq = minSq;
                        bestPos = cand;
                    }
                    break;
                }
            }
            if (bestPos != null) break;
        }
        return bestPos;
    }

    private static boolean isSafeCombatStand(ServerLevel level, BlockPos stand) {
        if (!ObstacleSkills.isPassable(level, stand) || !ObstacleSkills.isPassable(level, stand.above())) {
            return false;
        }
        if (ObstacleSkills.isHazardFloor(level, stand.below())) return false;
        return ObstacleSkills.isSafeDrop(level, stand, 3);
    }
}
