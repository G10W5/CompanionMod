import com.example.companionmod.command.CompanionCommand;
import com.example.companionmod.entity.brain.BrainRules;
import com.example.companionmod.entity.brain.BrainRules.BrainSnapshot;
import com.example.companionmod.entity.brain.BrainRules.Drive;
import com.example.companionmod.entity.combat.CombatRules;
import com.example.companionmod.entity.combat.CombatRules.Threat;
import com.example.companionmod.entity.movement.MovementRules;
import com.example.companionmod.voice.PlanParser;

import java.util.List;
import java.util.Objects;

/** Plain-Java unit tests for Phase 4 brain drives, group combat rules, player swimming, and command/plan parsing. */
public class Phase4Test {
    private static int checks;

    public static void main(String[] args) {
        testBrainDrivePriority();
        testIdleLifeAndPlanPauseRules();
        testCombatRetargeting();
        testCombatGroupKitingAndCreepers();
        testPlayerSwimmingAndShoreVault();
        testAutonomyCommandsAndSkillPlanOps();
        System.out.println("Phase4Test: ALL PASSED (" + checks + " checks)");
    }

    private static BrainSnapshot baseSnapshot() {
        return new BrainSnapshot(
                false, false, false, false,
                20, 20.0f, 20.0f, false, false,
                false, false, false,
                false, true, false, true,
                0L, BrainRules.STAY_IDLE_DELAY_TICKS
        );
    }

    private static void testBrainDrivePriority() {
        // DOWNED beats everything
        eq(Drive.DOWNED, BrainRules.selectDrive(new BrainSnapshot(
                true, false, true, true, 1, 1.0f, 20.0f, true, false,
                true, false, true, true, false, true, true, 5000L, 2400)),
                "injured -> DOWNED");

        // Critical survival (lava, low air, starving with food, critically injured with food)
        eq(Drive.SURVIVAL, BrainRules.selectDrive(new BrainSnapshot(
                false, false, true, false, 20, 20.0f, 20.0f, false, false,
                true, false, true, false, true, true, true, 0L, 2400)),
                "lava/fire beats protect -> SURVIVAL");
        eq(Drive.SURVIVAL, BrainRules.selectDrive(new BrainSnapshot(
                false, false, false, true, 20, 20.0f, 20.0f, false, false,
                true, false, false, false, true, true, true, 0L, 2400)),
                "low air beats protect -> SURVIVAL");
        eq(Drive.SURVIVAL, BrainRules.selectDrive(new BrainSnapshot(
                false, false, false, false, 6, 16.0f, 20.0f, true, false,
                true, false, false, false, true, true, true, 0L, 2400)),
                "food <= 6 with food -> critical SURVIVAL");
        eq(Drive.SURVIVAL, BrainRules.selectDrive(new BrainSnapshot(
                false, false, false, false, 15, 8.0f, 20.0f, true, false,
                true, false, false, false, true, true, true, 0L, 2400)),
                "hp <= 40% with food -> critical SURVIVAL");

        // Threat beats moderate hunger & active orders unless passive/sitting
        eq(Drive.PROTECT, BrainRules.selectDrive(new BrainSnapshot(
                false, false, false, false, 12, 14.0f, 20.0f, true, false,
                true, false, true, false, true, true, true, 0L, 2400)),
                "combat threat beats moderate hunger and orders -> PROTECT");
        eq(Drive.SURVIVAL, BrainRules.selectDrive(new BrainSnapshot(
                false, false, false, false, 12, 14.0f, 20.0f, true, false,
                true, true, true, false, true, true, true, 0L, 2400)),
                "passive stance ignores combat -> moderate SURVIVAL");
        eq(Drive.SURVIVAL, BrainRules.selectDrive(new BrainSnapshot(
                false, false, false, false, 12, 18.0f, 20.0f, true, false,
                false, false, true, false, true, true, true, 0L, 2400)),
                "moderate hunger <= 14 beats active order -> SURVIVAL");
        eq(Drive.SURVIVAL, BrainRules.selectDrive(new BrainSnapshot(
                false, false, false, false, 19, 13.0f, 20.0f, true, false,
                false, false, true, false, true, true, true, 0L, 2400)),
                "hp < 70% needing food -> moderate SURVIVAL");
        eq(Drive.ACTIVE_ORDER, BrainRules.selectDrive(new BrainSnapshot(
                false, false, false, false, 6, 10.0f, 20.0f, false, false,
                false, false, true, false, true, true, true, 0L, 2400)),
                "no food in bag -> stays on ACTIVE_ORDER");

        eq(Drive.STANDBY, BrainRules.selectDrive(baseSnapshot()), "default idle -> STANDBY");
    }

    private static void testIdleLifeAndPlanPauseRules() {
        // STAY + autonomy OFF + owner online -> STANDBY forever
        eq(Drive.STANDBY, BrainRules.selectDrive(new BrainSnapshot(
                false, false, false, false, 20, 20.0f, 20.0f, false, false,
                false, false, false, true, false, false, true, 10000L, 2400)),
                "STAY + autonomy OFF + owner online stays STANDBY");

        // STAY + autonomy ON waits for 2400 ticks (~2 min)
        eq(Drive.STANDBY, BrainRules.selectDrive(new BrainSnapshot(
                false, false, false, false, 20, 20.0f, 20.0f, false, false,
                false, false, false, true, false, true, true, 2399L, 2400)),
                "STAY + autonomy ON before delay stays STANDBY");
        eq(Drive.IDLE_LIFE, BrainRules.selectDrive(new BrainSnapshot(
                false, false, false, false, 20, 20.0f, 20.0f, false, false,
                false, false, false, true, false, true, true, 2400L, 2400)),
                "STAY + autonomy ON after 2400t enters IDLE_LIFE");

        // STAY + owner offline enters IDLE_LIFE even if autonomy toggle is OFF
        eq(Drive.IDLE_LIFE, BrainRules.selectDrive(new BrainSnapshot(
                false, false, false, false, 20, 20.0f, 20.0f, false, false,
                false, false, false, true, false, false, false, 2400L, 2400)),
                "STAY + owner offline after 2400t enters IDLE_LIFE");

        // FOLLOW + autonomy ON enters IDLE_LIFE after 400t
        eq(Drive.STANDBY, BrainRules.selectDrive(new BrainSnapshot(
                false, false, false, false, 20, 20.0f, 20.0f, false, false,
                false, false, false, false, true, true, true, 399L, 2400)),
                "FOLLOW + autonomy ON at 399t stays STANDBY");
        eq(Drive.IDLE_LIFE, BrainRules.selectDrive(new BrainSnapshot(
                false, false, false, false, 20, 20.0f, 20.0f, false, false,
                false, false, false, false, true, true, true, 400L, 2400)),
                "FOLLOW + autonomy ON at 400t enters IDLE_LIFE");

        // Sitting never enters idle life
        eq(Drive.STANDBY, BrainRules.selectDrive(new BrainSnapshot(
                false, true, false, false, 20, 20.0f, 20.0f, false, false,
                false, false, false, false, false, true, false, 5000L, 2400)),
                "sitting never enters IDLE_LIFE");

        check(BrainRules.shouldPausePlanForDrive(Drive.DOWNED), "DOWNED pauses plan");
        check(BrainRules.shouldPausePlanForDrive(Drive.SURVIVAL), "SURVIVAL pauses plan");
        check(BrainRules.shouldPausePlanForDrive(Drive.PROTECT), "PROTECT pauses plan");
        check(!BrainRules.shouldPausePlanForDrive(Drive.ACTIVE_ORDER), "ACTIVE_ORDER does not pause plan");
        check(BrainRules.shouldInterruptIdleSkill(Drive.ACTIVE_ORDER), "ACTIVE_ORDER interrupts idle skill");
        check(!BrainRules.shouldInterruptIdleSkill(Drive.IDLE_LIFE), "IDLE_LIFE keeps idle skill");
        check(!BrainRules.shouldInterruptIdleSkill(Drive.STANDBY), "STANDBY keeps idle skill");
    }

    private static void testCombatRetargeting() {
        Threat farTarget = new Threat(1, 7.0, 0.0, 49.0, false, false, true, false, true);
        Threat midTarget = new Threat(2, 4.0, 0.0, 16.0, false, false, true, false, true);
        Threat nearInReach = new Threat(3, 2.2, 0.0, 4.84, false, false, true, false, true);
        Threat jitterClose = new Threat(4, 3.8, 0.0, 14.44, false, false, true, false, true);

        // Retargets when current target is out of reach and candidate enters reach
        check(CombatRules.shouldRetarget(1, 49.0, false, nearInReach), "switches to threat inside reach");
        // Rejects tiny difference (4.0 vs 3.8 = 0.2m < hysteresis 0.55) to prevent target jitter
        check(!CombatRules.shouldRetarget(2, 16.0, false, jitterClose), "hysteresis blocks tiny distance jitter");
        // Forced target stays locked unless a melee enemy is directly in face (< 2.5m and noticeably closer)
        check(!CombatRules.shouldRetarget(2, 16.0, true, new Threat(5, 3.0, 0.0, 9.0, false, false, true, false, true)),
                "forced target resists moderate closer enemy");
        check(CombatRules.shouldRetarget(2, 16.0, true, nearInReach),
                "forced target temporarily yields to point-blank crowd");

        // Group selection prefers non-fusing close threat over fusing creeper
        Threat fusingCreeper = new Threat(10, 1.5, 0.0, 2.25, true, false, true, false, true);
        Threat closeZombie = new Threat(11, 2.0, 0.0, 4.0, false, false, true, false, true);
        eq(11, CombatRules.pickClosestThreat(1, 49.0, false, List.of(farTarget, fusingCreeper, closeZombie)),
                "picks closest non-fusing threat over fusing creeper");
    }

    private static void testCombatGroupKitingAndCreepers() {
        // Two zombies pinching from East (+2, 0) and North (0, +2) -> escape should move South-West (-X, -Z)
        List<Threat> pack = List.of(
                new Threat(1, 2.0, 0.0, 4.0, false, false, true, false, true),
                new Threat(2, 0.0, 2.0, 4.0, false, false, true, false, true)
        );
        double[] esc = CombatRules.computeGroupSpacingVector(0.0, 0.0, pack, 5.0, 1);
        double mag = Math.hypot(esc[0], esc[1]);
        near(1.0, mag, "group escape vector normalized");
        check(esc[0] < 0.0 && esc[1] < 0.0, "escape points away from both North and East threats");

        // Fusing creeper carries double weight over equidistant skeleton
        List<Threat> mixed = List.of(
                new Threat(1, -3.0, 0.0, 9.0, true, false, true, false, true),
                new Threat(2, 3.0, 0.0, 9.0, false, true, true, false, true)
        );
        double[] creeperEsc = CombatRules.computeGroupSpacingVector(0.0, 0.0, mixed, 6.0, 1);
        check(creeperEsc[0] > 0.2, "fusing creeper repulsion dominates equidistant skeleton");

        // Kiting triggers
        check(CombatRules.shouldKite(2.0 * 2.0, 0, false), "crowding < 2.45m kites even off cooldown");
        check(CombatRules.shouldKite(2.0 * 2.0, 0, true), "crowding < 2.45m kites even against ranged target");
        check(CombatRules.shouldKite(2.7 * 2.7, 6, false), "cooldown > 2t inside 2.95m kites melee");
        check(!CombatRules.shouldKite(2.7 * 2.7, 0, false), "ready to swing at 2.7m does not kite");
        check(!CombatRules.shouldKite(2.7 * 2.7, 6, true), "ranged target at 2.7m does not trigger melee cooldown kite");
    }

    private static void testPlayerSwimmingAndShoreVault() {
        check(MovementRules.shouldPlayerSwim(true, 1.0, 25.0, 20, false, false, false),
                "deep water + moving + food > 6 triggers player swim");
        check(!MovementRules.shouldPlayerSwim(true, 0.3, 25.0, 20, false, false, false),
                "shallow puddle does not enter full swim pose");
        check(!MovementRules.shouldPlayerSwim(true, 1.0, 25.0, 6, false, false, false),
                "food <= 6 blocks sprint-swim");
        check(!MovementRules.shouldPlayerSwim(true, 1.0, 25.0, 20, true, false, false),
                "near shore exit drops swim pose to vault onto bank");
        check(!MovementRules.shouldPlayerSwim(true, 1.0, 1.5, 20, false, false, false),
                "near destination treads water instead of sprint-swimming");

        check(MovementRules.shouldVaultShore(true, 63.1, 64.0, 1.4, false),
                "near 1-block higher dry shore triggers vault");
        check(MovementRules.shouldVaultShore(true, 63.0, 64.0, 2.0, true),
                "horizontal collision against nearby bank triggers vault");
        check(!MovementRules.shouldVaultShore(true, 63.0, 65.0, 1.2, true),
                "2-block cliff above water is not a direct vault");

        double[] vault = MovementRules.computeShoreVaultVelocity(0.05, 0.0, -0.02, 1.0, 0.0, true);
        check(vault[1] >= 0.42, "surface vault supplies strong upward boost onto shore");
        check(vault[0] > 0.15, "surface vault pushes horizontally onto shore");

        check(MovementRules.computeSwimVerticalVelocity(60.0, 63.0, 0.0, true) >= 0.14,
                "low air gently rises toward surface");
        check(MovementRules.computeSwimVerticalVelocity(64.0, 62.0, 0.0, false) < 0.0,
                "diving target descends smoothly");

        check(!MovementRules.isShoreTowardGoal(1.5, 0.5, 0.5, 0.5, 10.5, 0.5),
                "near bank behind swimmer is skipped when crossing river");
        check(MovementRules.isShoreTowardGoal(9.2, 0.5, 10.5, 0.5, 10.5, 0.5),
                "far bank ahead of swimmer triggers shore vault");
    }

    private static void testAutonomyCommandsAndSkillPlanOps() {
        eq(CompanionCommand.AUTONOMY, CompanionCommand.parse("autonomy"), "parse autonomy");
        eq(CompanionCommand.AUTONOMY, CompanionCommand.parse("auto"), "parse auto");
        eq(CompanionCommand.AUTONOMY, CompanionCommand.parse("set_autonomy"), "parse set_autonomy");
        check(!CompanionCommand.AUTONOMY.interruptsPlanning(), "AUTONOMY does not interrupt active plans");
        eq(CompanionCommand.COME, CompanionCommand.parse("come"), "parse come");

        PlanParser.Plan p = PlanParser.parse(
                "{\"goal\":\"gear up\",\"steps\":["
                        + "{\"op\":\"craft\",\"arg\":\"torch\",\"seconds\":20},"
                        + "{\"op\":\"forge\",\"arg\":\"iron_ore\"},"
                        + "{\"op\":\"bake\",\"arg\":\"beef\"},"
                        + "{\"op\":\"equip\",\"arg\":\"best\"},"
                        + "{\"op\":\"nap\"},"
                        + "{\"op\":\"wake\"}]}",
                false);
        eq(6, p.steps().size(), "all 6 new skill ops parsed");
        eq("craft", p.steps().get(0).op(), "craft op");
        eq("torch", p.steps().get(0).arg(), "craft arg");
        eq("smelt", p.steps().get(1).op(), "forge -> smelt alias");
        eq("cook", p.steps().get(2).op(), "bake -> cook alias");
        eq("equip", p.steps().get(3).op(), "equip op");
        eq("sleep", p.steps().get(4).op(), "nap -> sleep alias");
        eq("wake", p.steps().get(5).op(), "wake op");
        eq(0, p.steps().get(5).seconds(), "wake allows 0s instant step");
    }

    private static void check(boolean cond, String msg) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + msg);
    }

    private static void eq(Object exp, Object act, String msg) {
        checks++;
        if (!Objects.equals(exp, act)) {
            throw new AssertionError("FAIL [" + msg + "]: expected=" + exp + " actual=" + act);
        }
    }

    private static void near(double exp, double act, String msg) {
        checks++;
        if (Math.abs(exp - act) > 0.01) {
            throw new AssertionError("FAIL [" + msg + "]: expected=" + exp + " actual=" + act);
        }
    }
}
