package com.example.companionmod.entity.skill;

import com.example.companionmod.compat.McCompat;
import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.CompanionProtection;
import com.example.companionmod.entity.CompanionTools;
import com.example.companionmod.entity.actor.PlayerActor;
import com.example.companionmod.entity.brain.IdleLifeRules;
import com.example.companionmod.entity.movement.MovementRules;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.TrappedChestBlock;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.AABB;

/**
 * Player-like chest and barrel interaction skill supporting depositing excess loot (keeping
 * tools, armor, 1 food stack, and 1 torch stack), withdrawing needed items, and sorting chests.
 */
public class ContainerTransferSkill implements CompanionSkill {
    public enum Mode { DEPOSIT, WITHDRAW, SORT_CHEST }

    private static final int RADIUS = 16;

    private final Mode mode;
    private final BlockPos explicitPos;
    private final String filter;
    private final boolean keepEssentials;
    private final int wantCount;
    private final boolean foodOnly;

    private BlockPos targetPos;
    private int walkTicks;

    private ContainerTransferSkill(Mode mode, BlockPos explicitPos, String filter, boolean keepEssentials, int wantCount) {
        this(mode, explicitPos, filter, keepEssentials, wantCount, false);
    }

    private ContainerTransferSkill(Mode mode, BlockPos explicitPos, String filter, boolean keepEssentials, int wantCount, boolean foodOnly) {
        this.mode = mode;
        this.explicitPos = explicitPos == null ? null : explicitPos.immutable();
        this.filter = SkillRules.normalizeItemQuery(filter);
        this.keepEssentials = keepEssentials;
        this.wantCount = Math.max(1, wantCount);
        this.foodOnly = foodOnly;
    }

    public static ContainerTransferSkill deposit(String filter, boolean keepEssentials) {
        return new ContainerTransferSkill(Mode.DEPOSIT, null, filter, keepEssentials, 1);
    }

    public static ContainerTransferSkill depositAt(BlockPos pos, String filter, boolean keepEssentials) {
        return new ContainerTransferSkill(Mode.DEPOSIT, pos, filter, keepEssentials, 1);
    }

    public static ContainerTransferSkill withdraw(String filter, int wantCount) {
        return new ContainerTransferSkill(Mode.WITHDRAW, null, filter, true, wantCount);
    }

    public static ContainerTransferSkill withdrawAt(BlockPos pos, String filter, int wantCount) {
        return new ContainerTransferSkill(Mode.WITHDRAW, pos, filter, true, wantCount);
    }

    /** Takes up to {@code wantCount} safe food items (see {@link CompanionTools#isSafeFood}) from the chest at {@code pos}. */
    public static ContainerTransferSkill withdrawFoodAt(BlockPos pos, int wantCount) {
        return new ContainerTransferSkill(Mode.WITHDRAW, pos, "", true, wantCount, true);
    }

    public static ContainerTransferSkill sortChest(BlockPos pos) {
        return new ContainerTransferSkill(Mode.SORT_CHEST, pos, "", true, 1);
    }

    /** True when the container holds at least one safe food stack. */
    public static boolean containsSafeFood(Container c) {
        for (int i = 0; i < c.getContainerSize(); i++) {
            if (CompanionTools.isSafeFood(c.getItem(i))) return true;
        }
        return false;
    }

    @Override
    public String name() {
        return switch (mode) {
            case DEPOSIT -> "deposit";
            case WITHDRAW -> "withdraw";
            case SORT_CHEST -> "sort_chest";
        };
    }

    @Override
    public String statusLabel() {
        return switch (mode) {
            case DEPOSIT -> "Storing items";
            case WITHDRAW -> "Fetching supplies";
            case SORT_CHEST -> "Sorting chest";
        };
    }

    @Override
    public void start(ServerLevel level, CompanionEntity mob) {
        targetPos = explicitPos;
        walkTicks = 0;
    }

    @Override
    public void stop(ServerLevel level, CompanionEntity mob) {
        mob.getNavigation().stop();
    }

    @Override
    public SkillResult tick(ServerLevel level, CompanionEntity mob) {
        boolean auto = mob.isActiveSkillAutonomous();
        Container existing = targetPos == null ? null
                : (auto ? resolveIdleStorage(level, mob, targetPos) : resolveContainer(level, mob, targetPos));
        if (targetPos == null || existing == null) {
            if (explicitPos != null) return SkillResult.fail("no_chest");
            targetPos = findTargetContainer(level, mob);
            if (targetPos == null) {
                return SkillResult.fail(mode == Mode.WITHDRAW ? "item_not_found" : "no_chest");
            }
        }
        if (mob.getEyePosition().distanceToSqr(targetPos.getX() + 0.5, targetPos.getY() + 0.5, targetPos.getZ() + 0.5) > PlayerActor.BLOCK_REACH_SQ) {
            mob.getNavigation().moveTo(targetPos.getX() + 0.5, targetPos.getY(), targetPos.getZ() + 0.5, 1.1);
            if (++walkTicks > 180) return SkillResult.fail("no_chest");
            return SkillResult.running();
        }
        mob.getNavigation().stop();
        mob.companionLook().lookAt(MovementRules.LookPriority.ACTION, targetPos, 10);

        Container container = auto ? resolveIdleStorage(level, mob, targetPos) : resolveContainer(level, mob, targetPos);
        if (container == null) return SkillResult.fail("no_chest");
        if (auto && isContainerBusyOrPlayerNear(level, targetPos, IdleLifeRules.CHEST_PLAYER_NEAR_BLOCKS)) {
            return SkillResult.fail("player_busy");
        }

        McCompat.swing(mob, InteractionHand.MAIN_HAND, true);
        BlockEntity be = level.getBlockEntity(targetPos);
        SoundEvent openSound = be instanceof BarrelBlockEntity ? SoundEvents.BARREL_OPEN : SoundEvents.CHEST_OPEN;
        level.playSound(null, targetPos, openSound, SoundSource.BLOCKS, 0.5f, 1.0f);

        SkillResult result = switch (mode) {
            case DEPOSIT -> runDeposit(mob, container);
            case WITHDRAW -> runWithdraw(mob, container);
            case SORT_CHEST -> runSort(container);
        };

        if (result.succeeded()) {
            SoundEvent closeSound = be instanceof BarrelBlockEntity ? SoundEvents.BARREL_CLOSE : SoundEvents.CHEST_CLOSE;
            level.playSound(null, targetPos, closeSound, SoundSource.BLOCKS, 0.5f, 1.0f);
        }
        return result;
    }

    private SkillResult runDeposit(CompanionEntity mob, Container chest) {
        int keptFood = 0;
        int keptTorches = 0;
        int eligible = 0;
        int moved = 0;

        for (int i = 0; i < CompanionEntity.INV_SIZE; i++) {
            ItemStack stack = mob.storage().getItem(i);
            if (stack.isEmpty()) continue;
            String path = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
            boolean isTool = stack.has(DataComponents.TOOL);
            boolean isArmor = stack.has(DataComponents.EQUIPPABLE);
            boolean isFood = stack.has(DataComponents.FOOD);
            boolean isTorch = stack.is(Items.TORCH) || stack.is(Items.SOUL_TORCH);

            if (keepEssentials && SkillRules.shouldKeepInBag(path, isTool, isArmor, isFood, isTorch, keptFood, keptTorches)) {
                if (isFood) keptFood++;
                if (isTorch) keptTorches++;
                continue;
            }
            if (!filter.isBlank() && !path.contains(filter) && !SkillRules.matchesRecipeResult(path, filter)) {
                continue;
            }

            eligible += stack.getCount();
            ItemStack copy = stack.copy();
            ItemStack rest = insertIntoContainer(chest, copy);
            int delta = stack.getCount() - rest.getCount();
            if (delta > 0) {
                moved += delta;
                mob.storage().setItem(i, rest.isEmpty() ? ItemStack.EMPTY : rest);
            }
        }
        if (moved > 0) {
            chest.setChanged();
            mob.storage().setChanged();
            mob.refreshEquipment();
            return SkillResult.success("Stored " + moved + " items");
        }
        if (eligible == 0) return SkillResult.fail("nothing_to_deposit");
        return SkillResult.fail("chest_full");
    }

    private SkillResult runWithdraw(CompanionEntity mob, Container chest) {
        if (filter.isBlank() && !foodOnly) return SkillResult.fail("item_not_found");
        int moved = 0;
        boolean foundAny = false;
        for (int i = 0; i < chest.getContainerSize() && moved < wantCount; i++) {
            ItemStack slotStack = chest.getItem(i);
            if (slotStack.isEmpty()) continue;
            if (!matchesFilter(slotStack)) continue;
            foundAny = true;

            int takeLimit = Math.min(slotStack.getCount(), wantCount - moved);
            ItemStack take = slotStack.copyWithCount(takeLimit);
            ItemStack rest = mob.store(take);
            int accepted = takeLimit - rest.getCount();
            if (accepted > 0) {
                moved += accepted;
                slotStack.shrink(accepted);
                if (slotStack.isEmpty()) chest.setItem(i, ItemStack.EMPTY);
            }
        }
        if (moved > 0) {
            chest.setChanged();
            mob.storage().setChanged();
            mob.refreshEquipment();
            return SkillResult.success("Took " + moved + " items");
        }
        return foundAny ? SkillResult.fail("bag_full") : SkillResult.fail("item_not_found");
    }

    private SkillResult runSort(Container chest) {
        if (!ItemSorting.sortRange(chest, 0, chest.getContainerSize())) return SkillResult.fail("already_sorted");
        return SkillResult.success("Sorted chest");
    }

    private boolean matchesFilter(ItemStack stack) {
        if (foodOnly) return CompanionTools.isSafeFood(stack);
        if (filter.isBlank()) return true;
        String path = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
        return path.contains(filter) || SkillRules.matchesRecipeResult(path, filter);
    }

    private static ItemStack insertIntoContainer(Container container, ItemStack stack) {
        ItemStack rest = stack.copy();
        int size = container.getContainerSize();
        for (int i = 0; i < size && !rest.isEmpty(); i++) {
            ItemStack slot = container.getItem(i);
            if (!slot.isEmpty() && ItemStack.isSameItemSameComponents(slot, rest)) {
                int space = Math.min(slot.getMaxStackSize(), container.getMaxStackSize()) - slot.getCount();
                if (space > 0 && container.canPlaceItem(i, rest)) {
                    int move = Math.min(space, rest.getCount());
                    slot.grow(move);
                    rest.shrink(move);
                }
            }
        }
        for (int i = 0; i < size && !rest.isEmpty(); i++) {
            if (container.getItem(i).isEmpty() && container.canPlaceItem(i, rest)) {
                int move = Math.min(rest.getCount(), Math.min(rest.getMaxStackSize(), container.getMaxStackSize()));
                container.setItem(i, rest.split(move));
            }
        }
        return rest;
    }

    private BlockPos findTargetContainer(ServerLevel level, CompanionEntity mob) {
        BlockPos center = mob.blockPosition();
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.betweenClosed(
                center.offset(-RADIUS, -4, -RADIUS),
                center.offset(RADIUS, 4, RADIUS))) {
            Container c = resolveContainer(level, mob, p);
            if (c == null) continue;
            if (mode == Mode.WITHDRAW && !containsMatch(c)) continue;
            double d = mob.distanceToSqr(p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5);
            if (d < bestD) {
                bestD = d;
                best = p.immutable();
            }
        }
        return best;
    }

    private boolean containsMatch(Container c) {
        for (int i = 0; i < c.getContainerSize(); i++) {
            ItemStack st = c.getItem(i);
            if (!st.isEmpty() && matchesFilter(st)) return true;
        }
        return false;
    }

    public static BlockPos canonicalStoragePos(ServerLevel level, BlockPos pos) {
        if (pos == null || level == null) return null;
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof ChestBlock && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            BlockPos other = pos.relative(ChestBlock.getConnectedDirection(state));
            return pos.compareTo(other) <= 0 ? pos.immutable() : other.immutable();
        }
        return pos.immutable();
    }

    public static Container resolveIdleStorage(ServerLevel level, CompanionEntity mob, BlockPos pos) {
        if (level == null || pos == null || !CompanionProtection.canModify(level, mob, pos)) return null;
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof ChestBlock cb) {
            if (state.getBlock() instanceof TrappedChestBlock) return null;
            if (ChestBlock.isChestBlockedAt(level, pos)) return null;
            if (state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
                BlockPos other = pos.relative(ChestBlock.getConnectedDirection(state));
                if (!CompanionProtection.canModify(level, mob, other) || ChestBlock.isChestBlockedAt(level, other)) {
                    return null;
                }
            }
            return ChestBlock.getContainer(cb, state, level, pos, false);
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof BarrelBlockEntity barrel) return barrel;
        return null;
    }

    public static boolean isContainerBusyOrPlayerNear(ServerLevel level, BlockPos pos, double playerRadius) {
        if (level == null || pos == null) return true;
        if (!level.getEntitiesOfClass(
                Player.class,
                new AABB(pos).inflate(playerRadius),
                p -> p.isAlive() && !p.isSpectator()).isEmpty()) {
            return true;
        }
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof ChestBlock) {
            if (ChestBlockEntity.getOpenCount(level, pos) > 0) return true;
            if (state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
                BlockPos other = pos.relative(ChestBlock.getConnectedDirection(state));
                if (!level.getEntitiesOfClass(
                        Player.class,
                        new AABB(other).inflate(playerRadius),
                        p -> p.isAlive() && !p.isSpectator()).isEmpty()) {
                    return true;
                }
                if (ChestBlockEntity.getOpenCount(level, other) > 0) return true;
            }
        }
        return false;
    }

    public static boolean hasSpaceForAny(Container c) {
        if (c == null) return false;
        for (int i = 0; i < c.getContainerSize(); i++) {
            if (c.getItem(i).isEmpty()) return true;
        }
        return false;
    }

    public static Container resolveContainer(ServerLevel level, CompanionEntity mob, BlockPos pos) {
        if (pos == null || !CompanionProtection.canModify(level, mob, pos)) return null;
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof ChestBlock cb) {
            if (ChestBlock.isChestBlockedAt(level, pos)) return null;
            return ChestBlock.getContainer(cb, state, level, pos, false);
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof AbstractFurnaceBlockEntity) return null;
        if (be instanceof Container c) return c;
        return null;
    }
}
