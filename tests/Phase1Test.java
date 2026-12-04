import com.example.companionmod.entity.CompanionInventoryMigration;
import com.example.companionmod.entity.HungerRules;
import com.example.companionmod.entity.HungerRules.DifficultyMode;
import com.example.companionmod.entity.HungerRules.TickInput;
import com.example.companionmod.entity.HungerRules.TickResult;

import java.util.ArrayList;
import java.util.List;

/** Plain-Java unit tests for Phase 1 inventory migration, hunger, attack cooldown, and catch-up rules. */
public class Phase1Test {
    private static int checks;

    public static void main(String[] args) {
        testConstants();
        testMigrationLegacy35();
        testMigrationLegacy26();
        testMigrationV2Preserved();
        testMigrationNullAndEmpty();
        testHungerExhaustionAndPeaceful();
        testHungerRegenAndNaturalRegenOff();
        testHungerStarvationByDifficulty();
        testAttackCooldownAndCatchUp();
        System.out.println("Phase1Test: ALL PASSED (" + checks + " checks)");
    }

    private static void testConstants() {
        eq(0, CompanionInventoryMigration.HOTBAR_START, "hotbar start");
        eq(9, CompanionInventoryMigration.HOTBAR_SIZE, "hotbar size");
        eq(9, CompanionInventoryMigration.MAIN_START, "main start");
        eq(27, CompanionInventoryMigration.MAIN_SIZE, "main size");
        eq(36, CompanionInventoryMigration.INV_SIZE, "inv size");
        eq(36, CompanionInventoryMigration.ARMOR_START, "armor start");
        eq(4, CompanionInventoryMigration.ARMOR_SIZE, "armor size");
        eq(40, CompanionInventoryMigration.OFFHAND_SLOT, "offhand slot");
        eq(41, CompanionInventoryMigration.SIZE, "total size");
    }

    private static void testMigrationLegacy35() {
        List<String> legacy = new ArrayList<>(35);
        for (int i = 0; i < 4; i++) legacy.add("armor_" + i);
        for (int i = 0; i < 4; i++) legacy.add("tool_" + i);
        for (int i = 0; i < 27; i++) legacy.add("bag_" + i);

        List<String> out = CompanionInventoryMigration.migrate(legacy, 1, "");
        eq(41, out.size(), "v1->v2 size");
        for (int i = 0; i < 4; i++) eq("tool_" + i, out.get(i), "hotbar tool " + i);
        for (int i = 4; i < 9; i++) eq("", out.get(i), "unused hotbar " + i);
        for (int i = 0; i < 27; i++) eq("bag_" + i, out.get(9 + i), "main " + i);
        for (int i = 0; i < 4; i++) eq("armor_" + i, out.get(36 + i), "armor " + i);
        eq("", out.get(40), "offhand empty after v1");
    }

    private static void testMigrationLegacy26() {
        List<String> legacy = new ArrayList<>(26);
        for (int i = 0; i < 4; i++) legacy.add("armor_" + i);
        for (int i = 0; i < 4; i++) legacy.add("tool_" + i);
        for (int i = 0; i < 18; i++) legacy.add("bag_" + i);

        List<String> out = CompanionInventoryMigration.migrate(legacy, 0, "");
        eq(41, out.size(), "26->41 size");
        for (int i = 0; i < 4; i++) eq("tool_" + i, out.get(i), "26 hotbar tool " + i);
        for (int i = 0; i < 18; i++) eq("bag_" + i, out.get(9 + i), "26 main " + i);
        for (int i = 18; i < 27; i++) eq("", out.get(9 + i), "26 main pad " + i);
        for (int i = 0; i < 4; i++) eq("armor_" + i, out.get(36 + i), "26 armor " + i);
        eq("", out.get(40), "26 offhand empty");
    }

    private static void testMigrationV2Preserved() {
        List<String> v2 = new ArrayList<>(41);
        for (int i = 0; i < 41; i++) v2.add(i == 40 ? "shield" : "slot_" + i);
        List<String> out = CompanionInventoryMigration.migrate(v2, 2, "");
        eq(41, out.size(), "v2 size");
        for (int i = 0; i < 40; i++) eq("slot_" + i, out.get(i), "v2 slot " + i);
        eq("shield", out.get(40), "v2 offhand");
    }

    private static void testMigrationNullAndEmpty() {
        List<String> fromNull = CompanionInventoryMigration.migrate(null, 0, "EMPTY");
        eq(41, fromNull.size(), "null size");
        for (int i = 0; i < 41; i++) eq("EMPTY", fromNull.get(i), "null fill " + i);

        List<String> fromEmpty = CompanionInventoryMigration.migrate(List.of(), 1, "EMPTY");
        eq(41, fromEmpty.size(), "empty size");
        for (int i = 0; i < 41; i++) eq("EMPTY", fromEmpty.get(i), "empty fill " + i);
    }

    private static void testHungerExhaustionAndPeaceful() {
        TickResult satDrain = HungerRules.step(new TickInput(20, 2.0f, 4.1f, 0, 20.0f, 20.0f, true, DifficultyMode.NORMAL));
        eq(20, satDrain.foodLevel(), "sat drain preserves food");
        near(1.0f, satDrain.saturation(), "sat drain -1");
        near(0.1f, satDrain.exhaustion(), "exh drain -4");

        TickResult foodDrain = HungerRules.step(new TickInput(15, 0.0f, 4.5f, 0, 20.0f, 20.0f, true, DifficultyMode.NORMAL));
        eq(14, foodDrain.foodLevel(), "zero sat drains food");
        near(0.0f, foodDrain.saturation(), "sat remains 0");
        near(0.5f, foodDrain.exhaustion(), "exh remainder");

        // Peaceful restores food and health every 20 ticks without draining food on exhaustion.
        TickInput peacefulIn = new TickInput(10, 0.0f, 5.0f, 19, 10.0f, 20.0f, true, DifficultyMode.PEACEFUL);
        TickResult peacefulOut = HungerRules.step(peacefulIn);
        eq(11, peacefulOut.foodLevel(), "peaceful restores +1 food on tick 20");
        near(1.0f, peacefulOut.healAmount(), "peaceful heals +1 on tick 20");
        eq(0, peacefulOut.tickTimer(), "peaceful resets timer");
        near(0.0f, peacefulOut.starveDamage(), "peaceful never starves");
    }

    private static void testHungerRegenAndNaturalRegenOff() {
        // Fast regen at food=20, sat=3.0 every 10 ticks heals min(sat,6)/6 = 0.5
        TickResult r = new TickResult(20, 3.0f, 0.0f, 0, 0.0f, 0.0f);
        for (int t = 1; t <= 10; t++) {
            r = HungerRules.step(new TickInput(r.foodLevel(), r.saturation(), r.exhaustion(), r.tickTimer(),
                    10.0f, 20.0f, true, DifficultyMode.NORMAL));
            if (t < 10) near(0.0f, r.healAmount(), "fast regen waits until tick 10");
        }
        near(0.5f, r.healAmount(), "fast regen amount scales with sat=3");
        near(3.0f, r.exhaustion(), "fast regen adds sat exhaustion");
        eq(0, r.tickTimer(), "fast regen resets timer");

        // Normal regen at food=18, sat=0 every 80 ticks heals 1.0 and adds 6.0 exhaustion
        r = new TickResult(18, 0.0f, 0.0f, 0, 0.0f, 0.0f);
        for (int t = 1; t <= 80; t++) {
            r = HungerRules.step(new TickInput(18, 0.0f, 0.0f, r.tickTimer(),
                    10.0f, 20.0f, true, DifficultyMode.NORMAL));
            if (t < 80) near(0.0f, r.healAmount(), "normal regen waits until tick 80");
        }
        near(1.0f, r.healAmount(), "normal regen heals 1");
        near(6.0f, r.exhaustion(), "normal regen adds 6 exh");

        // naturalRegen=false disables healing
        TickResult noRegen = HungerRules.step(new TickInput(20, 6.0f, 0.0f, 9, 10.0f, 20.0f, false, DifficultyMode.NORMAL));
        near(0.0f, noRegen.healAmount(), "naturalRegen=false disables regen");
    }

    private static void testHungerStarvationByDifficulty() {
        TickResult easyHigh = HungerRules.step(new TickInput(0, 0.0f, 0.0f, 79, 11.0f, 20.0f, true, DifficultyMode.EASY));
        near(1.0f, easyHigh.starveDamage(), "easy starves above 10hp");
        TickResult easyFloor = HungerRules.step(new TickInput(0, 0.0f, 0.0f, 79, 10.0f, 20.0f, true, DifficultyMode.EASY));
        near(0.0f, easyFloor.starveDamage(), "easy stops starving at 10hp");

        TickResult normHigh = HungerRules.step(new TickInput(0, 0.0f, 0.0f, 79, 2.0f, 20.0f, true, DifficultyMode.NORMAL));
        near(1.0f, normHigh.starveDamage(), "normal starves above 1hp");
        TickResult normFloor = HungerRules.step(new TickInput(0, 0.0f, 0.0f, 79, 1.0f, 20.0f, true, DifficultyMode.NORMAL));
        near(0.0f, normFloor.starveDamage(), "normal stops starving at 1hp");

        TickResult hardLow = HungerRules.step(new TickInput(0, 0.0f, 0.0f, 79, 1.0f, 20.0f, true, DifficultyMode.HARD));
        near(1.0f, hardLow.starveDamage(), "hard starves to death at 1hp");

        TickResult peaceful = HungerRules.step(new TickInput(0, 0.0f, 0.0f, 79, 20.0f, 20.0f, true, DifficultyMode.PEACEFUL));
        near(0.0f, peaceful.starveDamage(), "peaceful never starves");
    }

    private static void testAttackCooldownAndCatchUp() {
        eq(5, HungerRules.attackCooldownTicks(4.0), "4.0 atk speed -> 5 ticks");
        eq(13, HungerRules.attackCooldownTicks(1.6), "1.6 atk speed -> 13 ticks");
        eq(40, HungerRules.attackCooldownTicks(0.1), "clamped min 0.5 speed -> 40 ticks");
        eq(4, HungerRules.attackCooldownTicks(100.0), "clamped min 4 ticks");

        check(!HungerRules.shouldSameDimCatchUp(64.0 * 64.0, 200), "same-dim <= 64m never warps");
        check(!HungerRules.shouldSameDimCatchUp(65.0 * 65.0, 199), "same-dim < 200 stuck ticks waits");
        check(HungerRules.shouldSameDimCatchUp(65.0 * 65.0, 200), "same-dim > 64m & 200 stuck ticks warps");

        check(!HungerRules.shouldCrossDimCatchUp(true, 40), "same-dim never triggers cross-dim");
        check(!HungerRules.shouldCrossDimCatchUp(false, 39), "cross-dim < 40 ticks waits");
        check(HungerRules.shouldCrossDimCatchUp(false, 40), "cross-dim >= 40 ticks triggers");
    }

    private static void check(boolean cond, String msg) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + msg);
    }

    private static void eq(Object want, Object got, String msg) {
        checks++;
        if (!java.util.Objects.equals(want, got)) {
            throw new AssertionError("FAIL [" + msg + "]: expected=" + want + " got=" + got);
        }
    }

    private static void near(float want, float got, String msg) {
        checks++;
        if (Math.abs(want - got) > 1e-4f) {
            throw new AssertionError("FAIL [" + msg + "]: expected=" + want + " got=" + got);
        }
    }
}
