package com.example.companionmod.entity.skill;

import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.CompanionProtection;
import com.example.companionmod.entity.actor.PlayerActor;
import com.example.companionmod.entity.movement.MovementRules;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlastFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.FuelValues;
import net.minecraft.world.level.block.entity.SmokerBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/**
 * Loads smeltable ores/food and prioritized fuel into a nearby furnace, blast furnace, or smoker,
 * and collects finished outputs back into the companion's bag.
 */
public class SmeltSkill implements CompanionSkill {
    private static final int RADIUS = 16;
    private static final int SLOT_INPUT = 0;
    private static final int SLOT_FUEL = 1;
    private static final int SLOT_RESULT = 2;

    private final String filter;
    private final BlockPos explicitFurnace;
    private final boolean idleMode;
    private BlockPos furnacePos;
    private int walkTicks;

    public SmeltSkill(String itemFilter) {
        this(itemFilter, null);
    }

    public SmeltSkill(String itemFilter, BlockPos explicitFurnace) {
        this(itemFilter, explicitFurnace, false);
    }

    private SmeltSkill(String itemFilter, BlockPos explicitFurnace, boolean idleMode) {
        this.filter = SkillRules.normalizeItemQuery(itemFilter);
        this.explicitFurnace = explicitFurnace == null ? null : explicitFurnace.immutable();
        this.idleMode = idleMode;
    }

    /**
     * Idle-life chore at a furnace the brain already picked inside the stay leash: collects finished
     * output and only loads whitelisted ores / raw food ({@link SkillRules#isIdleSmeltCandidate}).
     */
    public static SmeltSkill idle(BlockPos furnace) {
        return new SmeltSkill("", furnace, true);
    }

    @Override
    public String name() {
        return "smelt";
    }

    @Override
    public String statusLabel() {
        return "Smelting";
    }

    @Override
    public void start(ServerLevel level, CompanionEntity mob) {
        furnacePos = explicitFurnace;
        walkTicks = 0;
    }

    @Override
    public void stop(ServerLevel level, CompanionEntity mob) {
        mob.getNavigation().stop();
    }

    @Override
    public SkillResult tick(ServerLevel level, CompanionEntity mob) {
        if (furnacePos == null || !(level.getBlockEntity(furnacePos) instanceof AbstractFurnaceBlockEntity)) {
            if (explicitFurnace != null) return SkillResult.fail("no_furnace");
            furnacePos = findFurnace(level, mob);
            if (furnacePos == null) return SkillResult.fail("no_furnace");
        }
        if (mob.getEyePosition().distanceToSqr(furnacePos.getX() + 0.5, furnacePos.getY() + 0.5, furnacePos.getZ() + 0.5) > PlayerActor.BLOCK_REACH_SQ) {
            mob.getNavigation().moveTo(furnacePos.getX() + 0.5, furnacePos.getY(), furnacePos.getZ() + 0.5, 1.1);
            if (++walkTicks > 180) return SkillResult.fail("no_furnace");
            return SkillResult.running();
        }
        mob.getNavigation().stop();
        mob.companionLook().lookAt(MovementRules.LookPriority.ACTION, furnacePos, 10);

        BlockEntity be = level.getBlockEntity(furnacePos);
        if (!(be instanceof AbstractFurnaceBlockEntity furnace) || !CompanionProtection.canModify(level, mob, furnacePos)) {
            return SkillResult.fail("no_furnace");
        }

        RecipeType<? extends AbstractCookingRecipe> cookType = cookTypeFor(furnace);
        int pulled = 0;
        ItemStack result = furnace.getItem(SLOT_RESULT);
        if (!result.isEmpty()) {
            ItemStack copy = result.copy();
            ItemStack rest = mob.store(copy);
            pulled = copy.getCount() - rest.getCount();
            if (idleMode) {
                furnace.setItem(SLOT_RESULT, rest.isEmpty() ? ItemStack.EMPTY : rest);
            } else {
                furnace.setItem(SLOT_RESULT, ItemStack.EMPTY);
                pulled = copy.getCount();
                if (!rest.isEmpty()) {
                    Containers.dropItemStack(level, mob.getX(), mob.getY() + 0.5, mob.getZ(), rest);
                }
            }
        }

        boolean alreadyLit = level.getBlockState(furnacePos).getOptionalValue(BlockStateProperties.LIT).orElse(false);
        boolean hasFuel = !furnace.getItem(SLOT_FUEL).isEmpty() || findBestFuelSlot(level, mob, furnace, ItemStack.EMPTY) >= 0;

        int loadedInput = 0;
        ItemStack curInput = furnace.getItem(SLOT_INPUT);
        int bagInputSlot = (!idleMode || alreadyLit || hasFuel)
                ? findSmeltableSlot(level, mob, cookType, curInput)
                : -1;
        if (bagInputSlot >= 0) {
            ItemStack src = mob.storage().getItem(bagInputSlot);
            if (curInput.isEmpty()) {
                furnace.setItem(SLOT_INPUT, src.copy());
                mob.storage().setItem(bagInputSlot, ItemStack.EMPTY);
                loadedInput = src.getCount();
            } else if (ItemStack.isSameItemSameComponents(curInput, src)) {
                int space = curInput.getMaxStackSize() - curInput.getCount();
                if (space > 0) {
                    int move = Math.min(space, src.getCount());
                    curInput.grow(move);
                    src.shrink(move);
                    if (src.isEmpty()) mob.storage().setItem(bagInputSlot, ItemStack.EMPTY);
                    loadedInput = move;
                }
            }
        }

        int loadedFuel = 0;
        ItemStack nowInput = furnace.getItem(SLOT_INPUT);
        if (!nowInput.isEmpty()) {
            ItemStack curFuel = furnace.getItem(SLOT_FUEL);
            if (curFuel.isEmpty() || curFuel.getCount() < 4) {
                int fuelSlot = findBestFuelSlot(level, mob, furnace, curFuel);
                if (fuelSlot >= 0) {
                    ItemStack fuelSrc = mob.storage().getItem(fuelSlot);
                    if (curFuel.isEmpty()) {
                        int want = Math.min(fuelSrc.getCount(), Math.min(8, fuelSrc.getMaxStackSize()));
                        furnace.setItem(SLOT_FUEL, fuelSrc.split(want));
                        if (fuelSrc.isEmpty()) mob.storage().setItem(fuelSlot, ItemStack.EMPTY);
                        loadedFuel = want;
                    } else if (ItemStack.isSameItemSameComponents(curFuel, fuelSrc)) {
                        int want = Math.min(fuelSrc.getCount(), Math.min(8 - curFuel.getCount(), curFuel.getMaxStackSize() - curFuel.getCount()));
                        if (want > 0) {
                            curFuel.grow(want);
                            fuelSrc.shrink(want);
                            if (fuelSrc.isEmpty()) mob.storage().setItem(fuelSlot, ItemStack.EMPTY);
                            loadedFuel = want;
                        }
                    }
                }
            }
        }

        if (pulled > 0 || loadedInput > 0 || loadedFuel > 0) {
            furnace.setChanged();
            mob.storage().setChanged();
            mob.refreshEquipment();
            mob.swing(InteractionHand.MAIN_HAND, true);
            level.playSound(null, furnacePos, SoundEvents.FURNACE_FIRE_CRACKLE, SoundSource.BLOCKS, 0.7f, 1.0f);
        }

        boolean lit = level.getBlockState(furnacePos).getOptionalValue(BlockStateProperties.LIT).orElse(false);
        if (!nowInput.isEmpty() && furnace.getItem(SLOT_FUEL).isEmpty() && !lit && pulled == 0) {
            return SkillResult.fail("no_fuel");
        }
        if (pulled > 0 || loadedInput > 0 || loadedFuel > 0) {
            if (loadedInput > 0 && pulled > 0) return SkillResult.success("Collected and loaded furnace");
            if (pulled > 0) return SkillResult.success("Collected " + pulled + " smelted items");
            if (loadedInput > 0) return SkillResult.success("Loaded " + loadedInput + " items into furnace");
            return SkillResult.success("Refueled furnace");
        }
        if (!nowInput.isEmpty()) {
            return SkillResult.fail("furnace_busy");
        }
        return SkillResult.fail("nothing_to_smelt");
    }

    public static int furnaceKind(AbstractFurnaceBlockEntity furnace) {
        if (furnace instanceof BlastFurnaceBlockEntity) return 1;
        if (furnace instanceof SmokerBlockEntity) return 2;
        return 0;
    }

    public static boolean hasFuelFor(ServerLevel level, CompanionEntity mob, AbstractFurnaceBlockEntity furnace) {
        return !furnace.getItem(SLOT_FUEL).isEmpty() || findBestFuelSlot(level, mob, furnace, ItemStack.EMPTY) >= 0;
    }

    private static RecipeType<? extends AbstractCookingRecipe> cookTypeFor(AbstractFurnaceBlockEntity furnace) {
        if (furnace instanceof BlastFurnaceBlockEntity) return RecipeType.BLASTING;
        if (furnace instanceof SmokerBlockEntity) return RecipeType.SMOKING;
        return RecipeType.SMELTING;
    }

    private int findSmeltableSlot(
            ServerLevel level,
            CompanionEntity mob,
            RecipeType<? extends AbstractCookingRecipe> cookType,
            ItemStack curInput) {
        int best = -1;
        int bestScore = Integer.MAX_VALUE;
        for (int i = 0; i < CompanionEntity.INV_SIZE; i++) {
            ItemStack st = mob.storage().getItem(i);
            if (st.isEmpty()) continue;
            if (!curInput.isEmpty() && !ItemStack.isSameItemSameComponents(curInput, st)) continue;
            String path = BuiltInRegistries.ITEM.getKey(st.getItem()).getPath();
            if (!filter.isBlank() && !path.contains(filter) && !SkillRules.matchesRecipeResult(path, filter)) continue;
            if (idleMode && !SkillRules.isIdleSmeltCandidate(path)) continue;
            boolean smeltable = level.recipeAccess()
                    .getRecipeFor(cookType, new SingleRecipeInput(st.copyWithCount(1)), level)
                    .isPresent();
            if (!smeltable) continue;
            int score = (path.endsWith("_ore") || path.startsWith("raw_")) ? 0 : 1;
            if (score < bestScore) {
                bestScore = score;
                best = i;
            }
        }
        return best;
    }

    private static int findBestFuelSlot(
            ServerLevel level,
            CompanionEntity mob,
            AbstractFurnaceBlockEntity furnace,
            ItemStack curFuel) {
        FuelValues fuels = level.fuelValues();
        int best = -1;
        int bestPriority = Integer.MAX_VALUE;
        for (int i = 0; i < CompanionEntity.INV_SIZE; i++) {
            ItemStack st = mob.storage().getItem(i);
            if (st.isEmpty()) continue;
            if (!curFuel.isEmpty() && !ItemStack.isSameItemSameComponents(curFuel, st)) continue;
            if (!fuels.isFuel(st) || !furnace.canPlaceItem(SLOT_FUEL, st)) continue;
            String path = BuiltInRegistries.ITEM.getKey(st.getItem()).getPath();
            int pri = SkillRules.fuelPriority(path);
            if (pri < 0) continue;
            if (pri < bestPriority) {
                bestPriority = pri;
                best = i;
            }
        }
        return best;
    }

    private BlockPos findFurnace(ServerLevel level, CompanionEntity mob) {
        BlockPos center = mob.blockPosition();
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.betweenClosed(
                center.offset(-RADIUS, -4, -RADIUS),
                center.offset(RADIUS, 4, RADIUS))) {
            if (!(level.getBlockEntity(p) instanceof AbstractFurnaceBlockEntity)) continue;
            if (!CompanionProtection.canModify(level, mob, p)) continue;
            double d = mob.distanceToSqr(p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5);
            if (d < bestD) {
                bestD = d;
                best = p.immutable();
            }
        }
        return best;
    }
}
