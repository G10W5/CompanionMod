package com.example.companionmod.entity.skill;

import com.example.companionmod.compat.McCompat;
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
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Crafts items using real Minecraft {@link CraftingRecipe} definitions from {@code RecipeManager}.
 * Hand-crafts 2x2 recipes anywhere and walks to a nearby crafting table for 3x3 recipes.
 */
public class CraftSkill implements CompanionSkill {
    private static final int SEARCH_RADIUS = 16;

    private final String query;
    private final int wantCount;

    private BlockPos tablePos;
    private int scanCooldown;
    private int walkTicks;

    public CraftSkill(String query, int count) {
        this.query = SkillRules.normalizeItemQuery(query);
        this.wantCount = Math.max(1, Math.min(64, count));
    }

    @Override
    public String name() {
        return "craft";
    }

    @Override
    public String statusLabel() {
        return query.isBlank() ? "Crafting" : "Crafting " + query.replace('_', ' ');
    }

    @Override
    public void start(ServerLevel level, CompanionEntity mob) {
        tablePos = null;
        scanCooldown = 0;
        walkTicks = 0;
    }

    @Override
    public void stop(ServerLevel level, CompanionEntity mob) {
        mob.getNavigation().stop();
    }

    @Override
    public SkillResult tick(ServerLevel level, CompanionEntity mob) {
        if (query.isBlank()) return SkillResult.fail("unknown_recipe");

        Selection selection = selectRecipe(level, mob);
        if (!selection.foundAnyRecipe()) return SkillResult.fail("unknown_recipe");
        if (selection.plan() == null) return SkillResult.fail("missing_ingredients");

        CraftPlan plan = selection.plan();
        if (!plan.handCraftable()) {
            if (tablePos == null || !level.getBlockState(tablePos).is(Blocks.CRAFTING_TABLE)) {
                if (--scanCooldown > 0) return SkillResult.running();
                scanCooldown = 20;
                tablePos = findCraftingTable(level, mob);
                if (tablePos == null) return SkillResult.fail("need_crafting_table");
            }
            if (mob.getEyePosition().distanceToSqr(tablePos.getX() + 0.5, tablePos.getY() + 0.5, tablePos.getZ() + 0.5) > PlayerActor.BLOCK_REACH_SQ) {
                mob.getNavigation().moveTo(tablePos.getX() + 0.5, tablePos.getY(), tablePos.getZ() + 0.5, 1.1);
                if (++walkTicks > 160) return SkillResult.fail("need_crafting_table");
                return SkillResult.running();
            }
            mob.getNavigation().stop();
            mob.companionLook().lookAt(MovementRules.LookPriority.ACTION, tablePos, 10);
        }

        int craftedTotal = 0;
        String resultName = "";
        for (int iter = 0; iter < 64 && craftedTotal < wantCount; iter++) {
            CraftPlan nextPlan = buildPlanForRecipe(mob, plan.recipe());
            if (nextPlan == null) break;
            if (!nextPlan.recipe().matches(nextPlan.input(), level)) break;

            for (int slot : nextPlan.consumedSlots()) {
                mob.storage().removeItem(slot, 1);
            }
            for (ItemStack rem : nextPlan.recipe().getRemainingItems(nextPlan.input())) {
                if (!rem.isEmpty()) storeOrDrop(level, mob, rem.copy());
            }
            ItemStack out = nextPlan.recipe().assemble(nextPlan.input());
            if (out.isEmpty()) break;
            resultName = out.getHoverName().getString();
            craftedTotal += out.getCount();
            storeOrDrop(level, mob, out.copy());
        }

        if (craftedTotal <= 0) return SkillResult.fail("missing_ingredients");

        mob.storage().setChanged();
        mob.refreshEquipment();
        McCompat.swing(mob, InteractionHand.MAIN_HAND, true);
        level.playSound(null, mob.blockPosition(), SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.PLAYERS, 0.7f, 1.0f);
        return SkillResult.success("Crafted " + craftedTotal + " " + resultName);
    }

    private record CraftPlan(CraftingRecipe recipe, CraftingInput input, List<Integer> consumedSlots, boolean handCraftable) {}
    private record Selection(boolean foundAnyRecipe, CraftPlan plan) {}

    private Selection selectRecipe(ServerLevel level, CompanionEntity mob) {
        boolean anyMatch = false;
        for (RecipeHolder<?> holder : level.recipeAccess().getRecipes()) {
            if (!(holder.value() instanceof CraftingRecipe cr)) continue;
            if (cr.isSpecial() || cr.placementInfo().isImpossibleToPlace()) continue;
            if (!(cr instanceof ShapedRecipe || cr instanceof ShapelessRecipe)) continue;

            ItemStack preview = cr.assemble(CraftingInput.EMPTY);
            if (preview.isEmpty()) continue;
            String resPath = BuiltInRegistries.ITEM.getKey(preview.getItem()).getPath();
            if (!SkillRules.matchesRecipeResult(resPath, query)) continue;
            anyMatch = true;

            CraftPlan plan = buildPlanForRecipe(mob, cr);
            if (plan != null) return new Selection(true, plan);
        }
        return new Selection(anyMatch, null);
    }

    private static CraftPlan buildPlanForRecipe(CompanionEntity mob, CraftingRecipe cr) {
        int[] avail = new int[CompanionEntity.INV_SIZE];
        for (int i = 0; i < CompanionEntity.INV_SIZE; i++) {
            avail[i] = mob.storage().getItem(i).getCount();
        }
        if (cr instanceof ShapedRecipe sr) {
            int w = sr.getWidth();
            int h = sr.getHeight();
            List<Optional<Ingredient>> gridIngs = sr.getIngredients();
            List<ItemStack> grid = new ArrayList<>(w * h);
            List<Integer> consumed = new ArrayList<>();
            for (int idx = 0; idx < w * h; idx++) {
                Optional<Ingredient> opt = idx < gridIngs.size() ? gridIngs.get(idx) : Optional.empty();
                if (opt.isEmpty() || opt.get().isEmpty()) {
                    grid.add(ItemStack.EMPTY);
                } else {
                    int slot = findMatchingSlot(mob, avail, opt.get());
                    if (slot < 0) return null;
                    avail[slot]--;
                    consumed.add(slot);
                    grid.add(mob.storage().getItem(slot).copyWithCount(1));
                }
            }
            if (consumed.isEmpty()) return null;
            boolean hand = SkillRules.canHandCraft(w, h, consumed.size(), true);
            return new CraftPlan(cr, CraftingInput.of(w, h, grid), consumed, hand);
        }
        if (cr instanceof ShapelessRecipe sr) {
            List<Ingredient> ings = sr.placementInfo().ingredients();
            if (ings.isEmpty()) return null;
            List<ItemStack> flat = new ArrayList<>(ings.size());
            List<Integer> consumed = new ArrayList<>(ings.size());
            for (Ingredient ing : ings) {
                int slot = findMatchingSlot(mob, avail, ing);
                if (slot < 0) return null;
                avail[slot]--;
                consumed.add(slot);
                flat.add(mob.storage().getItem(slot).copyWithCount(1));
            }
            boolean hand = SkillRules.canHandCraft(flat.size(), 1, flat.size(), false);
            return new CraftPlan(cr, CraftingInput.of(flat.size(), 1, flat), consumed, hand);
        }
        return null;
    }

    private static int findMatchingSlot(CompanionEntity mob, int[] avail, Ingredient ing) {
        for (int i = 0; i < CompanionEntity.INV_SIZE; i++) {
            if (avail[i] <= 0) continue;
            ItemStack st = mob.storage().getItem(i);
            if (!st.isEmpty() && ing.test(st)) return i;
        }
        return -1;
    }

    private static BlockPos findCraftingTable(ServerLevel level, CompanionEntity mob) {
        BlockPos center = mob.blockPosition();
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.betweenClosed(
                center.offset(-SEARCH_RADIUS, -4, -SEARCH_RADIUS),
                center.offset(SEARCH_RADIUS, 4, SEARCH_RADIUS))) {
            if (!level.getBlockState(p).is(Blocks.CRAFTING_TABLE)) continue;
            if (!CompanionProtection.canModify(level, mob, p)) continue;
            double d = mob.distanceToSqr(p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5);
            if (d < bestD) {
                bestD = d;
                best = p.immutable();
            }
        }
        return best;
    }

    private static void storeOrDrop(ServerLevel level, CompanionEntity mob, ItemStack stack) {
        ItemStack rest = mob.store(stack);
        if (!rest.isEmpty()) {
            Containers.dropItemStack(level, mob.getX(), mob.getY() + 0.5, mob.getZ(), rest);
        }
    }
}
