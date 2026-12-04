package com.example.companionmod.client;

import com.example.companionmod.inventory.CompanionInventoryMenu;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * The companion's 41-slot player-layout inventory in the grey panel style: armor row, offhand slot,
 * 3x9 main storage, 1x9 hotbar, then the viewing player's inventory.
 */
public class CompanionInventoryScreen extends AbstractContainerScreen<CompanionInventoryMenu> {
    // Armor ghosts (menu slots 0..3) + offhand shield ghost (menu slot 4).
    private static final ItemStack[] GHOSTS = {
            new ItemStack(Items.LEATHER_HELMET), new ItemStack(Items.LEATHER_CHESTPLATE),
            new ItemStack(Items.LEATHER_LEGGINGS), new ItemStack(Items.LEATHER_BOOTS),
            new ItemStack(Items.SHIELD),
    };

    public CompanionInventoryScreen(CompanionInventoryMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title, 176, 226);
        this.titleLabelX = 8;
        this.titleLabelY = 6;
        this.inventoryLabelX = 8;
        this.inventoryLabelY = 131;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(g, mouseX, mouseY, partialTick);
        CompanionUi.panel(g, leftPos, topPos, leftPos + imageWidth, topPos + imageHeight);
        for (Slot s : this.menu.slots) slotWell(g, leftPos + s.x - 1, topPos + s.y - 1);
        for (int i = 0; i < GHOSTS.length && i < this.menu.slots.size(); i++) {
            Slot s = this.menu.slots.get(i);
            g.fakeItem(GHOSTS[i], leftPos + s.x, topPos + s.y);
            g.fill(leftPos + s.x, topPos + s.y, leftPos + s.x + 16, topPos + s.y + 16, 0xD08B8B8B);
        }
    }

    /** Vanilla-style sunken 18x18 slot: dark top/left edge, light bottom/right edge, mid-grey fill. */
    private static void slotWell(GuiGraphicsExtractor g, int x, int y) {
        g.fill(x, y, x + 18, y + 18, 0xFF373737);
        g.fill(x + 1, y + 1, x + 18, y + 18, 0xFFFFFFFF);
        g.fill(x + 1, y + 1, x + 17, y + 17, 0xFF8B8B8B);
    }

    @Override
    protected void extractLabels(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        g.text(this.font, this.title, this.titleLabelX, this.titleLabelY, CompanionUi.TEXT_DARK, false);
        g.text(this.font, Component.literal("Armor"), 8, 15, CompanionUi.TEXT_MUTED, false);
        g.text(this.font, Component.literal("Offhand"), 132, 15, CompanionUi.TEXT_MUTED, false);
        g.text(this.font, Component.literal("Inventory"), 8, 42, CompanionUi.TEXT_MUTED, false);
        g.text(this.font, this.playerInventoryTitle, this.inventoryLabelX, this.inventoryLabelY, CompanionUi.TEXT_DARK, false);
    }
}
