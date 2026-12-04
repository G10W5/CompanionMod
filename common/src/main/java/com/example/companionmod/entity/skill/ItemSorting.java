package com.example.companionmod.entity.skill;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * {@link ItemStack} adapter over the pure-Java {@link SkillRules#mergeAndSort} / {@link SkillRules#isLayoutSorted}
 * helpers. Shared by chest sorting, bag sorting and the idle-life "is this chest messy?" check.
 */
public final class ItemSorting {
    public static final Comparator<ItemStack> ORDER = (a, b) -> {
        String pathA = path(a);
        String pathB = path(b);
        int catA = SkillRules.itemCategoryOrder(pathA, a.has(DataComponents.TOOL), a.has(DataComponents.EQUIPPABLE), a.has(DataComponents.FOOD));
        int catB = SkillRules.itemCategoryOrder(pathB, b.has(DataComponents.TOOL), b.has(DataComponents.EQUIPPABLE), b.has(DataComponents.FOOD));
        return SkillRules.compareSortKeys(catA, pathA, a.getCount(), catB, pathB, b.getCount());
    };

    private ItemSorting() {}

    public static String path(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
    }

    /** Snapshot of {@code container} slots {@code [from, from + size)} (copies, never live stacks). */
    public static List<ItemStack> snapshot(Container container, int from, int size) {
        int end = Math.min(container.getContainerSize(), from + size);
        List<ItemStack> out = new ArrayList<>(Math.max(0, end - from));
        for (int i = from; i < end; i++) out.add(container.getItem(i).copy());
        return out;
    }

    public static List<ItemStack> sortedLayout(List<ItemStack> stacks, int maxPerSlot) {
        return SkillRules.mergeAndSort(
                stacks,
                ItemStack::isEmpty,
                ItemStack::isSameItemSameComponents,
                ItemStack::getCount,
                s -> Math.min(s.getMaxStackSize(), Math.max(1, maxPerSlot)),
                (s, n) -> s.copyWithCount(n),
                ORDER);
    }

    public static boolean isSorted(List<ItemStack> current, List<ItemStack> sorted) {
        return SkillRules.isLayoutSorted(current, sorted, ItemStack::isEmpty, ItemStack::matches);
    }

    /** True when the slot range is non-empty and not already in merged + sorted order. */
    public static boolean needsSort(Container container, int from, int size) {
        List<ItemStack> cur = snapshot(container, from, size);
        List<ItemStack> sorted = sortedLayout(cur, container.getMaxStackSize());
        if (sorted.isEmpty()) return false;
        return !isSorted(cur, sorted);
    }

    /**
     * Rewrites slots {@code [from, from + size)} into merged + sorted order.
     * Returns {@code false} (and touches nothing) if the range was already sorted or would not fit.
     */
    public static boolean sortRange(Container container, int from, int size) {
        int end = Math.min(container.getContainerSize(), from + size);
        List<ItemStack> cur = snapshot(container, from, end - from);
        List<ItemStack> sorted = sortedLayout(cur, container.getMaxStackSize());
        if (sorted.isEmpty() || sorted.size() > cur.size() || isSorted(cur, sorted)) return false;
        for (int i = from; i < end; i++) {
            int k = i - from;
            container.setItem(i, k < sorted.size() ? sorted.get(k) : ItemStack.EMPTY);
        }
        container.setChanged();
        return true;
    }
}
