package dev.sariiev.pitfalls;

import dev.sariiev.pitfalls.tx.AuditLog;
import dev.sariiev.pitfalls.tx.PaymentDeclinedException;
import dev.sariiev.pitfalls.tx.TransactionPitfalls;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static dev.sariiev.pitfalls.TestData.unique;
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
    @DisplayName("#2 A checked exception does NOT roll back by default")
    void checkedExceptionCommits() {
        String msg = unique("checked");
        assertThrows(PaymentDeclinedException.class, () -> pitfalls.checkedExceptionCommits(msg));
        assertEquals(1, AuditLog.countByMessage(msg), "data was committed despite the exception");
    }

    @Test
    @DisplayName("#2 Fix: rollbackOn = PaymentDeclinedException.class")
    void rollbackOnFixesCheckedException() {
        String msg = unique("rollbackOn");
        assertThrows(PaymentDeclinedException.class, () -> pitfalls.checkedExceptionRollsBack(msg));
        assertEquals(0, AuditLog.countByMessage(msg));
    }

    @Test
    @DisplayName("#3 REQUIRES_NEW work survives the outer rollback")
    void requiresNewSurvivesOuterRollback() {
        String msg = unique("requires-new");
        assertThrows(IllegalStateException.class, () -> pitfalls.failWithIndependentAudit(msg));
        assertEquals(1, AuditLog.countByMessage(msg + ":attempt"), "audit in its own transaction is kept");
        assertEquals(0, AuditLog.countByMessage(msg + ":payment"), "outer work is rolled back");
    }
}
