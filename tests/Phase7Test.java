import com.example.companionmod.command.CompanionCommand;
import com.example.companionmod.entity.CompanionInventoryMigration;
import com.example.companionmod.entity.brain.BrainRules;
import com.example.companionmod.entity.brain.BrainRules.BrainSnapshot;
import com.example.companionmod.entity.brain.BrainRules.Drive;
import com.example.companionmod.entity.brain.IdleLifeRules;
import com.example.companionmod.entity.brain.IdleLifeRules.Chore;
import com.example.companionmod.entity.brain.IdleLifeRules.ChoreScheduler;
import com.example.companionmod.voice.ReplyParser;
import com.example.companionmod.voice.VoiceReply;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Plain-Java unit tests for Phase 7 cleanup, command deduplication, inventory migration, brain priorities, and 26.1.2-26.3 packaging invariants. */
public class Phase7Test {
    private static int checks;

    public static void main(String[] args) throws Exception {
        testCommandDeduplicationAndAliases();
        testReplyParserAcks();
        testInventoryMigrationAllVersions();
        testBrainDrivePriorityLadder();
        testIdleChoreSelectionAndLeash();
        testPackagingAndCleanupInvariants();
        System.out.println("Phase7Test: ALL PASSED (" + checks + " checks)");
    }

    private static void testCommandDeduplicationAndAliases() {
        eq(40, CompanionCommand.values().length, "canonical CompanionCommand enum has exact 40 constants");

        String[] removed = {
                "TRADE", "SNEAK", "JUMP", "DANCE", "OPEN", "CLOSE", "BREW", "ENCHANT", "HIDE", "TRACK", "SCOUT",
                "WAIT", "DEFEND", "EXPLORE", "FIGHT", "HUNT", "FLEE", "LOOT", "TAKE", "GIVE", "MINE", "FIND",
                "SEEK", "SEARCH", "COOK"
        };
        for (String name : removed) {
            boolean threw = false;
            try {
                CompanionCommand.valueOf(name);
            } catch (IllegalArgumentException expected) {
                threw = true;
            }
            check(threw, "removed duplicate/unimplemented constant absent: " + name);
        }

        // All legacy synonyms map to canonical commands
        eq(CompanionCommand.STAY, CompanionCommand.parse("wait"), "alias wait -> STAY");
        eq(CompanionCommand.STAY, CompanionCommand.parse("hold_on"), "alias hold_on -> STAY");
        eq(CompanionCommand.STAY, CompanionCommand.parse("pause"), "alias pause -> STAY");

        eq(CompanionCommand.DEFENSIVE, CompanionCommand.parse("defend"), "alias defend -> DEFENSIVE");
        eq(CompanionCommand.DEFENSIVE, CompanionCommand.parse("defense"), "alias defense -> DEFENSIVE");
        eq(CompanionCommand.DEFENSIVE, CompanionCommand.parse("defend_me"), "alias defend_me -> DEFENSIVE");
        eq(CompanionCommand.DEFENSIVE, CompanionCommand.parse("protect_me"), "alias protect_me -> DEFENSIVE");

        eq(CompanionCommand.WANDER, CompanionCommand.parse("explore"), "alias explore -> WANDER");
        eq(CompanionCommand.WANDER, CompanionCommand.parse("explore_area"), "alias explore_area -> WANDER");

        eq(CompanionCommand.ATTACK, CompanionCommand.parse("fight"), "alias fight -> ATTACK");
        eq(CompanionCommand.ATTACK, CompanionCommand.parse("fighting"), "alias fighting -> ATTACK");
        eq(CompanionCommand.ATTACK, CompanionCommand.parse("combat"), "alias combat -> ATTACK");
        eq(CompanionCommand.ATTACK, CompanionCommand.parse("hunt"), "alias hunt -> ATTACK");
        eq(CompanionCommand.ATTACK, CompanionCommand.parse("hunting"), "alias hunting -> ATTACK");
        eq(CompanionCommand.ATTACK, CompanionCommand.parse("stalk"), "alias stalk -> ATTACK");

        eq(CompanionCommand.RETREAT, CompanionCommand.parse("flee"), "alias flee -> RETREAT");
        eq(CompanionCommand.RETREAT, CompanionCommand.parse("fleeing"), "alias fleeing -> RETREAT");
        eq(CompanionCommand.RETREAT, CompanionCommand.parse("run"), "alias run -> RETREAT");
        eq(CompanionCommand.RETREAT, CompanionCommand.parse("run_away"), "alias run_away -> RETREAT");
        eq(CompanionCommand.RETREAT, CompanionCommand.parse("escape"), "alias escape -> RETREAT");

        eq(CompanionCommand.PICKUP, CompanionCommand.parse("loot"), "alias loot -> PICKUP");
        eq(CompanionCommand.PICKUP, CompanionCommand.parse("collect"), "alias collect -> PICKUP");
        eq(CompanionCommand.PICKUP, CompanionCommand.parse("gather"), "alias gather -> PICKUP");
        eq(CompanionCommand.PICKUP, CompanionCommand.parse("take"), "alias take -> PICKUP");
        eq(CompanionCommand.PICKUP, CompanionCommand.parse("grab"), "alias grab -> PICKUP");
        eq(CompanionCommand.PICKUP, CompanionCommand.parse("hold_item"), "alias hold_item -> PICKUP");

        eq(CompanionCommand.DROP, CompanionCommand.parse("give"), "alias give -> DROP");
        eq(CompanionCommand.DROP, CompanionCommand.parse("hand"), "alias hand -> DROP");
        eq(CompanionCommand.DROP, CompanionCommand.parse("hand_over"), "alias hand_over -> DROP");

        for (String mineAlias : new String[]{
                "mine", "dig", "break", "harvest", "seek", "seeking", "look_for",
                "find", "finding", "locate", "search", "searching", "scan"}) {
            eq(CompanionCommand.SEEK_BLOCK, CompanionCommand.parse(mineAlias), "alias " + mineAlias + " -> SEEK_BLOCK");
        }

        eq(CompanionCommand.SMELT, CompanionCommand.parse("cook"), "alias cook -> SMELT");
        eq(CompanionCommand.SMELT, CompanionCommand.parse("cooking"), "alias cooking -> SMELT");
        eq(CompanionCommand.SMELT, CompanionCommand.parse("prepare_food"), "alias prepare_food -> SMELT");
        eq(CompanionCommand.PATROL, CompanionCommand.parse("scout"), "alias scout -> PATROL");

        for (String dead : new String[]{"dance", "brew", "trade", "sneak", "enchant", "unknown_cmd"}) {
            eq(CompanionCommand.NONE, CompanionCommand.parse(dead), "unimplemented command parses as NONE: " + dead);
        }

        for (CompanionCommand nonInterrupting : new CompanionCommand[]{
                CompanionCommand.NONE, CompanionCommand.PLAN, CompanionCommand.CONTINUE, CompanionCommand.INVENTORY,
                CompanionCommand.SET_NAME, CompanionCommand.SET_SKIN, CompanionCommand.FEMININE,
                CompanionCommand.MASCULINE, CompanionCommand.REMEMBER, CompanionCommand.FORGET,
                CompanionCommand.REVIVE, CompanionCommand.CHUNKS, CompanionCommand.AUTONOMY}) {
            check(!nonInterrupting.interruptsPlanning(), nonInterrupting + " does not interrupt planning");
        }
        for (CompanionCommand interrupting : new CompanionCommand[]{
                CompanionCommand.FOLLOW, CompanionCommand.STAY, CompanionCommand.ATTACK, CompanionCommand.SEEK_BLOCK,
                CompanionCommand.CRAFT, CompanionCommand.SMELT, CompanionCommand.SLEEP, CompanionCommand.WAKE,
                CompanionCommand.PLANT, CompanionCommand.SURFACE, CompanionCommand.COME}) {
            check(interrupting.interruptsPlanning(), interrupting + " interrupts active plan");
        }
    }

    private static void testReplyParserAcks() {
        checkAck("craft", "Crafting.");
        checkAck("smelt", "Smelting.");
        checkAck("cook", "Smelting.");
        checkAck("sleep", "Getting some rest.");
        checkAck("wake", "Up and ready.");
        checkAck("equip", "Swapping gear.");
        checkAck("fish", "Going fishing.");
        checkAck("surface", "Digging up.");
        checkAck("wander", "Looking around.");
    }

    private static void checkAck(String action, String expectedSay) {
        VoiceReply vr = ReplyParser.parse("{\"heard\":\"ok\",\"action\":\"" + action + "\"}");
        eq(expectedSay, vr.say(), "ReplyParser.ack for " + action);
    }

    private static void testInventoryMigrationAllVersions() {
        eq(41, CompanionInventoryMigration.SIZE, "player inventory layout size is 41");
        eq(2, CompanionInventoryMigration.CURRENT_VERSION, "current migration version is 2");

        // 26-slot v1 save: 0..3 armor, 4..7 tools, 8..25 main (18 items)
        List<String> v26 = new ArrayList<>();
        for (int i = 0; i < 4; i++) v26.add("armor_" + i);
        for (int i = 0; i < 4; i++) v26.add("tool_" + i);
        for (int i = 0; i < 18; i++) v26.add("bag_" + i);
        List<String> m26 = CompanionInventoryMigration.migrate(v26, 1, "");
        eq(41, m26.size(), "26-slot migration size");
        for (int i = 0; i < 4; i++) eq("armor_" + i, m26.get(36 + i), "26-slot armor -> " + (36 + i));
        for (int i = 0; i < 4; i++) eq("tool_" + i, m26.get(i), "26-slot tool -> " + i);
        for (int i = 4; i < 9; i++) eq("", m26.get(i), "26-slot hotbar tail free " + i);
        for (int i = 0; i < 18; i++) eq("bag_" + i, m26.get(9 + i), "26-slot main -> " + (9 + i));
        for (int i = 27; i < 36; i++) eq("", m26.get(i), "26-slot extended main free " + i);
        eq("", m26.get(40), "26-slot offhand free");

        // 35-slot v1 save: 0..3 armor, 4..7 tools, 8..34 main (27 items)
        List<String> v35 = new ArrayList<>();
        for (int i = 0; i < 4; i++) v35.add("a" + i);
        for (int i = 0; i < 4; i++) v35.add("t" + i);
        for (int i = 0; i < 27; i++) v35.add("s" + i);
        List<String> m35 = CompanionInventoryMigration.migrate(v35, 1, "");
        eq(41, m35.size(), "35-slot migration size");
        for (int i = 0; i < 4; i++) eq("a" + i, m35.get(36 + i), "35-slot armor -> " + (36 + i));
        for (int i = 0; i < 4; i++) eq("t" + i, m35.get(i), "35-slot tool -> " + i);
        for (int i = 0; i < 27; i++) eq("s" + i, m35.get(9 + i), "35-slot main -> " + (9 + i));
        eq("", m35.get(40), "35-slot offhand free");

        // v2 passthrough: 41 slots verbatim
        List<String> v2 = new ArrayList<>();
        for (int i = 0; i < 41; i++) v2.add("slot_" + i);
        List<String> m2 = CompanionInventoryMigration.migrate(v2, 2, "");
        eq(v2, m2, "v2 41-slot passthrough lossless");
    }

    private static void testBrainDrivePriorityLadder() {
        // DOWNED overrides everything
        eq(Drive.DOWNED, BrainRules.selectDrive(new BrainSnapshot(
                true, false, true, true, 0, 2f, 20f, true, true, true, false, true, true, false, true, true, 5000, 2400)),
                "DOWNED beats critical survival and combat");

        // Critical survival overrides PROTECT & ACTIVE_ORDER
        eq(Drive.SURVIVAL, BrainRules.selectDrive(new BrainSnapshot(
                false, false, true, false, 20, 20f, 20f, false, false, true, false, true, false, true, false, true, 0, 2400)),
                "lava/fire SURVIVAL beats PROTECT");

        // PROTECT beats moderate survival & ACTIVE_ORDER
        eq(Drive.PROTECT, BrainRules.selectDrive(new BrainSnapshot(
                false, false, false, false, 12, 18f, 20f, true, false, true, false, true, false, true, false, true, 0, 2400)),
                "PROTECT beats moderate survival");

        // Passive stance disables PROTECT, letting moderate survival or active order win
        eq(Drive.SURVIVAL, BrainRules.selectDrive(new BrainSnapshot(
                false, false, false, false, 12, 18f, 20f, true, false, true, true, true, false, true, false, true, 0, 2400)),
                "passive stance skips PROTECT -> moderate SURVIVAL");

        // ACTIVE_ORDER beats IDLE_LIFE
        eq(Drive.ACTIVE_ORDER, BrainRules.selectDrive(new BrainSnapshot(
                false, false, false, false, 20, 20f, 20f, false, false, false, false, true, true, false, true, true, 5000, 2400)),
                "ACTIVE_ORDER beats IDLE_LIFE");

        // STAY + autonomy OFF + owner online -> STANDBY even after long idle
        eq(Drive.STANDBY, BrainRules.selectDrive(new BrainSnapshot(
                false, false, false, false, 20, 20f, 20f, false, false, false, false, false, true, false, false, true, 99999, 2400)),
                "STAY + autonomy OFF + owner online remains STANDBY");

        // STAY + autonomy ON -> IDLE_LIFE after delay
        eq(Drive.IDLE_LIFE, BrainRules.selectDrive(new BrainSnapshot(
                false, false, false, false, 20, 20f, 20f, false, false, false, false, false, true, false, true, true, 2400, 2400)),
                "STAY + autonomy ON enters IDLE_LIFE at delay");

        // STAY + autonomy OFF + owner offline -> IDLE_LIFE after delay
        eq(Drive.IDLE_LIFE, BrainRules.selectDrive(new BrainSnapshot(
                false, false, false, false, 20, 20f, 20f, false, false, false, false, false, true, false, false, false, 2400, 2400)),
                "STAY + owner offline enters IDLE_LIFE at delay");

        // FOLLOW + autonomy ON -> IDLE_LIFE after FOLLOW_IDLE_DELAY_TICKS
        eq(Drive.IDLE_LIFE, BrainRules.selectDrive(new BrainSnapshot(
                false, false, false, false, 20, 20f, 20f, false, false, false, false, false, false, true, true, true,
                BrainRules.FOLLOW_IDLE_DELAY_TICKS, 2400)),
                "FOLLOW + autonomy ON enters IDLE_LIFE");
    }

    private static void testIdleChoreSelectionAndLeash() {
        ChoreScheduler sched = new ChoreScheduler();
        eq(Chore.RETURN_HOME, sched.pick(true, true, 100L, c -> true), "outside stay leash forces RETURN_HOME");
        sched.finished(Chore.RETURN_HOME, 100L, true, 0);
        eq(Chore.FETCH_FOOD, sched.pick(true, false, 200L, c -> true), "inside leash picks highest eligible chore");
        eq(Chore.EQUIP, sched.pick(false, false, 200L, c -> c == Chore.EQUIP || c == Chore.SMELT), "follow picks EQUIP only");
        check(IdleLifeRules.targetInLeash(112, 64, 100, 100, 64, 100, 12, 4), "exact 12-block horizontal edge inside leash");
        check(!IdleLifeRules.targetInLeash(113, 64, 100, 100, 64, 100, 12, 4), "13 blocks outside 12-block leash");
    }

    private static void testPackagingAndCleanupInvariants() throws Exception {
        Path root = Files.exists(Path.of("fabric/build.gradle")) ? Path.of(".") : Path.of("..");
        check(!Files.exists(root.resolve("common/src/main/java/com/example/companionmod/entity/ai/CompanionBuildGoal.java")),
                "legacy CompanionBuildGoal.java removed");

        String fabricMod = Files.readString(root.resolve("fabric/src/main/resources/fabric.mod.json"));
        check(fabricMod.contains("\">=26.1.2 <26.4\""), "fabric.mod.json declares >=26.1.2 <26.4");

        String neoToml = Files.readString(root.resolve("neoforge/src/main/resources/META-INF/neoforge.mods.toml"));
        check(neoToml.contains("\"[26.1.2,26.4)\""), "neoforge.mods.toml declares [26.1.2,26.4)");

        String commonGradle = Files.readString(root.resolve("common/build.gradle"));
        check(!commonGradle.contains("dev.architectury:architectury"), "common/build.gradle drops unused architectury dependency");

        String fabricGradle = Files.readString(root.resolve("fabric/build.gradle"));
        check(!fabricGradle.contains("include project(\":common\")"), "fabric/build.gradle drops redundant nested common include");
    }

    private static void check(boolean cond, String label) {
        checks++;
        if (!cond) throw new AssertionError("FAILED: " + label);
    }

    private static void eq(Object expected, Object actual, String label) {
        checks++;
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("FAILED: " + label + " expected=" + expected + " actual=" + actual);
        }
    }
}
