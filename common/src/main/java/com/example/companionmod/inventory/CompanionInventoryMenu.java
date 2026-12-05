package com.example.companionmod.inventory;

import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.CompanionTools;
import com.example.companionmod.registry.ModContent;
import com.example.companionmod.world.MultiplayerRules;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.equipment.Equippable;

/**
 * The companion's 41-slot player-layout inventory: 4 armor slots, 1 offhand slot, 27 main inventory
 * slots, and 9 hotbar slots, followed by the viewing player's own 36 slots.
 *
 * <p>Menu slot indices: {@code 0..3} armor, {@code 4} offhand, {@code 5..31} main, {@code 32..40}
 * hotbar, {@code 41..76} player inventory.</p>
 */
public class CompanionInventoryMenu extends AbstractContainerMenu {
    public static final int SIZE = CompanionEntity.SIZE;          // 41
    private static final int MENU_ARMOR_START = 0;
    private static final int MENU_OFFHAND_SLOT = 4;
    private static final int MENU_MAIN_START = 5;
    private static final int MENU_HOTBAR_START = 32;
    private static final int PLAYER_SLOTS = 36;

    private final Container storage;
    private final CompanionEntity companion;   // null on the client

    /** Server side: opens the companion's live container. */
    public CompanionInventoryMenu(int id, Inventory playerInventory, CompanionEntity companion) {
        this(id, playerInventory, companion.storage(), companion);
    }

    /** Client side (called from the MenuType supplier): shadow container filled by slot sync. */
    public CompanionInventoryMenu(int id, Inventory playerInventory) {
        this(id, playerInventory, new SimpleContainer(SIZE), null);
    }

    private CompanionInventoryMenu(int id, Inventory playerInventory, Container storage, CompanionEntity companion) {
        super(ModContent.COMPANION_INV_MENU, id);
        this.storage = storage;
        this.companion = companion;

        // Row 1 (y 26): armor [36..39] + gap + offhand [40]
        for (int i = 0; i < 4; i++) {
            addSlot(new ArmorSlot(storage, CompanionEntity.ARMOR_START + i, 8 + i * 18, 26, CompanionEntity.ARMOR_SLOTS[i]));
        }
        addSlot(new Slot(storage, CompanionEntity.OFFHAND_SLOT, 152, 26));

        // Rows 2-4 (y 53, 71, 89): main inventory [9..35]
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                addSlot(new Slot(storage, CompanionEntity.MAIN_START + row * 9 + col, 8 + col * 18, 53 + row * 18));
            }
        }
        // Row 5 (y 111): hotbar [0..8]
        for (int col = 0; col < 9; col++) {
            addSlot(new Slot(storage, CompanionEntity.HOTBAR_START + col, 8 + col * 18, 111));
        }
        // Player inventory + hotbar
        addStandardInventorySlots(playerInventory, 8, 142);
    }

    @Override
    public boolean stillValid(Player player) {
        if (companion == null) return true;
        return MultiplayerRules.canOpenOrKeepMenu(
                player.getUUID(),
                companion.getOwnerUuid(),
                companion.isAlive() && !companion.isRemoved(),
                companion.level() == player.level(),
                player.distanceToSqr(companion),
                player.isSpectator());
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        if (companion != null && !companion.level().isClientSide()) companion.refreshEquipment();
    }

    @Override
    public void slotsChanged(Container container) {
        super.slotsChanged(container);
        if (container == storage && companion != null && !companion.level().isClientSide()) {
            companion.refreshEquipment();
        }
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        ItemStack rest = ItemStack.EMPTY;
        Slot slot = slots.get(index);
        if (slot == null || !slot.hasItem()) return rest;
        ItemStack stack = slot.getItem();
        rest = stack.copy();
        if (index < SIZE) {
            // companion -> player
            if (!moveItemStackTo(stack, SIZE, SIZE + PLAYER_SLOTS, true)) return ItemStack.EMPTY;
        } else {
            // player -> companion (armor -> offhand shield -> hotbar tools -> main / hotbar)
            EquipmentSlot equipSlot = armorSlotFor(stack);
            if (equipSlot != null) {
                int target = MENU_ARMOR_START + armorIndex(equipSlot);
                if (!moveItemStackTo(stack, target, target + 1, false)
                        && !moveItemStackTo(stack, MENU_MAIN_START, MENU_MAIN_START + CompanionEntity.MAIN_SIZE, false)
                        && !moveItemStackTo(stack, MENU_HOTBAR_START, SIZE, false)) {
                    return ItemStack.EMPTY;
                }
            } else if (stack.is(Items.SHIELD)) {
                if (!moveItemStackTo(stack, MENU_OFFHAND_SLOT, MENU_OFFHAND_SLOT + 1, false)
                        && !moveItemStackTo(stack, MENU_HOTBAR_START, SIZE, false)
                        && !moveItemStackTo(stack, MENU_MAIN_START, MENU_MAIN_START + CompanionEntity.MAIN_SIZE, false)) {
                    return ItemStack.EMPTY;
                }
            } else if (CompanionTools.isDedicatedTool(stack)) {
                if (!moveItemStackTo(stack, MENU_HOTBAR_START, SIZE, false)
                        && !moveItemStackTo(stack, MENU_MAIN_START, MENU_MAIN_START + CompanionEntity.MAIN_SIZE, false)) {
                    return ItemStack.EMPTY;
                }
            } else if (!moveItemStackTo(stack, MENU_MAIN_START, MENU_MAIN_START + CompanionEntity.MAIN_SIZE, false)
                    && !moveItemStackTo(stack, MENU_HOTBAR_START, SIZE, false)) {
                return ItemStack.EMPTY;
            }
        }
        if (stack.isEmpty()) slot.set(ItemStack.EMPTY);
        else slot.setChanged();
        return rest;
    }

    private static EquipmentSlot armorSlotFor(ItemStack stack) {
        Equippable e = stack.get(DataComponents.EQUIPPABLE);
        if (e == null) return null;
        return switch (e.slot()) {
            case HEAD, CHEST, LEGS, FEET -> e.slot();
            default -> null;
        };
    }

    private static int armorIndex(EquipmentSlot slot) {
        return switch (slot) {
            case HEAD -> 0;
            case CHEST -> 1;
            case LEGS -> 2;
            case FEET -> 3;
            default -> -1;
        };
    }

    /** Armor row slots only accept the piece that belongs in that slot. */
    private static class ArmorSlot extends Slot {
        private final EquipmentSlot slot;

        ArmorSlot(Container container, int index, int x, int y, EquipmentSlot slot) {
            super(container, index, x, y);
            this.slot = slot;
        }

        @Override
        public boolean mayPlace(ItemStack stack) {
            Equippable e = stack.get(DataComponents.EQUIPPABLE);
            return e != null && e.slot() == slot;
        }
    }
}
