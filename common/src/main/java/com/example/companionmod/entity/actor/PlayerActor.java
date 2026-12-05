package com.example.companionmod.entity.actor;

import com.example.companionmod.compat.McCompat;
import com.example.companionmod.entity.CompanionEntity;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/**
 * Routes companion world actions (permission checks, block breaking, block placing) through a hidden,
 * unspawned loader {@code FakePlayer} so player reach, break speed, tool durability, block facing,
 * placement rules, sounds, and claim/spawn protection behave identically to a real player.
 */
public final class PlayerActor {
    public static final double BLOCK_REACH = 4.5;
    public static final double BLOCK_REACH_SQ = BLOCK_REACH * BLOCK_REACH;
    public static final double ENTITY_REACH = 3.5;
    public static final double ENTITY_REACH_SQ = ENTITY_REACH * ENTITY_REACH;

    private PlayerActor() {}

    public static GameProfile profileFor(CompanionEntity mob) {
        UUID id = mob.getOwnerUuid() != null ? mob.getOwnerUuid() : mob.getUUID();
        String raw = mob.getName().getString().replaceAll("[^A-Za-z0-9_]", "");
        if (raw.isEmpty()) raw = id.toString().substring(0, 6);
        if (raw.length() > 8) raw = raw.substring(0, 8);
        return new GameProfile(id, "[Comp:" + raw + "]");
    }

    public static ServerPlayer sync(ServerLevel level, CompanionEntity mob, ItemStack mainHand, boolean creative, boolean sneaking) {
        ServerPlayer fake = FakePlayerBridge.get(level, profileFor(mob));
        if (fake == null) return null;

        fake.setPos(mob.getX(), mob.getY(), mob.getZ());
        fake.setYRot(mob.getYRot());
        fake.setXRot(mob.getXRot());
        fake.setYHeadRot(mob.getYHeadRot());
        fake.setOnGround(mob.onGround());
        fake.setPose(mob.getPose());
        fake.setShiftKeyDown(sneaking);

        GameType wantMode = creative ? GameType.CREATIVE : GameType.SURVIVAL;
        if (fake.gameMode.getGameModeForPlayer() != wantMode) {
            fake.gameMode.changeGameModeForPlayer(wantMode);
        }

        fake.getInventory().setSelectedSlot(0);
        fake.setItemSlot(EquipmentSlot.MAINHAND, mainHand);
        fake.setItemSlot(EquipmentSlot.OFFHAND, mob.getOffhandItem().copy());
        for (EquipmentSlot slot : CompanionEntity.ARMOR_SLOTS) {
            fake.setItemSlot(slot, mob.getItemBySlot(slot).copy());
        }

        fake.removeEffect(MobEffects.HASTE);
        fake.removeEffect(MobEffects.MINING_FATIGUE);
        MobEffectInstance haste = mob.getEffect(MobEffects.HASTE);
        if (haste != null) fake.addEffect(new MobEffectInstance(haste));
        MobEffectInstance fatigue = mob.getEffect(MobEffects.MINING_FATIGUE);
        if (fatigue != null) fake.addEffect(new MobEffectInstance(fatigue));

        return fake;
    }

    public static void cleanup(ServerPlayer fake) {
        if (fake == null) return;
        fake.setShiftKeyDown(false);
        fake.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        fake.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        for (EquipmentSlot slot : CompanionEntity.ARMOR_SLOTS) {
            fake.setItemSlot(slot, ItemStack.EMPTY);
        }
        fake.removeEffect(MobEffects.HASTE);
        fake.removeEffect(MobEffects.MINING_FATIGUE);
    }

    public static boolean canModify(ServerLevel level, CompanionEntity mob, BlockPos pos) {
        if (mob == null || mob.getOwnerUuid() == null) return false;
        Player owner = mob.getOwner();
        if (owner != null) return level.mayInteract(owner, pos);
        ServerPlayer fake = sync(level, mob, ItemStack.EMPTY, false, false);
        if (fake == null) return false;
        try {
            return level.mayInteract(fake, pos);
        } finally {
            cleanup(fake);
        }
    }

    /** Exact player per-tick break fraction (0..1+) accounting for tool, enchantments, haste, water and air penalties. */
    public static float destroyProgressPerTick(ServerLevel level, CompanionEntity mob, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (state.isAir()) return 0f;
        float hardness = state.getDestroySpeed(level, pos);
        if (hardness < 0f) return 0f;
        ServerPlayer fake = sync(level, mob, mob.getMainHandItem().copy(), false, false);
        if (fake != null) {
            try {
                return state.getDestroyProgress(fake, level, pos);
            } finally {
                cleanup(fake);
            }
        }
        float speed = Math.max(1f, mob.getMainHandItem().getDestroySpeed(state));
        return hardness == 0f ? 1f : speed / (hardness * 30f);
    }

    /** Breaks {@code pos} through {@code ServerPlayerGameMode.destroyBlock}, updating tool durability and food exhaustion. */
    public static boolean destroyBlock(ServerLevel level, CompanionEntity mob, BlockPos pos) {
        if (mob.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos)) > (BLOCK_REACH + 0.5) * (BLOCK_REACH + 0.5)) {
            return false;
        }
        if (!canModify(level, mob, pos)) return false;

        ItemStack held = mob.getSelectedHotbarStack().copy();
        ServerPlayer fake = sync(level, mob, held, false, false);
        if (fake == null) return false;
        try {
            boolean ok = fake.gameMode.destroyBlock(pos);
            if (ok) {
                ItemStack after = fake.getMainHandItem();
                mob.setSelectedHotbarStack(after.isEmpty() ? ItemStack.EMPTY : after.copy());
                mob.addFoodExhaustion(0.005f);
            }
            return ok;
        } finally {
            cleanup(fake);
        }
    }

    /** Places one block from {@code mob.storage()} slot {@code slot} via real player {@code useItemOn}. */
    public static boolean placeBlockFromSlot(ServerLevel level, CompanionEntity mob, int slot, BlockPos targetPos) {
        if (slot < 0 || slot >= mob.storage().getContainerSize()) return false;
        ItemStack stack = mob.storage().getItem(slot);
        if (stack.isEmpty()) return false;

        ItemStack copy = stack.copy();
        if (!placeBlockItem(level, mob, targetPos, copy, false)) return false;

        mob.storage().setItem(slot, copy.isEmpty() ? ItemStack.EMPTY : copy);
        mob.storage().setChanged();
        mob.refreshEquipment();
        return true;
    }

    /** Places using {@code stack} via {@code fake.gameMode.useItemOn(...)}. Mutates {@code stack} count on survival success. */
    public static boolean placeBlockItem(ServerLevel level, CompanionEntity mob, BlockPos targetPos, ItemStack stack, boolean creative) {
        if (stack.isEmpty()) return false;
        if (mob.getEyePosition().distanceToSqr(Vec3.atCenterOf(targetPos)) > (BLOCK_REACH + 0.75) * (BLOCK_REACH + 0.75)) {
            return false;
        }
        if (!canModify(level, mob, targetPos)) return false;

        mob.companionLook().lookAt(com.example.companionmod.entity.movement.MovementRules.LookPriority.ACTION, targetPos, 10);
        BlockHitResult hit = buildPlaceHit(level, targetPos);
        ServerPlayer fake = sync(level, mob, stack, creative, true);
        if (fake == null) return false;
        try {
            InteractionResult res = fake.gameMode.useItemOn(fake, level, stack, InteractionHand.MAIN_HAND, hit);
            if (res.consumesAction()) {
                McCompat.swing(mob, InteractionHand.MAIN_HAND, true);
                mob.addFoodExhaustion(0.002f);
                return true;
            }
            return false;
        } finally {
            cleanup(fake);
        }
    }

    /**
     * Exact-state placement for schematics/blueprints (preserves stair facing/half, door hinge/half, etc.)
     * while enforcing permissions, playing real block place sounds, firing block-place game events,
     * swinging the arm, and adding food exhaustion.
     */
    public static boolean placeBlueprintState(ServerLevel level, CompanionEntity mob, BlockPos pos, BlockState targetState, boolean creative) {
        if (targetState == null) return false;
        if (!canModify(level, mob, pos)) return false;

        mob.companionLook().lookAt(com.example.companionmod.entity.movement.MovementRules.LookPriority.ACTION, pos, 10);
        ServerPlayer fake = sync(level, mob, ItemStack.EMPTY, creative, false);
        try {
            boolean placed = level.setBlock(pos, targetState, 3);
            if (placed) {
                SoundType st = targetState.getSoundType();
                level.playSound(null, pos, st.getPlaceSound(), SoundSource.BLOCKS,
                        (st.getVolume() + 1.0f) / 2.0f, st.getPitch() * 0.8f);
                level.gameEvent(GameEvent.BLOCK_PLACE, pos, GameEvent.Context.of(fake != null ? fake : mob, targetState));
                McCompat.swing(mob, InteractionHand.MAIN_HAND, true);
                mob.addFoodExhaustion(0.002f);
            }
            return placed;
        } finally {
            cleanup(fake);
        }
    }

    /** Empty-hand block interaction (doors, fence gates, buttons, switches) via FakePlayer useItemOn. */
    public static boolean interactBlock(ServerLevel level, CompanionEntity mob, BlockPos pos) {
        if (pos == null) return false;
        if (mob.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos)) > (BLOCK_REACH + 0.75) * (BLOCK_REACH + 0.75)) {
            return false;
        }
        if (!canModify(level, mob, pos)) return false;

        mob.companionLook().lookAt(com.example.companionmod.entity.movement.MovementRules.LookPriority.ACTION, pos, 10);
        ServerPlayer fake = sync(level, mob, ItemStack.EMPTY, false, false);
        if (fake == null) return false;
        try {
            BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
            InteractionResult res = fake.gameMode.useItemOn(fake, level, ItemStack.EMPTY, InteractionHand.MAIN_HAND, hit);
            if (res.consumesAction()) {
                McCompat.swing(mob, InteractionHand.MAIN_HAND, true);
                return true;
            }
            return false;
        } finally {
            cleanup(fake);
        }
    }

    private static BlockHitResult buildPlaceHit(ServerLevel level, BlockPos targetPos) {
        BlockState existing = level.getBlockState(targetPos);
        if (!existing.isAir() && existing.canBeReplaced()) {
            return new BlockHitResult(Vec3.atCenterOf(targetPos), Direction.UP, targetPos, false);
        }
        // Prefer clicking top of the block below, then horizontal support neighbors, then underside above.
        BlockPos below = targetPos.below();
        if (isSupportBlock(level, below)) {
            return faceHit(below, Direction.UP);
        }
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos neighbor = targetPos.relative(d);
            if (isSupportBlock(level, neighbor)) {
                return faceHit(neighbor, d.getOpposite());
            }
        }
        BlockPos above = targetPos.above();
        if (isSupportBlock(level, above)) {
            return faceHit(above, Direction.DOWN);
        }
        return new BlockHitResult(Vec3.atCenterOf(targetPos), Direction.UP, targetPos, false);
    }

    private static boolean isSupportBlock(ServerLevel level, BlockPos pos) {
        BlockState s = level.getBlockState(pos);
        return !s.isAir() && !s.canBeReplaced();
    }

    private static BlockHitResult faceHit(BlockPos clickedPos, Direction face) {
        Vec3 loc = Vec3.atCenterOf(clickedPos).add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
        return new BlockHitResult(loc, face, clickedPos, false);
    }
}
