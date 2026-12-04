package com.example.companionmod.entity.movement;

import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.movement.MovementRules.LookPriority;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.control.LookControl;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.List;

/**
 * Human-like look controller with explicit priority arbitration: combat and block actions override
 * glances and idle looking, walking looks ahead along the path, and idle glances sweep naturally
 * toward the owner, nearby entities, and the horizon.
 */
public class CompanionLookController extends LookControl {
    private final CompanionEntity companion;
    private LookPriority activePriority = LookPriority.IDLE;
    private int holdTicks;
    private int idleGlanceCooldown = 40;
    private int glanceTicksLeft;
    private Vec3 glanceTarget;

    public CompanionLookController(CompanionEntity companion) {
        super(companion);
        this.companion = companion;
    }

    public void lookAt(LookPriority priority, double x, double y, double z, int holdTicks) {
        if (priority == null || !MovementRules.canPreemptLook(activePriority, this.holdTicks, priority)) return;
        this.activePriority = priority;
        this.holdTicks = Math.max(1, holdTicks);
        if (priority != LookPriority.IDLE) this.glanceTicksLeft = 0;
        super.setLookAt(x, y, z, yawSpeedFor(priority), pitchSpeedFor(priority));
    }

    public void lookAt(LookPriority priority, Vec3 pos, int holdTicks) {
        if (pos != null) lookAt(priority, pos.x, pos.y, pos.z, holdTicks);
    }

    public void lookAt(LookPriority priority, BlockPos pos, int holdTicks) {
        if (pos != null) lookAt(priority, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, holdTicks);
    }

    public void lookAt(LookPriority priority, Entity entity, int holdTicks) {
        if (entity != null) lookAt(priority, entity.getX(), entity.getEyeY(), entity.getZ(), holdTicks);
    }

    public void notifySoundOrInterest(Vec3 pos) {
        if (pos != null) lookAt(LookPriority.SOUND_OR_GLANCE, pos, 25);
    }

    public boolean isAimedAt(BlockPos pos, double maxAngleDeg) {
        if (pos == null) return true;
        Vec3 eye = companion.getEyePosition();
        return MovementRules.isAimedWithin(
                eye.x, eye.y, eye.z,
                companion.yHeadRot, companion.getXRot(),
                pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                maxAngleDeg);
    }

    @Override
    public void setLookAt(double x, double y, double z, float yMaxRotSpeed, float xMaxRotAngle) {
        LookPriority inferred = yMaxRotSpeed >= 25f ? LookPriority.ACTION : LookPriority.PATH_AHEAD;
        if (!MovementRules.canPreemptLook(activePriority, holdTicks, inferred)) return;
        activePriority = inferred;
        holdTicks = Math.max(holdTicks, 2);
        super.setLookAt(x, y, z, yMaxRotSpeed, xMaxRotAngle);
    }

    @Override
    protected boolean resetXRotOnTick() {
        return holdTicks <= 0 && glanceTicksLeft <= 0 && activePriority == LookPriority.IDLE;
    }

    @Override
    public void tick() {
        if (companion.level().isClientSide() || companion.isInjured()) {
            super.tick();
            return;
        }
        if (holdTicks > 0) {
            holdTicks--;
            if (lookAtCooldown <= 0) lookAtCooldown = 1;
            if (holdTicks == 0) activePriority = LookPriority.IDLE;
        }
        if (activePriority == LookPriority.IDLE) {
            LivingEntity combatTarget = companion.getTarget();
            if (combatTarget != null && combatTarget.isAlive()) {
                lookAt(LookPriority.COMBAT, combatTarget, 4);
            } else if (!companion.getNavigation().isDone() && companion.getNavigation().getPath() != null) {
                Path path = companion.getNavigation().getPath();
                int count = path.getNodeCount();
                if (count > 0) {
                    int idx = Math.max(0, Math.min(path.getNextNodeIndex() + 2, count - 1));
                    BlockPos ahead = path.getNodePos(idx);
                    super.setLookAt(ahead.getX() + 0.5, ahead.getY() + 1.5, ahead.getZ() + 0.5, 10f, 25f);
                    glanceTicksLeft = 0;
                }
            } else if (glanceTicksLeft > 0 && glanceTarget != null) {
                glanceTicksLeft--;
                super.setLookAt(glanceTarget.x, glanceTarget.y, glanceTarget.z, 6f, 20f);
            } else if (--idleGlanceCooldown <= 0) {
                glanceTarget = pickIdleGlanceTarget();
                glanceTicksLeft = 30 + companion.getRandom().nextInt(36);
                idleGlanceCooldown = 35 + companion.getRandom().nextInt(60);
                if (glanceTarget != null) {
                    super.setLookAt(glanceTarget.x, glanceTarget.y, glanceTarget.z, 6f, 20f);
                }
            }
        }
        super.tick();
    }

    private Vec3 pickIdleGlanceTarget() {
        if (companion.getRandom().nextFloat() < 0.45f) {
            Player owner = companion.getOwner();
            if (owner != null && owner.isAlive() && owner.level() == companion.level()
                    && companion.distanceToSqr(owner) <= 14.0 * 14.0) {
                return owner.getEyePosition();
            }
            List<LivingEntity> nearby = companion.level().getEntitiesOfClass(
                    LivingEntity.class,
                    companion.getBoundingBox().inflate(10.0),
                    e -> e != companion && e.isAlive());
            LivingEntity nearest = nearby.stream()
                    .min(Comparator.comparingDouble(companion::distanceToSqr))
                    .orElse(null);
            if (nearest != null) return nearest.getEyePosition();
        }
        float yawDeg = companion.yBodyRot + (companion.getRandom().nextFloat() * 130.0f - 65.0f);
        float pitchDeg = companion.getRandom().nextFloat() * 24.0f - 10.0f;
        double dist = 6.0 + companion.getRandom().nextDouble() * 6.0;
        double yawRad = Math.toRadians(yawDeg);
        double pitchRad = Math.toRadians(pitchDeg);
        double horiz = Math.cos(pitchRad) * dist;
        Vec3 eye = companion.getEyePosition();
        return new Vec3(
                eye.x - Math.sin(yawRad) * horiz,
                eye.y - Math.sin(pitchRad) * dist,
                eye.z + Math.cos(yawRad) * horiz
        );
    }

    private static float yawSpeedFor(LookPriority priority) {
        return switch (priority) {
            case COMBAT -> 28f;
            case ACTION -> 22f;
            case SOUND_OR_GLANCE -> 12f;
            case PATH_AHEAD -> 10f;
            case IDLE -> 6f;
        };
    }

    private static float pitchSpeedFor(LookPriority priority) {
        return switch (priority) {
            case COMBAT, ACTION -> 35f;
            case SOUND_OR_GLANCE, PATH_AHEAD -> 25f;
            case IDLE -> 20f;
        };
    }
}
