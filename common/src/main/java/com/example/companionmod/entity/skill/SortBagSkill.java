package com.example.companionmod.entity.skill;

import com.example.companionmod.compat.McCompat;
import com.example.companionmod.entity.CompanionEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;

/**
 * Sorts and merges stacks in the companion's main bag ({@code 9..35}) without touching
 * hotbar slots ({@code 0..8}), armor ({@code 36..39}), or offhand ({@code 40}).
 */
public class SortBagSkill implements CompanionSkill {
    private static final int PAUSE_TICKS = 8;

    private int ticks;

    public static boolean needsSort(CompanionEntity mob) {
        return mob != null && ItemSorting.needsSort(mob.storage(), CompanionEntity.MAIN_START, CompanionEntity.MAIN_SIZE);
    }

    @Override
    public String name() {
        return "sort_bag";
    }

    @Override
    public String statusLabel() {
        return "Sorting bag";
    }

    @Override
    public void start(ServerLevel level, CompanionEntity mob) {
        ticks = 0;
    }

    @Override
    public SkillResult tick(ServerLevel level, CompanionEntity mob) {
        if (ticks++ < PAUSE_TICKS) {
            return SkillResult.running();
        }
        boolean changed = ItemSorting.sortRange(mob.storage(), CompanionEntity.MAIN_START, CompanionEntity.MAIN_SIZE);
        if (!changed) {
            return SkillResult.fail("already_sorted");
        }
        mob.refreshEquipment();
        McCompat.swing(mob, InteractionHand.MAIN_HAND, true);
        level.playSound(null, mob.blockPosition(), SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.PLAYERS, 0.45f, 1.15f);
        return SkillResult.success("Sorted my bag");
    }
}
