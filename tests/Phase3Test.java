import com.example.companionmod.entity.skill.SkillResult;
import com.example.companionmod.entity.skill.SkillResult.Status;
import com.example.companionmod.entity.skill.SkillRules;
import com.example.companionmod.entity.skill.SkillRules.StepSequence;

import java.util.List;
import java.util.Objects;

/** Plain-Java unit tests for Phase 3 skill composition, crafting, fuel, sorting, gear, and sleeping rules. */
public class Phase3Test {
    private static int checks;

    public static void main(String[] args) {
        testSkillResultAndStepSequence();
        testHandCraftAndRecipeMatching();
        testFuelPriority();
        testSortingAndBagDepositKeepRules();
        testGearScoringAndSleep();
        System.out.println("Phase3Test: ALL PASSED (" + checks + " checks)");
    }

    private static void testSkillResultAndStepSequence() {
        SkillResult run = SkillResult.running();
        check(!run.isDone() && !run.succeeded() && !run.failed(), "running predicates");

        SkillResult ok = SkillResult.success("Done");
        check(ok.isDone() && ok.succeeded() && !ok.failed(), "success predicates");
        eq("Done", ok.reason(), "success detail");

        SkillResult fail = SkillResult.fail("no_fuel");
        check(fail.isDone() && !fail.succeeded() && fail.failed(), "fail predicates");
        eq("no_fuel", fail.reason(), "fail reason");

        StepSequence<int[]> empty = new StepSequence<>(List.of());
        check(empty.tick(new int[]{0}).succeeded(), "empty sequence succeeds immediately");

        int[] state = new int[]{0, 0, 0};
        StepSequence<int[]> seq = new StepSequence<>(List.of(
                ctx -> (++ctx[0] < 2) ? SkillResult.running() : SkillResult.success(),
                ctx -> (++ctx[1] < 2) ? SkillResult.running() : SkillResult.success(),
                ctx -> { ctx[2]++; return SkillResult.success("All 3 done"); }
        ));
        eq(Status.RUNNING, seq.tick(state).status(), "step 0 tick 1");
        eq(Status.RUNNING, seq.tick(state).status(), "step 0 done -> advance");
        eq(1, seq.index(), "advanced to step 1");
        eq(Status.RUNNING, seq.tick(state).status(), "step 1 tick 1");
        eq(Status.RUNNING, seq.tick(state).status(), "step 1 done -> advance");
        SkillResult done = seq.tick(state);
        eq(Status.SUCCESS, done.status(), "final step completes chain");
        eq("All 3 done", done.reason(), "final reason");
        eq(1, state[2], "step 2 ran once");

        int[] aborted = new int[]{0};
        StepSequence<int[]> abortSeq = new StepSequence<>(List.of(
                ctx -> SkillResult.success(),
                ctx -> SkillResult.fail("no_chest"),
                ctx -> { ctx[0] = 99; return SkillResult.success(); }
        ));
        eq(Status.RUNNING, abortSeq.tick(aborted).status(), "step 0 succeeds");
        SkillResult err = abortSeq.tick(aborted);
        eq(Status.FAILED, err.status(), "step 1 fails sequence");
        eq("no_chest", err.reason(), "failure reason preserved");
        eq(0, aborted[0], "step 2 never executed after failure");
    }

    private static void testHandCraftAndRecipeMatching() {
        check(SkillRules.canHandCraft(1, 1, 1, true), "1x1 shaped handcraft");
        check(SkillRules.canHandCraft(2, 2, 4, true), "2x2 shaped handcraft");
        check(!SkillRules.canHandCraft(3, 1, 3, true), "3x1 needs crafting table");
        check(!SkillRules.canHandCraft(1, 3, 3, true), "1x3 needs crafting table");
        check(!SkillRules.canHandCraft(3, 2, 6, true), "3x2 needs crafting table");
        check(!SkillRules.canHandCraft(3, 3, 9, true), "3x3 needs crafting table");

        check(SkillRules.canHandCraft(4, 1, 4, false), "4-item shapeless handcraft");
        check(!SkillRules.canHandCraft(5, 1, 5, false), "5-item shapeless needs table");

        eq("oak_planks", SkillRules.normalizeItemQuery(" minecraft:Oak-Planks "), "normalize query");
        eq("torch", SkillRules.singularize("torches"), "singularize torches");
        eq("stick", SkillRules.singularize("sticks"), "singularize sticks");
        eq("sweet_berry", SkillRules.singularize("sweet_berries"), "singularize berries");
        eq("planks", SkillRules.singularize("planks"), "keep planks");
        eq("stairs", SkillRules.singularize("stairs"), "keep stairs");
        eq("lapis", SkillRules.singularize("lapis"), "keep lapis");
        eq("glass", SkillRules.singularize("glass"), "keep glass");

        check(SkillRules.matchesRecipeResult("torch", "torches"), "torches -> torch");
        check(SkillRules.matchesRecipeResult("spruce_planks", "planks"), "planks matches spruce_planks");
        check(SkillRules.matchesRecipeResult("oak_boat", "boats"), "boats matches oak_boat");
        check(!SkillRules.matchesRecipeResult("cobblestone", "stone"), "stone != cobblestone");
    }

    private static void testFuelPriority() {
        eq(-1, SkillRules.fuelPriority("wooden_pickaxe"), "refuse burn pickaxe");
        eq(-1, SkillRules.fuelPriority("stone_sword"), "refuse burn sword");
        eq(-1, SkillRules.fuelPriority("chest"), "refuse burn chest");
        eq(-1, SkillRules.fuelPriority("crafting_table"), "refuse burn crafting table");
        eq(-1, SkillRules.fuelPriority("oak_boat"), "refuse burn boat");
        eq(-1, SkillRules.fuelPriority("white_bed"), "refuse burn bed");
        eq(-1, SkillRules.fuelPriority("oak_door"), "refuse burn door");
        eq(-1, SkillRules.fuelPriority("ladder"), "refuse burn ladder");
        eq(-1, SkillRules.fuelPriority("jukebox"), "refuse burn jukebox");

        int coal = SkillRules.fuelPriority("coal");
        int charcoal = SkillRules.fuelPriority("charcoal");
        int block = SkillRules.fuelPriority("coal_block");
        int kelp = SkillRules.fuelPriority("dried_kelp_block");
        int stick = SkillRules.fuelPriority("stick");
        int planks = SkillRules.fuelPriority("oak_planks");
        int log = SkillRules.fuelPriority("oak_log");
        check(coal > 0 && coal == charcoal, "coal == charcoal");
        check(coal < block && block < kelp && kelp < stick && stick < planks && planks < log,
                "fuel priority ordering");
    }

    private static void testSortingAndBagDepositKeepRules() {
        int toolCat = SkillRules.itemCategoryOrder("diamond_pickaxe", true, false, false);
        int armorCat = SkillRules.itemCategoryOrder("iron_chestplate", false, true, false);
        int foodCat = SkillRules.itemCategoryOrder("cooked_beef", false, false, true);
        int oreCat = SkillRules.itemCategoryOrder("iron_ingot", false, false, false);
        int woodCat = SkillRules.itemCategoryOrder("oak_planks", false, false, false);
        int stoneCat = SkillRules.itemCategoryOrder("cobblestone", false, false, false);
        int utilCat = SkillRules.itemCategoryOrder("torch", false, false, false);
        int plantCat = SkillRules.itemCategoryOrder("oak_sapling", false, false, false);
        int miscCat = SkillRules.itemCategoryOrder("string", false, false, false);
        check(toolCat < armorCat && armorCat < foodCat && foodCat < oreCat
                && oreCat < woodCat && woodCat < stoneCat && stoneCat < utilCat
                && utilCat < plantCat && plantCat < miscCat, "category order 0..8");

        check(SkillRules.compareSortKeys(toolCat, "diamond_pickaxe", 1, oreCat, "iron_ingot", 64) < 0, "category dominates");
        check(SkillRules.compareSortKeys(oreCat, "coal", 10, oreCat, "diamond", 10) < 0, "alphabetical within category");
        check(SkillRules.compareSortKeys(oreCat, "iron_ingot", 64, oreCat, "iron_ingot", 16) < 0, "larger stack first");

        check(SkillRules.shouldKeepInBag("iron_pickaxe", true, false, false, false, 1, 1), "keep tools");
        check(SkillRules.shouldKeepInBag("iron_boots", false, true, false, false, 1, 1), "keep armor");
        check(SkillRules.shouldKeepInBag("shield", false, false, false, false, 1, 1), "keep shield");
        check(SkillRules.shouldKeepInBag("bread", false, false, true, false, 0, 0), "keep first food stack");
        check(!SkillRules.shouldKeepInBag("bread", false, false, true, false, 1, 0), "deposit extra food stack");
        check(SkillRules.shouldKeepInBag("torch", false, false, false, true, 0, 0), "keep first torch stack");
        check(!SkillRules.shouldKeepInBag("torch", false, false, false, true, 0, 1), "deposit extra torch stack");
        check(!SkillRules.shouldKeepInBag("raw_iron", false, false, false, false, 0, 0), "deposit ores");
    }

    private static void testGearScoringAndSleep() {
        double leather = SkillRules.armorScore(3.0, 0.0, 0);
        double iron = SkillRules.armorScore(6.0, 0.0, 0);
        double diamondEnch = SkillRules.armorScore(8.0, 2.0, 4);
        check(leather < iron && iron < diamondEnch, "armor score progression");

        double ironSword = SkillRules.weaponScore(6.0, 1.6, 0);
        double diamondSharpSword = SkillRules.weaponScore(7.0, 1.6, 5);
        check(ironSword < diamondSharpSword, "weapon score progression");

        check(!SkillRules.canSleepNow(false, false, false, false), "cannot sleep bright clear day");
        check(SkillRules.canSleepNow(true, false, false, false), "can sleep dark night clear bed");
        check(SkillRules.canSleepNow(false, true, false, false), "can sleep thunderstorm");
        check(!SkillRules.canSleepNow(true, false, true, false), "cannot sleep with hostiles nearby");
        check(!SkillRules.canSleepNow(true, false, false, true), "cannot sleep in occupied bed");
    }

    private static void check(boolean cond, String msg) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + msg);
    }

    private static void eq(Object want, Object got, String msg) {
        checks++;
        if (!Objects.equals(want, got)) {
            throw new AssertionError("FAIL [" + msg + "]: expected=" + want + " got=" + got);
        }
    }
}
