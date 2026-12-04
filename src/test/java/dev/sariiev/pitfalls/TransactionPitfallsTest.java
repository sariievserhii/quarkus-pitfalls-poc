package dev.sariiev.pitfalls;

import dev.sariiev.pitfalls.tx.AuditLog;
import dev.sariiev.pitfalls.tx.PaymentDeclinedException;
import dev.sariiev.pitfalls.tx.TransactionPitfalls;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.TransactionRequiredException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static dev.sariiev.pitfalls.TestData.unique;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@QuarkusTest
class TransactionPitfallsTest {

    @Inject
    TransactionPitfalls pitfalls;

    @Test
    @DisplayName("#1 Self-invocation IS intercepted in Quarkus (in Spring it silently runs without a transaction)")
    void selfInvocationIsIntercepted() {
        String msg = unique("self");
        assertTrue(pitfalls.saveViaSelfInvocation(msg), "transaction should be active inside save()");
        assertEquals(1, AuditLog.countByMessage(msg));
    }

    @Test
    @DisplayName("#3 A checked exception does NOT roll back by default")
    void checkedExceptionCommits() {
        String msg = unique("checked");
        assertThrows(PaymentDeclinedException.class, () -> pitfalls.checkedExceptionCommits(msg));
        assertEquals(1, AuditLog.countByMessage(msg), "data was committed despite the exception");
    }

    @Test
    @DisplayName("#3 Fix: rollbackOn = PaymentDeclinedException.class")
    void rollbackOnFixesCheckedException() {
        String msg = unique("rollbackOn");
        assertThrows(PaymentDeclinedException.class, () -> pitfalls.checkedExceptionRollsBack(msg));
        assertEquals(0, AuditLog.countByMessage(msg));
    }

    @Test
    @DisplayName("#4 A swallowed exception means commit")
    void swallowedExceptionCommits() {
        String msg = unique("swallowed");
        pitfalls.swallowedExceptionCommits(msg);
        assertEquals(1, AuditLog.countByMessage(msg));
    }

    @Test
    @DisplayName("#5 Catching an inner failure does not save the transaction: it is rollback-only")
    void innerFailureMarksTransactionRollbackOnly() {
        String msg = unique("rollback-only");
        // Spring would throw UnexpectedRollbackException here. Quarkus rolls back without complaint.
        assertDoesNotThrow(() -> pitfalls.catchInnerFailure(msg));
        assertEquals(0, AuditLog.countByMessage(msg), "nothing was committed, silently");
    }

    @Test
    @DisplayName("#6 REQUIRES_NEW work survives the outer rollback")
    void requiresNewSurvivesOuterRollback() {
        String msg = unique("requires-new");
        assertThrows(IllegalStateException.class, () -> pitfalls.failWithIndependentAudit(msg));
        assertEquals(1, AuditLog.countByMessage(msg + ":attempt"), "audit in its own transaction is kept");
        assertEquals(0, AuditLog.countByMessage(msg + ":payment"), "outer work is rolled back");
    }

    @Test
    @DisplayName("#7 Work longer than the transaction timeout is rolled back")
    void transactionTimeoutRollsBack() {
        String msg = unique("timeout");
        try {
            pitfalls.slowBatch(msg);
        } catch (Exception expected) {
            // depending on timing the commit fails with RollbackException or similar
        }
        assertEquals(0, AuditLog.countByMessage(msg));
    }

    @Test
    @DisplayName("#9 Panache writes without @Transactional fail")
    void persistWithoutTransactionFails() {
        String msg = unique("no-tx");
        assertThrows(TransactionRequiredException.class, () -> pitfalls.persistWithoutTransaction(msg));
        assertEquals(0, AuditLog.countByMessage(msg));
    }
}
