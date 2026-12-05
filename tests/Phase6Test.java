import com.example.companionmod.world.MultiplayerRules;
import com.example.companionmod.world.MultiplayerRules.DuplicateAction;
import com.example.companionmod.world.MultiplayerRules.PerPlayerCooldown;
import com.example.companionmod.world.MultiplayerRules.TicketLedger;
import com.example.companionmod.world.MultiplayerRules.TicketLedger.TicketDelta;

import java.util.Objects;
import java.util.UUID;

/** Plain-Java unit tests for Phase 6 multiplayer ownership, PvP/griefing, 1-per-player registry, ticket ref-counting, and cooldowns. */
public class Phase6Test {
    private static int checks;

    public static void main(String[] args) {
        testControlAndMenuAuthorization();
        testReviveAndPvpHurtProtection();
        testTargetingAndMonsterAggroRules();
        testRegistryClaimRules();
        testTicketLedgerRefCountingAndPurge();
        testPerPlayerCooldowns();
        System.out.println("Phase6Test: ALL PASSED (" + checks + " checks)");
    }

    private static void testControlAndMenuAuthorization() {
        UUID owner = UUID.randomUUID();
        UUID stranger = UUID.randomUUID();

        // Command control
        check(MultiplayerRules.canControlCompanion(owner, owner, true, false), "owner alive non-spectator controls companion");
        check(!MultiplayerRules.canControlCompanion(stranger, owner, true, false), "non-owner cannot control companion");
        check(!MultiplayerRules.canControlCompanion(owner, null, true, false), "unowned companion rejects control");
        check(!MultiplayerRules.canControlCompanion(null, owner, true, false), "null actor rejected");
        check(!MultiplayerRules.canControlCompanion(owner, owner, false, false), "dead owner cannot control");
        check(!MultiplayerRules.canControlCompanion(owner, owner, true, true), "spectator owner cannot control");

        // Menu open / keep valid
        check(MultiplayerRules.canOpenOrKeepMenu(owner, owner, true, true, 64.0, false), "menu valid at exact 8.0-block radius");
        check(!MultiplayerRules.canOpenOrKeepMenu(owner, owner, true, true, 64.01, false), "menu closes past 8.0 blocks");
        check(!MultiplayerRules.canOpenOrKeepMenu(stranger, owner, true, true, 1.0, false), "stranger blocked from menu");
        check(!MultiplayerRules.canOpenOrKeepMenu(owner, owner, false, true, 1.0, false), "dead companion closes menu");
        check(!MultiplayerRules.canOpenOrKeepMenu(owner, owner, true, false, 1.0, false), "cross-dimension menu rejected");
        check(!MultiplayerRules.canOpenOrKeepMenu(owner, owner, true, true, 1.0, true), "spectator viewer blocked from menu");
        check(!MultiplayerRules.canOpenOrKeepMenu(owner, owner, true, true, Double.NaN, false), "NaN distance rejected");
    }

    private static void testReviveAndPvpHurtProtection() {
        UUID owner = UUID.randomUUID();
        UUID stranger = UUID.randomUUID();

        // Revive checks
        check(MultiplayerRules.canRevive(owner, owner, true, true, true, 49.0, false), "owner revives injured companion within 7 blocks");
        check(!MultiplayerRules.canRevive(stranger, owner, true, true, true, 1.0, false), "non-owner cannot revive");
        check(!MultiplayerRules.canRevive(owner, owner, true, true, false, 1.0, false), "cross-dim revive at same coords rejected");
        check(!MultiplayerRules.canRevive(owner, owner, true, true, true, 49.01, false), "revive >7 blocks rejected");
        check(!MultiplayerRules.canRevive(owner, owner, false, true, true, 1.0, false), "cannot revive non-injured");
        check(!MultiplayerRules.canRevive(owner, owner, true, false, true, 1.0, false), "cannot revive dead companion");
        check(!MultiplayerRules.canRevive(owner, owner, true, true, true, 1.0, true), "spectator cannot revive");

        // Hurt / PvP / offline griefing checks
        check(MultiplayerRules.canHurtCompanion(null, owner, false, false, false, false), "mob/env damage allowed regardless of PvP");
        check(MultiplayerRules.canHurtCompanion(owner, owner, false, false, true, false), "owner friendly-fire kept");
        check(MultiplayerRules.canHurtCompanion(stranger, owner, true, false, false, false), "/kill and void bypass allowed");
        check(!MultiplayerRules.canHurtCompanion(stranger, owner, false, false, true, true), "non-owner blocked when PvP OFF");
        check(!MultiplayerRules.canHurtCompanion(stranger, owner, false, true, false, true), "non-owner blocked when owner offline");
        check(!MultiplayerRules.canHurtCompanion(stranger, owner, false, true, true, false), "non-owner blocked when same-team / !canHarmOwner");
        check(MultiplayerRules.canHurtCompanion(stranger, owner, false, true, true, true), "non-owner allowed when PvP ON + owner online + enemy");
    }

    private static void testTargetingAndMonsterAggroRules() {
        // Target entity checks
        check(!MultiplayerRules.canCompanionTargetEntity(true, false, false, false, false, false, false, true, true), "cannot target self");
        check(!MultiplayerRules.canCompanionTargetEntity(false, true, false, false, false, false, false, true, true), "cannot target owner");
        check(!MultiplayerRules.canCompanionTargetEntity(false, false, true, false, false, false, false, true, true), "cannot target another companion");
        check(!MultiplayerRules.canCompanionTargetEntity(false, false, false, true, true, false, false, true, true), "cannot target creative/spectator");
        check(!MultiplayerRules.canCompanionTargetEntity(false, false, false, false, false, true, false, true, true), "cannot target owner's tamed pet");
        check(!MultiplayerRules.canCompanionTargetEntity(false, false, false, true, false, false, false, false, true), "cannot target player when PvP OFF");
        check(!MultiplayerRules.canCompanionTargetEntity(false, false, false, true, false, false, false, true, false), "cannot target ally player");
        check(MultiplayerRules.canCompanionTargetEntity(false, false, false, true, false, false, false, true, true), "can target enemy player when PvP ON");
        check(!MultiplayerRules.canCompanionTargetEntity(false, false, false, false, false, false, true, false, true), "cannot target other player's pet when PvP OFF");
        check(!MultiplayerRules.canCompanionTargetEntity(false, false, false, false, false, false, true, true, false), "cannot target ally player's pet");
        check(MultiplayerRules.canCompanionTargetEntity(false, false, false, false, false, false, true, true, true), "can target enemy player's pet when PvP ON");
        check(MultiplayerRules.canCompanionTargetEntity(false, false, false, false, false, false, false, false, false), "can target hostile mob even when PvP OFF");

        // Monster aggro claiming rules
        check(!MultiplayerRules.shouldClaimMonsterTarget(true, false, false, false, true, 4.0, 100.0), "already targeting us -> false");
        check(!MultiplayerRules.shouldClaimMonsterTarget(false, true, false, false, true, 4.0, 100.0), "else branch never steals owner");
        check(!MultiplayerRules.shouldClaimMonsterTarget(false, false, true, false, true, 9.0, 100.0), "no ping-pong steal from nearby companion <= 24 blocks");
        check(MultiplayerRules.shouldClaimMonsterTarget(false, false, true, false, true, 9.0, 25.0 * 25.0), "pulls stale monster >24 blocks from other companion");
        check(!MultiplayerRules.shouldClaimMonsterTarget(false, false, false, true, true, 9.0, 100.0), "does not steal close fight from another player <= 16 blocks");
        check(MultiplayerRules.shouldClaimMonsterTarget(false, false, false, true, true, 9.0, 20.0 * 20.0), "pulls stale monster >16 blocks from another player");
        check(MultiplayerRules.shouldClaimMonsterTarget(false, false, false, false, false, 9.0, 20.0), "claims closer non-companion non-player target");
    }

    private static void testRegistryClaimRules() {
        UUID entityA = UUID.randomUUID();
        UUID entityB = UUID.randomUUID();
        UUID owner = UUID.randomUUID();

        eq(DuplicateAction.KEEP, MultiplayerRules.evaluateRegistryClaim(entityA, null, null), "unowned -> KEEP");
        eq(DuplicateAction.KEEP, MultiplayerRules.evaluateRegistryClaim(null, owner, null), "null entity -> KEEP");
        eq(DuplicateAction.REGISTER_AS_OWNER_COMPANION, MultiplayerRules.evaluateRegistryClaim(entityA, owner, null), "missing registry -> register");
        eq(DuplicateAction.KEEP, MultiplayerRules.evaluateRegistryClaim(entityA, owner, entityA), "matching registry -> KEEP");
        eq(DuplicateAction.DISCARD_STALE_COPY, MultiplayerRules.evaluateRegistryClaim(entityB, owner, entityA), "mismatched copy -> discard");

        check(MultiplayerRules.isRegistryEntryMatching(owner, UUID.fromString(owner.toString())), "matching owner accepted");
        check(!MultiplayerRules.isRegistryEntryMatching(owner, UUID.randomUUID()), "different owner rejected");
        check(!MultiplayerRules.isRegistryEntryMatching(null, owner), "null expected owner rejected");
        check(!MultiplayerRules.isRegistryEntryMatching(owner, null), "null actual owner rejected");
    }

    private static void testTicketLedgerRefCountingAndPurge() {
        TicketLedger<String, Long> ledger = new TicketLedger<>();
        UUID c1 = UUID.randomUUID();
        UUID c2 = UUID.randomUUID();
        UUID untracked = UUID.randomUUID();

        // First companion claims chunk (0, 0) in overworld -> adds ticket
        TicketDelta<String, Long> d1 = ledger.update(c1, "overworld", 0L);
        check(d1.hasAdded() && !d1.hasRemoved(), "c1 first add emits addedDelta");
        eq(1, ledger.holdersCount("overworld", 0L), "1 holder on chunk 0");
        eq(1, ledger.trackedCount(), "1 tracked companion");

        // Re-updating same (dim, chunk) is a no-op
        TicketDelta<String, Long> dSame = ledger.update(c1, "overworld", 0L);
        check(!dSame.hasAdded() && !dSame.hasRemoved(), "same chunk update is no-op");

        // Second companion joins same chunk -> no duplicate addTicketWithRadius!
        TicketDelta<String, Long> d2 = ledger.update(c2, "overworld", 0L);
        check(!d2.hasAdded() && !d2.hasRemoved(), "c2 sharing chunk emits no duplicate add");
        eq(2, ledger.holdersCount("overworld", 0L), "2 holders on chunk 0");

        // c1 leaves -> ticket stays because c2 still holds chunk 0
        TicketDelta<String, Long> rel1 = ledger.release(c1);
        check(!rel1.hasRemoved() && !rel1.hasAdded(), "releasing c1 keeps shared ticket alive");
        eq(1, ledger.holdersCount("overworld", 0L), "1 holder remaining");

        // Untracked companion removed on same chunk while c2 holds it -> purge does NOT remove c2's ticket!
        TicketDelta<String, Long> purgeShared = ledger.releaseOrPurge(untracked, "overworld", 0L);
        check(!purgeShared.hasRemoved(), "untracked purge respects active holder c2");

        // c2 moves across chunk boundary -> removes old chunk 0, adds new chunk 1
        TicketDelta<String, Long> move = ledger.update(c2, "overworld", 1L);
        check(move.hasRemoved() && "overworld".equals(move.removedDim()) && Long.valueOf(0L).equals(move.removedChunk()),
                "chunk move removes old chunk 0");
        check(move.hasAdded() && "overworld".equals(move.addedDim()) && Long.valueOf(1L).equals(move.addedChunk()),
                "chunk move adds new chunk 1");
        eq(0, ledger.holdersCount("overworld", 0L), "chunk 0 empty");
        eq(1, ledger.holdersCount("overworld", 1L), "chunk 1 has c2");

        // Now untracked companion purged on chunk 0 (no active holder) -> removes persisted ticket cleanly!
        TicketDelta<String, Long> purgeEmpty = ledger.releaseOrPurge(untracked, "overworld", 0L);
        check(purgeEmpty.hasRemoved() && "overworld".equals(purgeEmpty.removedDim()) && Long.valueOf(0L).equals(purgeEmpty.removedChunk()),
                "untracked purge emits remove when 0 holders exist");

        // Cross-dimension move removes old dim ticket and adds new dim ticket
        TicketDelta<String, Long> dimMove = ledger.update(c2, "the_nether", 5L);
        check(dimMove.hasRemoved() && "overworld".equals(dimMove.removedDim()) && Long.valueOf(1L).equals(dimMove.removedChunk()),
                "dim move removes overworld chunk 1");
        check(dimMove.hasAdded() && "the_nether".equals(dimMove.addedDim()) && Long.valueOf(5L).equals(dimMove.addedChunk()),
                "dim move adds nether chunk 5");

        // releaseOrPurge on tracked c2 releases cleanly
        TicketDelta<String, Long> trackedRelease = ledger.releaseOrPurge(c2, "the_nether", 5L);
        check(trackedRelease.hasRemoved() && "the_nether".equals(trackedRelease.removedDim()),
                "releaseOrPurge releases tracked companion");
        eq(0, ledger.trackedCount(), "ledger empty after release");

        ledger.update(c1, "end", 2L);
        ledger.clear();
        eq(0, ledger.trackedCount(), "clear empties ledger");
        eq(0, ledger.holdersCount("end", 2L), "clear removes holders");
    }

    private static void testPerPlayerCooldowns() {
        PerPlayerCooldown cd = new PerPlayerCooldown();
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();

        // Independent per-player tracking (p1 miss/cooldown doesn't block p2)
        check(cd.tryAcquire(p1, 1000L, 1000L), "p1 acquires at 1000ms");
        check(!cd.tryAcquire(p1, 1999L, 1000L), "p1 blocked at 1999ms");
        check(cd.tryAcquire(p2, 1100L, 1000L), "p2 acquires independently while p1 cooling down");
        check(cd.tryAcquire(p1, 2000L, 1000L), "p1 reacquires at exact 2000ms");

        check(cd.isRecent(p2, 2099L, 1000L), "p2 still recent < 1000ms");
        check(!cd.isRecent(p2, 2100L, 1000L), "p2 expires at exact 1000ms");

        cd.mark(p1, 5000L);
        check(cd.isRecent(p1, 5500L, 1000L), "mark records timestamp");
        cd.forget(p1);
        check(!cd.isRecent(p1, 5500L, 1000L), "forget clears player entry");
        check(cd.isRecent(p2, 2000L, 1000L), "forget p1 leaves p2 untouched");

        cd.clear();
        check(!cd.isRecent(p2, 2000L, 1000L), "clear drops all entries");
        check(!cd.tryAcquire(null, 1000L, 1000L), "null UUID rejected");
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
