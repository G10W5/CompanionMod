import com.example.companionmod.entity.brain.BrainRules;
import com.example.companionmod.entity.brain.BrainRules.BrainSnapshot;
import com.example.companionmod.entity.brain.BrainRules.Drive;
import com.example.companionmod.entity.brain.IdleComments;
import com.example.companionmod.entity.brain.IdleComments.CommentTracker;
import com.example.companionmod.entity.brain.IdleComments.Situation;
import com.example.companionmod.entity.brain.IdleLifeRules;
import com.example.companionmod.entity.brain.IdleLifeRules.Chore;
import com.example.companionmod.entity.brain.IdleLifeRules.ChoreScheduler;
import com.example.companionmod.entity.skill.SkillRules;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Plain-Java unit tests for Phase 5 idle life: chores, leash geometry, sorting, smelt whitelist, comments, and brain transitions. */
public class Phase5Test {
    private static int checks;

    private record FakeStack(String id, int count, int maxStack, boolean tool, boolean armor, boolean food) {
        static final FakeStack EMPTY = new FakeStack("", 0, 64, false, false, false);
        boolean isEmpty() { return id == null || id.isEmpty() || count <= 0; }
        boolean sameKind(FakeStack o) { return !isEmpty() && !o.isEmpty() && id.equals(o.id); }
        boolean sameExact(FakeStack o) { return sameKind(o) && count == o.count; }
        FakeStack withCount(int n) { return new FakeStack(id, n, maxStack, tool, armor, food); }
    }

    public static void main(String[] args) {
        testChoreSchedulerAndPriorities();
        testLeashGeometryDarkSpotsAndChestCourtesy();
        testIdleSmeltWhitelistAndMergeSort();
        testIdleCommentsAndSanitization();
        testBrainIdleLifeTransitions();
        System.out.println("Phase5Test: ALL PASSED (" + checks + " checks)");
    }

    private static void testChoreSchedulerAndPriorities() {
        eq(List.of(
                Chore.FETCH_FOOD, Chore.EQUIP, Chore.SORT_BAG, Chore.SMELT, Chore.SORT_CHEST, Chore.DEPOSIT,
                Chore.SLEEP, Chore.LIGHT, Chore.FARM, Chore.PICKUP, Chore.RETURN_HOME, Chore.STROLL),
                IdleLifeRules.STAY_PRIORITY,
                "STAY_PRIORITY exact order");
        eq(List.of(Chore.EQUIP, Chore.SORT_BAG), IdleLifeRules.FOLLOW_PRIORITY, "FOLLOW_PRIORITY exact order");

        ChoreScheduler sched = new ChoreScheduler();
        // Outside stay leash -> RETURN_HOME only, beating even EQUIP/SORT_CHEST/SMELT
        eq(Chore.RETURN_HOME, sched.pick(true, true, 0L, c -> true), "outside leash picks RETURN_HOME");
        sched.finished(Chore.RETURN_HOME, 100L, true, 15);
        eq(100L + Chore.RETURN_HOME.successCooldown + 15, sched.readyAt(Chore.RETURN_HOME), "success cooldown + jitter");
        eq(null, sched.pick(true, true, 150L, c -> true), "outside leash waits during RETURN_HOME cooldown");
        eq(Chore.RETURN_HOME, sched.pick(true, true, 100L + Chore.RETURN_HOME.successCooldown + 15, c -> true),
                "RETURN_HOME ready after cooldown + jitter");

        // Follow mode never runs world/chest/farm/sleep/stroll chores
        eq(null, sched.pick(false, false, 0L, c -> c != Chore.EQUIP && c != Chore.SORT_BAG),
                "follow mode ignores stay-only chores");
        eq(Chore.EQUIP, sched.pick(false, false, 0L, c -> true), "follow mode picks EQUIP first");
        eq(Chore.SORT_BAG, sched.pick(false, false, 0L, c -> c == Chore.SORT_BAG), "follow mode picks SORT_BAG");

        // Fail cooldown + delay max semantics
        ChoreScheduler orderTest = new ChoreScheduler();
        eq(Chore.FETCH_FOOD, orderTest.pick(true, false, 0L, c -> true), "FETCH_FOOD highest priority");
        orderTest.finished(Chore.FETCH_FOOD, 10L, false, 0);
        eq(10L + Chore.FETCH_FOOD.failCooldown, orderTest.readyAt(Chore.FETCH_FOOD), "fail cooldown recorded");
        orderTest.delay(Chore.FETCH_FOOD, 50L);
        eq(10L + Chore.FETCH_FOOD.failCooldown, orderTest.readyAt(Chore.FETCH_FOOD), "delay never shortens cooldown");
        orderTest.delay(Chore.FETCH_FOOD, 5000L);
        eq(5000L, orderTest.readyAt(Chore.FETCH_FOOD), "delay extends cooldown");

        // Picks first eligible in priority order
        eq(Chore.SMELT, orderTest.pick(true, false, 10L,
                c -> c == Chore.SMELT || c == Chore.SORT_CHEST || c == Chore.STROLL),
                "SMELT beats SORT_CHEST and STROLL");
    }

    private static void testLeashGeometryDarkSpotsAndChestCourtesy() {
        check(IdleLifeRules.withinLeash(103, 204, 100, 200, BrainRules.STAY_LEASH_BLOCKS), "3-4-5 inside 12");
        check(IdleLifeRules.withinLeash(112, 200, 100, 200, 12), "exact radius 12 inclusive");
        check(!IdleLifeRules.withinLeash(109, 208, 100, 200, 12), "diagonal 9^2+8^2=145 > 144 outside");

        check(IdleLifeRules.targetInLeash(100, 68, 200, 100, 64, 200, 12, 4), "dy=4 inside");
        check(!IdleLifeRules.targetInLeash(100, 69, 200, 100, 64, 200, 12, 4), "dy=5 outside");

        check(IdleLifeRules.isAtHome(102, 202, 100, 200), "2^2+2^2=8 <= 9 is at home");
        check(!IdleLifeRules.isAtHome(103, 201, 100, 200), "3^2+1^2=10 > 9 is not home");

        // Stroll offsets stay strictly inside [3..7] radius and stay leash across all 360 angles
        for (int deg = 0; deg < 360; deg += 5) {
            for (int r = 0; r < 5; r++) {
                int[] off = IdleLifeRules.strollOffset(deg, r);
                int dSq = off[0] * off[0] + off[1] * off[1];
                check(dSq > 0, "stroll offset non-zero");
                check(IdleLifeRules.withinLeash(off[0], off[1], 0, 0, BrainRules.STAY_LEASH_BLOCKS - 1),
                        "stroll offset strictly inside stay leash deg=" + deg);
            }
        }

        // Dark spots: covered / indoor dark only
        check(IdleLifeRules.isDarkSpot(0, 0), "cave 0/0 is dark spot");
        check(IdleLifeRules.isDarkSpot(0, 7), "shaded roof 0/7 is dark spot");
        check(!IdleLifeRules.isDarkSpot(0, 15), "open-sky field at night (sky=15) NOT dark spot");
        check(!IdleLifeRules.isDarkSpot(1, 0), "already lit (block=1) NOT dark spot");
        check(!IdleLifeRules.isDarkSpot(8, 2), "torch-lit room NOT dark spot");

        // Bag crowded & fetch food
        check(IdleLifeRules.isBagCrowded(0), "0 free slots crowded");
        check(IdleLifeRules.isBagCrowded(3), "3 free slots crowded");
        check(!IdleLifeRules.isBagCrowded(4), "4 free slots not crowded");
        check(IdleLifeRules.shouldFetchFood(16, false), "hungry without safe food fetches food");
        check(!IdleLifeRules.shouldFetchFood(17, false), "fuller than 16 doesn't fetch food");
        check(!IdleLifeRules.shouldFetchFood(6, true), "already carrying safe food doesn't fetch food");

        // Chest courtesy
        check(IdleLifeRules.canTouchChest(5000L, 2600L, false), "2400 ticks since touch & no player");
        check(!IdleLifeRules.canTouchChest(4999L, 2600L, false), "2399 ticks too soon");
        check(!IdleLifeRules.canTouchChest(10000L, 0L, true), "player near blocks chest touch");
    }

    private static void testIdleSmeltWhitelistAndMergeSort() {
        eq(1, SkillRules.idleSmeltKind("iron_ore"), "iron_ore -> ore");
        eq(1, SkillRules.idleSmeltKind("deepslate_gold_ore"), "deepslate_gold_ore -> ore");
        eq(1, SkillRules.idleSmeltKind("raw_copper"), "raw_copper -> ore");
        eq(1, SkillRules.idleSmeltKind("ancient_debris"), "ancient_debris -> ore");
        eq(2, SkillRules.idleSmeltKind("beef"), "beef -> food");
        eq(2, SkillRules.idleSmeltKind("salmon"), "salmon -> food");
        eq(2, SkillRules.idleSmeltKind("potato"), "potato -> food");
        eq(2, SkillRules.idleSmeltKind("kelp"), "kelp -> food");

        eq(0, SkillRules.idleSmeltKind("oak_log"), "never auto-smelt logs");
        eq(0, SkillRules.idleSmeltKind("cobblestone"), "never auto-smelt cobble");
        eq(0, SkillRules.idleSmeltKind("sand"), "never auto-smelt sand");
        eq(0, SkillRules.idleSmeltKind("raw_iron_block"), "never auto-smelt raw blocks");
        eq(0, SkillRules.idleSmeltKind("cooked_beef"), "already cooked rejected");
        eq(0, SkillRules.idleSmeltKind("iron_ingot"), "already smelted rejected");

        check(SkillRules.furnaceAcceptsIdleKind(0, 1) && SkillRules.furnaceAcceptsIdleKind(0, 2), "furnace accepts ore & food");
        check(!SkillRules.furnaceAcceptsIdleKind(0, 0), "furnace rejects non-idle items");
        check(SkillRules.furnaceAcceptsIdleKind(1, 1) && !SkillRules.furnaceAcceptsIdleKind(1, 2), "blast furnace ores only");
        check(SkillRules.furnaceAcceptsIdleKind(2, 2) && !SkillRules.furnaceAcceptsIdleKind(2, 1), "smoker food only");

        Comparator<FakeStack> order = (a, b) -> {
            int catA = SkillRules.itemCategoryOrder(a.id(), a.tool(), a.armor(), a.food());
            int catB = SkillRules.itemCategoryOrder(b.id(), b.tool(), b.armor(), b.food());
            return SkillRules.compareSortKeys(catA, a.id(), a.count(), catB, b.id(), b.count());
        };

        List<FakeStack> messy = List.of(
                FakeStack.EMPTY,
                new FakeStack("cobblestone", 40, 64, false, false, false),
                new FakeStack("ender_pearl", 10, 16, false, false, false),
                new FakeStack("bread", 5, 64, false, false, true),
                new FakeStack("cobblestone", 40, 64, false, false, false),
                new FakeStack("iron_pickaxe", 1, 1, true, false, false),
                new FakeStack("ender_pearl", 12, 16, false, false, false),
                new FakeStack("bread", 7, 64, false, false, true)
        );
        List<FakeStack> sorted = SkillRules.mergeAndSort(
                messy, FakeStack::isEmpty, FakeStack::sameKind, FakeStack::count, FakeStack::maxStack,
                FakeStack::withCount, order);

        // Categories: tool (0: iron_pickaxe), food (2: bread x12), stone (5: cobblestone x64, x16), ender_pearl (6: x16, x6)
        eq(6, sorted.size(), "merged 8 slots into 6 compact stacks");
        eq("iron_pickaxe", sorted.get(0).id(), "slot 0 tool");
        eq("bread", sorted.get(1).id(), "slot 1 food");
        eq(12, sorted.get(1).count(), "bread merged to 12");
        eq("cobblestone", sorted.get(2).id(), "slot 2 cobble");
        eq(64, sorted.get(2).count(), "cobble first full stack 64");
        eq("cobblestone", sorted.get(3).id(), "slot 3 cobble overflow");
        eq(16, sorted.get(3).count(), "cobble remainder 16");
        eq("ender_pearl", sorted.get(4).id(), "slot 4 ender_pearl");
        eq(16, sorted.get(4).count(), "ender_pearl capped at maxStack 16");
        eq("ender_pearl", sorted.get(5).id(), "slot 5 ender_pearl overflow");
        eq(6, sorted.get(5).count(), "ender_pearl remainder 6");

        List<FakeStack> exactSortedSlots = new ArrayList<>(sorted);
        exactSortedSlots.add(FakeStack.EMPTY);
        exactSortedSlots.add(FakeStack.EMPTY);
        check(SkillRules.isLayoutSorted(exactSortedSlots, sorted, FakeStack::isEmpty, FakeStack::sameExact),
                "compact sorted container detected as already sorted");
        check(!SkillRules.isLayoutSorted(messy, sorted, FakeStack::isEmpty, FakeStack::sameExact),
                "leading empty + unmerged stacks detected as unsorted");

        List<FakeStack> gapSlots = new ArrayList<>(exactSortedSlots);
        gapSlots.set(7, gapSlots.get(5));
        gapSlots.set(5, FakeStack.EMPTY);
        check(!SkillRules.isLayoutSorted(gapSlots, sorted, FakeStack::isEmpty, FakeStack::sameExact),
                "trailing gap detected as unsorted");
    }

    private static void testIdleCommentsAndSanitization() {
        CommentTracker tracker = new CommentTracker();
        check(!tracker.canSpeak(100L, IdleComments.SILENCE_AFTER_SPEECH_TICKS - 1, false),
                "respects silence window after recent speech");
        check(!tracker.canSpeak(100L, 2000, true), "suppressed blocks comment");
        check(tracker.canSpeak(100L, IdleComments.SILENCE_AFTER_SPEECH_TICKS, false),
                "can speak once silence elapsed");

        // Anti-repeat across consecutive picks
        Set<String> picked = new HashSet<>();
        long t = 100L;
        for (int i = 0; i < 3; i++) {
            String line = tracker.pickLine(Situation.SORTED_CHEST, t, 0, 0);
            check(picked.add(line), "no immediate repeat for SORTED_CHEST pick " + i + ": " + line);
            check(!tracker.canSpeak(t + IdleComments.MIN_COMMENT_INTERVAL_TICKS - 1, 5000, false),
                    "rate limit enforces MIN_COMMENT_INTERVAL_TICKS");
            t += IdleComments.MIN_COMMENT_INTERVAL_TICKS;
            check(tracker.canSpeak(t, 5000, false), "rate limit lifts at MIN_COMMENT_INTERVAL_TICKS when jitter=0");
        }

        // pushBack extends quiet timer
        tracker.pushBack(t + 5000L);
        check(!tracker.canSpeak(t + 1000L, 5000, false), "pushBack delays comment");

        // Welcome back distinction and min gap
        CommentTracker wTracker = new CommentTracker();
        String plain = wTracker.forceWelcomeBack(false, 1000L, 0, 0);
        check(IdleComments.linesFor(Situation.OWNER_RETURNED).contains(plain), "plain welcome from OWNER_RETURNED");
        eq("", wTracker.forceWelcomeBack(true, 1000L + IdleComments.WELCOME_MIN_GAP_TICKS - 1, 0, 0),
                "welcome back suppressed within WELCOME_MIN_GAP_TICKS");
        String tidied = wTracker.forceWelcomeBack(true, 1000L + IdleComments.WELCOME_MIN_GAP_TICKS, 0, 0);
        check(IdleComments.linesFor(Situation.OWNER_RETURNED_TIDIED).contains(tidied),
                "tidied welcome from OWNER_RETURNED_TIDIED");

        // Sanitizer rules
        eq("", IdleComments.sanitizeLlmComment(null), "null -> empty");
        eq("", IdleComments.sanitizeLlmComment("   \n\t "), "blank -> empty");
        eq("", IdleComments.sanitizeLlmComment("{\"goal\":\"wait\"}"), "reject JSON");
        eq("", IdleComments.sanitizeLlmComment("[step1, step2]"), "reject array");
        eq("", IdleComments.sanitizeLlmComment("```json\n{}\n```"), "reject code block");
        eq("", IdleComments.sanitizeLlmComment("As an AI assistant, I cannot look at Minecraft."), "reject AI disclaimer");
        eq("", IdleComments.sanitizeLlmComment("No"), "reject <3 chars");
        eq("Sure feels peaceful around here tonight.",
                IdleComments.sanitizeLlmComment("  [Companion]: \"Sure feels peaceful around here tonight.\nWhat should we build next?\"  "),
                "strip prefix, quotes, newlines, keep first sentence");
        eq("Keeping an eye on the furnace while the iron melts.",
                IdleComments.sanitizeLlmComment("Companion: 'Keeping an eye on the furnace while the iron melts.'"),
                "strip Companion: and single quotes");
        String overLong = "This camp is really cozy with all these lanterns glowing softly along the stone pathway by the riverside cottage tonight.";
        String clamped = IdleComments.sanitizeLlmComment(overLong);
        check(clamped.length() <= IdleComments.MAX_SUBTITLE_CHARS && clamped.endsWith("..."),
                "overlong comment clamped cleanly at word boundary: " + clamped);

        // Client LLM comment gate
        check(IdleComments.shouldClientRequestLlmComment(
                true, true, true, true, 200_000L, 120_000L, IdleComments.LLM_SILENCE_AFTER_SPEECH_MS),
                "eligible when IDLE_LIFE + STAY + autonomy ON + voiceIdle + quiet");
        check(!IdleComments.shouldClientRequestLlmComment(
                false, true, true, true, 200_000L, 0L, 120_000L), "STANDBY blocked");
        check(!IdleComments.shouldClientRequestLlmComment(
                true, false, true, true, 200_000L, 0L, 120_000L), "FOLLOW blocked");
        check(!IdleComments.shouldClientRequestLlmComment(
                true, true, false, true, 200_000L, 0L, 120_000L), "autonomy OFF blocked");
        check(!IdleComments.shouldClientRequestLlmComment(
                true, true, true, false, 200_000L, 0L, 120_000L), "voice active blocked");
        check(!IdleComments.shouldClientRequestLlmComment(
                true, true, true, true, 100_000L, 120_000L, 120_000L), "cooldown blocked");
        check(!IdleComments.shouldClientRequestLlmComment(
                true, true, true, true, 200_000L, 0L, IdleComments.LLM_SILENCE_AFTER_SPEECH_MS - 1),
                "recent speech blocked");
    }

    private static void testBrainIdleLifeTransitions() {
        // STAY + autonomy OFF + owner online stays STANDBY even after 10,000 ticks
        BrainSnapshot stayAutonomyOffOnline = new BrainSnapshot(
                false, false, false, false,
                20, 20.0f, 20.0f, false, false,
                false, false, false,
                true, false, false, true,
                10_000L, BrainRules.STAY_IDLE_DELAY_TICKS);
        eq(Drive.STANDBY, BrainRules.selectDrive(stayAutonomyOffOnline),
                "STAY + autonomy OFF + owner online -> STANDBY forever");
        check(!IdleComments.shouldClientRequestLlmComment(
                BrainRules.selectDrive(stayAutonomyOffOnline) == Drive.IDLE_LIFE,
                true, false, true, 500_000L, 0L, 500_000L),
                "STANDBY + autonomy OFF triggers zero LLM comments");

        // Owner goes offline while companion stays (even with client autonomy OFF) -> STANDBY until 2400t -> IDLE_LIFE
        BrainSnapshot offlineEarly = new BrainSnapshot(
                false, false, false, false,
                20, 20.0f, 20.0f, false, false,
                false, false, false,
                true, false, false, false,
                2399L, BrainRules.STAY_IDLE_DELAY_TICKS);
        eq(Drive.STANDBY, BrainRules.selectDrive(offlineEarly), "offline STAY before 2400t -> STANDBY");

        BrainSnapshot offlineReady = new BrainSnapshot(
                false, false, false, false,
                20, 20.0f, 20.0f, false, false,
                false, false, false,
                true, false, false, false,
                2400L, BrainRules.STAY_IDLE_DELAY_TICKS);
        eq(Drive.IDLE_LIFE, BrainRules.selectDrive(offlineReady), "offline STAY at 2400t -> IDLE_LIFE");

        // Owner returns while autonomy OFF -> drops back to STANDBY
        eq(Drive.STANDBY, BrainRules.selectDrive(stayAutonomyOffOnline), "owner return drops back to STANDBY");

        // Hostile or survival immediately interrupts active idle skill (Phase 4 contract kept intact)
        BrainSnapshot threatWhileIdle = new BrainSnapshot(
                false, false, false, false,
                20, 20.0f, 20.0f, false, false,
                true, false, false,
                true, false, true, true,
                5000L, BrainRules.STAY_IDLE_DELAY_TICKS);
        eq(Drive.PROTECT, BrainRules.selectDrive(threatWhileIdle), "threat overrides IDLE_LIFE");
        check(BrainRules.shouldInterruptIdleSkill(Drive.PROTECT), "PROTECT interrupts idle skill");
        check(BrainRules.shouldInterruptIdleSkill(Drive.SURVIVAL), "SURVIVAL interrupts idle skill");
        check(!BrainRules.shouldInterruptIdleSkill(Drive.STANDBY), "Phase 4 contract: STANDBY flag untouched");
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
