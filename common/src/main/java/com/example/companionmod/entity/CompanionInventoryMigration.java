package com.example.companionmod.entity;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure-Java slot layout and lossless save migration from the legacy 35-slot (or 26-slot)
 * companion bag to the standard 41-slot player inventory layout:
 * <ul>
 *   <li>{@code 0..8}: hotbar (9 slots; slot 0..8 is selectable as the main hand)</li>
 *   <li>{@code 9..35}: main inventory (27 slots)</li>
 *   <li>{@code 36..39}: armor (head, chest, legs, feet)</li>
 *   <li>{@code 40}: offhand</li>
 * </ul>
 */
public final class CompanionInventoryMigration {
    public static final int HOTBAR_START = 0, HOTBAR_SIZE = 9;
    public static final int MAIN_START = 9, MAIN_SIZE = 27;
    public static final int INV_SIZE = 36;
    public static final int ARMOR_START = 36, ARMOR_SIZE = 4;
    public static final int OFFHAND_SLOT = 40;
    public static final int SIZE = 41;
    public static final int CURRENT_VERSION = 2;

    public static final int LEGACY_ARMOR_START = 0;
    public static final int LEGACY_TOOL_START = 4;
    public static final int LEGACY_MAIN_START = 8;

    private CompanionInventoryMigration() {}

    /**
     * Migrates a saved item list into the 41-slot player layout without dropping or overwriting items.
     * Version {@code >= 2} copies slots directly; older saves map armor {@code 0..3 -> 36..39},
     * tools {@code 4..7 -> 0..3}, and main storage {@code 8..34 -> 9..35}.
     */
    public static <T> List<T> migrate(List<T> oldItems, int savedVersion, T empty) {
        List<T> out = new ArrayList<>(SIZE);
        for (int i = 0; i < SIZE; i++) out.add(empty);
        if (oldItems == null || oldItems.isEmpty()) return out;

        if (savedVersion >= CURRENT_VERSION) {
            int limit = Math.min(oldItems.size(), SIZE);
            for (int i = 0; i < limit; i++) {
                T item = oldItems.get(i);
                if (item != null) out.set(i, item);
            }
            return out;
        }

        // Legacy layout (v1): 0..3 armor, 4..7 tools, 8..34 main storage (or 8..25 for older 26-slot saves).
        int armorLimit = Math.min(4, oldItems.size());
        for (int i = 0; i < armorLimit; i++) {
            T item = oldItems.get(LEGACY_ARMOR_START + i);
            if (item != null) out.set(ARMOR_START + i, item);
        }
        int toolLimit = Math.min(LEGACY_TOOL_START + 4, oldItems.size());
        for (int i = LEGACY_TOOL_START; i < toolLimit; i++) {
            T item = oldItems.get(i);
            if (item != null) out.set(HOTBAR_START + (i - LEGACY_TOOL_START), item);
        }
        int mainLimit = Math.min(LEGACY_MAIN_START + MAIN_SIZE, oldItems.size());
        for (int i = LEGACY_MAIN_START; i < mainLimit; i++) {
            T item = oldItems.get(i);
            if (item != null) out.set(MAIN_START + (i - LEGACY_MAIN_START), item);
        }
        return out;
    }
}
