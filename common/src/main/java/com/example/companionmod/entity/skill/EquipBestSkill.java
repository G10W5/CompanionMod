package com.example.companionmod.entity.skill;

import com.example.companionmod.entity.CompanionEntity;
import com.example.companionmod.entity.CompanionTools;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.item.equipment.Equippable;

/** Equips the best armor, offhand shield/totem, and melee weapon from the 41-slot bag. */
public class EquipBestSkill implements CompanionSkill {
    private final boolean silent;

    public EquipBestSkill() {
        this(false);
    }

    public EquipBestSkill(boolean silent) {
        this.silent = silent;
    }

    @Override
    public String name() {
        return "equip_best";
    }

    @Override
    public String statusLabel() {
        return "Equipping gear";
    }

    public static boolean hasUpgrade(CompanionEntity mob) {
        if (mob == null) return false;
        Container storage = mob.storage();
        for (int idx = 0; idx < CompanionEntity.ARMOR_SLOTS.length; idx++) {
            EquipmentSlot slot = CompanionEntity.ARMOR_SLOTS[idx];
            ItemStack current = storage.getItem(CompanionEntity.ARMOR_START + idx);
            double curScore = (!current.isEmpty() && isValidArmorForSlot(current, slot))
                    ? scoreArmor(current, slot)
                    : -1.0;
            for (int i = 0; i < CompanionEntity.INV_SIZE; i++) {
                ItemStack cand = storage.getItem(i);
                if (!cand.isEmpty() && isValidArmorForSlot(cand, slot) && scoreArmor(cand, slot) > curScore) {
                    return true;
                }
            }
        }
        ItemStack offhand = storage.getItem(CompanionEntity.OFFHAND_SLOT);
        if (!offhand.is(Items.TOTEM_OF_UNDYING) && !offhand.is(Items.SHIELD)) {
            if (findFirst(storage, Items.TOTEM_OF_UNDYING) >= 0 || findFirst(storage, Items.SHIELD) >= 0) {
                return true;
            }
        }
        int bestWeapon = findBestWeapon(storage);
        if (bestWeapon < 0) bestWeapon = CompanionTools.bestSwordIndex(storage);
        return bestWeapon >= CompanionEntity.HOTBAR_SIZE;
    }

    @Override
    public SkillResult tick(ServerLevel level, CompanionEntity mob) {
        Container storage = mob.storage();
        boolean changed = false;

        // 1) Best armor piece per slot (HEAD, CHEST, LEGS, FEET)
        for (int idx = 0; idx < CompanionEntity.ARMOR_SLOTS.length; idx++) {
            EquipmentSlot slot = CompanionEntity.ARMOR_SLOTS[idx];
            int armorIdx = CompanionEntity.ARMOR_START + idx;
            ItemStack current = storage.getItem(armorIdx);
            double bestScore = (!current.isEmpty() && isValidArmorForSlot(current, slot))
                    ? scoreArmor(current, slot)
                    : -1.0;
            int bestBagIdx = -1;

            for (int i = 0; i < CompanionEntity.INV_SIZE; i++) {
                ItemStack cand = storage.getItem(i);
                if (cand.isEmpty() || !isValidArmorForSlot(cand, slot)) continue;
                double s = scoreArmor(cand, slot);
                if (s > bestScore) {
                    bestScore = s;
                    bestBagIdx = i;
                }
            }
            if (bestBagIdx >= 0) {
                ItemStack chosen = storage.getItem(bestBagIdx);
                storage.setItem(bestBagIdx, current.isEmpty() ? ItemStack.EMPTY : current);
                storage.setItem(armorIdx, chosen);
                changed = true;
            }
        }

        // 2) Offhand shield or totem
        ItemStack offhand = storage.getItem(CompanionEntity.OFFHAND_SLOT);
        if (!offhand.is(Items.TOTEM_OF_UNDYING) && !offhand.is(Items.SHIELD)) {
            int swap = findFirst(storage, Items.TOTEM_OF_UNDYING);
            if (swap < 0) swap = findFirst(storage, Items.SHIELD);
            if (swap >= 0) {
                ItemStack chosen = storage.getItem(swap);
                storage.setItem(swap, offhand.isEmpty() ? ItemStack.EMPTY : offhand);
                storage.setItem(CompanionEntity.OFFHAND_SLOT, chosen);
                changed = true;
            }
        }

        // 3) Best melee weapon in main-hand hotbar slot
        int bestWeapon = findBestWeapon(storage);
        if (bestWeapon < 0) bestWeapon = CompanionTools.bestSwordIndex(storage);
        if (bestWeapon >= 0) {
            int beforeHotbar = mob.selectedHotbarSlot();
            int afterHotbar = mob.selectOrSwapToHotbar(bestWeapon);
            if (bestWeapon != beforeHotbar || afterHotbar != beforeHotbar) {
                changed = true;
            }
        }

        if (changed) {
            storage.setChanged();
            mob.refreshEquipment();
            level.playSound(null, mob.blockPosition(), SoundEvents.ARMOR_EQUIP_GENERIC.value(), SoundSource.PLAYERS, 0.8f, 1.0f);
        }
        return SkillResult.success(silent ? "" : (changed ? "Equipped best gear" : "Already wearing best gear"));
    }

    private static boolean isValidArmorForSlot(ItemStack stack, EquipmentSlot slot) {
        Equippable e = stack.get(DataComponents.EQUIPPABLE);
        return e != null && e.slot() == slot;
    }

    private static double scoreArmor(ItemStack stack, EquipmentSlot slot) {
        ItemAttributeModifiers mods = stack.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
        double armor = mods.compute(Attributes.ARMOR, 0.0, slot);
        double toughness = mods.compute(Attributes.ARMOR_TOUGHNESS, 0.0, slot);
        return SkillRules.armorScore(armor, toughness, totalEnchants(stack));
    }

    private static int findBestWeapon(Container storage) {
        int bestIdx = -1;
        double bestScore = -1.0;
        for (int i = 0; i < CompanionEntity.INV_SIZE; i++) {
            ItemStack st = storage.getItem(i);
            if (st.isEmpty()) continue;
            ItemAttributeModifiers mods = st.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
            double dmg = mods.compute(Attributes.ATTACK_DAMAGE, 1.0, EquipmentSlot.MAINHAND);
            double spd = mods.compute(Attributes.ATTACK_SPEED, 4.0, EquipmentSlot.MAINHAND);
            if (dmg <= 1.5 && CompanionTools.kindOf(st) == null) continue;
            double score = SkillRules.weaponScore(dmg, spd, totalEnchants(st));
            if (i < CompanionEntity.HOTBAR_SIZE) score += 0.01;
            if (score > bestScore) {
                bestScore = score;
                bestIdx = i;
            }
        }
        return bestIdx;
    }

    private static int totalEnchants(ItemStack stack) {
        int sum = 0;
        ItemEnchantments enchs = stack.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
        for (var e : enchs.entrySet()) sum += e.getIntValue();
        return sum;
    }

    private static int findFirst(Container storage, net.minecraft.world.item.Item item) {
        for (int i = 0; i < CompanionEntity.INV_SIZE; i++) {
            if (storage.getItem(i).is(item)) return i;
        }
        return -1;
    }
}
