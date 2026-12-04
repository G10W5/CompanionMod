import com.example.companionmod.entity.movement.MovementRules;
import com.example.companionmod.entity.movement.MovementRules.LookPriority;
import com.example.companionmod.entity.movement.MovementRules.ObstacleAction;

import java.util.Objects;

/** Plain-Java unit tests for Phase 2 movement, swimming/climbing, look priority, and obstacle rules. */
public class Phase2Test {
    private static int checks;

    public static void main(String[] args) {
        testSprintAndSprintJump();
        testSwimAndClimb();
        testLookPriorityAndAngles();
        testObstacleClassification();
        System.out.println("Phase2Test: ALL PASSED (" + checks + " checks)");
    }

    private static void testSprintAndSprintJump() {
        check(MovementRules.canSprint(7, false, false, false, false, false), "food=7 clear can sprint");
        check(!MovementRules.canSprint(6, false, false, false, false, false), "food<=6 blocks sprint");
        check(!MovementRules.canSprint(20, true, false, false, false, false), "water blocks sprint");
        check(!MovementRules.canSprint(20, false, true, false, false, false), "climbable blocks sprint");
        check(!MovementRules.canSprint(20, false, false, true, false, false), "usingItem blocks sprint");
        check(!MovementRules.canSprint(20, false, false, false, true, false), "injured blocks sprint");
        check(!MovementRules.canSprint(20, false, false, false, false, true), "sitting blocks sprint");

        check(!MovementRules.shouldSprint(6.5 * 6.5, 20, false, false, false, false, false), "at 6.5m does not sprint");
        check(MovementRules.shouldSprint(6.51 * 6.51, 20, false, false, false, false, false), "beyond 6.5m sprints");

        check(MovementRules.shouldSprintJump(true, true, true, true, 0.02, 10.1 * 10.1, 0), "all gates true -> sprint jump");
        check(!MovementRules.shouldSprintJump(false, true, true, true, 0.02, 121, 0), "not sprinting");
        check(!MovementRules.shouldSprintJump(true, false, true, true, 0.02, 121, 0), "not grounded");
        check(!MovementRules.shouldSprintJump(true, true, false, true, 0.02, 121, 0), "low ceiling");
        check(!MovementRules.shouldSprintJump(true, true, true, false, 0.02, 121, 0), "turn ahead");
        check(!MovementRules.shouldSprintJump(true, true, true, true, 0.008, 121, 0), "speed too low");
        check(!MovementRules.shouldSprintJump(true, true, true, true, 0.02, 10.0 * 10.0, 0), "too close <= 10m");
        check(!MovementRules.shouldSprintJump(true, true, true, true, 0.02, 121, 1), "cooldown active");
    }

    private static void testSwimAndClimb() {
        check(!MovementRules.shouldSwimUp(false, true, 64.0, 66.0, true), "not in water never swims");
        check(MovementRules.shouldSwimUp(true, true, 64.0, 63.0, false), "underwater swims up");
        check(MovementRules.shouldSwimUp(true, false, 64.0, 64.5, false), "target above swims up");
        check(MovementRules.shouldSwimUp(true, false, 64.0, 64.0, true), "shore horizontal collision swims up");
        check(!MovementRules.shouldSwimUp(true, false, 64.0, 64.2, false), "surface level stay afloat");

        eq(0, MovementRules.climbDirection(false, 64.0, 70.0), "off climbable");
        eq(1, MovementRules.climbDirection(true, 64.0, 64.5), "climb up");
        eq(-1, MovementRules.climbDirection(true, 64.0, 63.2), "climb down");
        eq(0, MovementRules.climbDirection(true, 64.0, 64.2), "climb hold/step-off");
    }

    private static void testLookPriorityAndAngles() {
        // Hold expired: any valid priority preempts
        for (LookPriority incoming : LookPriority.values()) {
            check(MovementRules.canPreemptLook(LookPriority.COMBAT, 0, incoming), "expired allows " + incoming);
        }
        check(!MovementRules.canPreemptLook(LookPriority.IDLE, 0, null), "null incoming rejected");

        // Hold active: >= wins, < loses
        for (LookPriority active : LookPriority.values()) {
            for (LookPriority incoming : LookPriority.values()) {
                boolean expected = incoming.ordinal() >= active.ordinal();
                eq(expected, MovementRules.canPreemptLook(active, 5, incoming),
                        "active=" + active + " vs incoming=" + incoming);
            }
        }

        near(-180.0f, MovementRules.wrapDegrees(180.0f), "wrap +180 -> -180");
        near(-180.0f, MovementRules.wrapDegrees(-180.0f), "wrap -180 -> -180");
        near(-180.0f, MovementRules.wrapDegrees(540.0f), "wrap +540 -> -180");
        near(175.0f, MovementRules.wrapDegrees(-185.0f), "wrap -185 -> +175");
        near(-175.0f, MovementRules.wrapDegrees(185.0f), "wrap +185 -> -175");

        // Shortest-arc turn across +/-180 seam
        near(-180.0f, MovementRules.clampTurnStep(-175.0f, 175.0f, 5.0f), "turn -175 toward +175 by 5");
        near(175.0f, MovementRules.clampTurnStep(-175.0f, 175.0f, 15.0f), "turn -175 arrives +175");
        near(-179.0f, MovementRules.clampTurnStep(175.0f, -175.0f, 6.0f), "turn +175 toward -175 by 6");

        // Minecraft yaw: south (+Z) = 0 deg, east (+X) = -90 deg
        check(MovementRules.isAimedWithin(0, 65, 0, 0f, 0f, 0, 65, 10, 5.0), "aimed south at 0 yaw");
        check(MovementRules.isAimedWithin(0, 65, 0, 360f, 0f, 0, 65, 10, 5.0), "wrapped yaw 360 aimed south");
        check(MovementRules.isAimedWithin(0, 65, 0, -90f, -45f, 10, 75, 0, 1.0), "aimed east & 45 up");
        check(!MovementRules.isAimedWithin(0, 65, 0, 20f, 0f, 0, 65, 10, 10.0), "off-yaw fails");
        check(!MovementRules.isAimedWithin(0, 65, 0, 0f, 25f, 0, 65, 10, 10.0), "off-pitch fails");
        check(MovementRules.isAimedWithin(5, 65, 5, 123f, 45f, 5, 65, 5, 1.0), "zero distance returns true");
    }

    private static void testObstacleClassification() {
        eq(ObstacleAction.DETOUR_HAZARD,
                MovementRules.classifyObstacle(true, 1, true, true, true, true),
                "hazard dominates obstacle priority");
        eq(ObstacleAction.DIG_WALL,
                MovementRules.classifyObstacle(true, 1, true, true, true, false),
                "1-block wall -> dig");
        eq(ObstacleAction.DIG_WALL,
                MovementRules.classifyObstacle(true, 2, true, true, true, false),
                "2-block wall -> dig");
        eq(ObstacleAction.BRIDGE_GAP,
                MovementRules.classifyObstacle(true, 3, true, true, true, false),
                "3-block wall skipped -> bridge gap");
        eq(ObstacleAction.NONE,
                MovementRules.classifyObstacle(true, 3, true, false, true, false),
                "gap/pillar without scaffold -> NONE");
        eq(ObstacleAction.PILLAR_UP,
                MovementRules.classifyObstacle(false, 0, false, true, true, false),
                "target high above with scaffold -> pillar");
        eq(ObstacleAction.NONE,
                MovementRules.classifyObstacle(true, 0, false, false, false, false),
                "no actionable obstacle -> NONE");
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

    private static void near(float want, float got, String msg) {
        checks++;
        if (Math.abs(want - got) > 1e-4f) {
            throw new AssertionError("FAIL [" + msg + "]: expected=" + want + " got=" + got);
        }
    }
}
