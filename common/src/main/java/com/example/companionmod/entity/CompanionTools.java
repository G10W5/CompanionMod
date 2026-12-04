package com.example.companionmod.entity;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.level.block.state.BlockState;

/** Tool, weapon, and food selection across the 41-slot player inventory layout. */
public final class CompanionTools {
    public enum Kind {
        PICKAXE("_pickaxe"),
        AXE("_axe"),
        SHOVEL("_shovel"),
        SWORD("_sword");

        private final String suffix;

        Kind(String suffix) {
            this.suffix = suffix;
        }
    }

    private CompanionTools() {}

    public static String itemId(ItemStack stack) {
        return stack.isEmpty() ? "" : BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    public static Kind kindOf(ItemStack stack) {
        String path = itemId(stack);
        for (Kind kind : Kind.values()) {
            if (path.endsWith(kind.suffix)) return kind;
        }
        return null;
    }

    public static boolean isDedicatedTool(ItemStack stack) {
        return kindOf(stack) != null;
    }

    public static Kind preferredKind(BlockState state) {
        if (state.is(BlockTags.MINEABLE_WITH_PICKAXE)) return Kind.PICKAXE;
        if (state.is(BlockTags.MINEABLE_WITH_AXE)) return Kind.AXE;
        if (state.is(BlockTags.MINEABLE_WITH_SHOVEL)) return Kind.SHOVEL;
        return null;
    }

    /** Searches hotbar (0..8) and main inventory (9..35) for the fastest tool for {@code state}. */
    public static int bestToolIndex(Container inventory, BlockState state) {
        Kind preferred = preferredKind(state);
        int best = -1;
        double bestScore = 0;
        int limit = Math.min(CompanionEntity.INV_SIZE, inventory.getContainerSize());
        for (int i = 0; i < limit; i++) {
            ItemStack stack = inventory.getItem(i);
            Kind kind = kindOf(stack);
            if (kind == null) continue;
            float speed = Math.max(1.0F, stack.getDestroySpeed(state));
            double score = speed * (kind == preferred ? 1000.0 : 1.0);
            if (i < CompanionEntity.HOTBAR_SIZE) score += 0.01;
            if (score > bestScore) {
                bestScore = score;
                best = i;
            }
        }
        return best;
    }

    /**
     * Picks the best melee weapon across hotbar (0..8) and main inventory (9..35):
     * prefers highest damage swords first, then highest damage axes/weapons, then any hotbar item.
     */
    public static int bestSwordIndex(Container inventory) {
        int limit = Math.min(CompanionEntity.INV_SIZE, inventory.getContainerSize());
        int best = -1;
        double bestScore = -1.0;
        for (int i = 0; i < limit; i++) {
            ItemStack stack = inventory.getItem(i);
            if (stack.isEmpty()) continue;
            Kind kind = kindOf(stack);
            if (kind != Kind.SWORD && kind != Kind.AXE) continue;
            ItemAttributeModifiers mods = stack.get(DataComponents.ATTRIBUTE_MODIFIERS);
            double dmg = mods != null ? mods.compute(Attributes.ATTACK_DAMAGE, 0.0, EquipmentSlot.MAINHAND) : 0.0;
            double score = (kind == Kind.SWORD ? 1000.0 : 100.0) + dmg + (i < CompanionEntity.HOTBAR_SIZE ? 0.01 : 0.0);
            if (score > bestScore) {
                bestScore = score;
                best = i;
            }
        }
        if (best >= 0) return best;
        int hotbarLimit = Math.min(CompanionEntity.HOTBAR_SIZE, inventory.getContainerSize());
        for (int i = 0; i < hotbarLimit; i++) {
            if (!inventory.getItem(i).isEmpty()) return i;
        }
        return -1;
    }

    /** Finds the best edible food across hotbar, main inventory, and offhand. */
    public static int bestFoodIndex(Container inventory, boolean allowRisky) {
        int best = -1;
        double bestScore = -1.0;
        int limit = Math.min(CompanionEntity.INV_SIZE, inventory.getContainerSize());
        for (int i = 0; i < limit; i++) {
            double score = foodScore(inventory.getItem(i), allowRisky, i < CompanionEntity.HOTBAR_SIZE);
            if (score > bestScore) { bestScore = score; best = i; }
        }
        if (CompanionEntity.OFFHAND_SLOT < inventory.getContainerSize()) {
            double score = foodScore(inventory.getItem(CompanionEntity.OFFHAND_SLOT), allowRisky, true);
            if (score > bestScore) { bestScore = score; best = CompanionEntity.OFFHAND_SLOT; }
        }
        return best;
    }

    /** Real, non-risky food (no rotten flesh / spider eye / pufferfish / poisonous potato / chorus fruit). */
    public static boolean isSafeFood(ItemStack stack) {
        return foodScore(stack, false, false) > 0.0;
    }

    private static double foodScore(ItemStack stack, boolean allowRisky, boolean quickSlot) {
        if (stack.isEmpty()) return -1.0;
        FoodProperties food = stack.get(DataComponents.FOOD);
        if (food == null || stack.get(DataComponents.CONSUMABLE) == null) return -1.0;
        Item item = stack.getItem();
        if (!allowRisky && (item == Items.ROTTEN_FLESH || item == Items.SPIDER_EYE
                || item == Items.PUFFERFISH || item == Items.POISONOUS_POTATO || item == Items.CHORUS_FRUIT)) {
            return -1.0;
        }
        return food.nutrition() + food.saturation() + (quickSlot ? 0.01 : 0.0);
    }
}
