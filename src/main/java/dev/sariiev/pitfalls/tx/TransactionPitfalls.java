package dev.sariiev.pitfalls.tx;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Status;
import jakarta.transaction.SystemException;
import jakarta.transaction.TransactionManager;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;

/**
 * Transaction pitfalls #1-#3. TransactionPitfallsTest proves each one by counting AuditLog rows after the call.
 */
@ApplicationScoped
@RequiredArgsConstructor
public class TransactionPitfalls {

    private final TransactionManager tm;
    private final AuditService auditService;

    // ---------------------------------------------------------------- #1 self-invocation

    /**
     * PITFALL #1: in Spring, calling a @Transactional method on {@code this} bypasses the proxy, so there is
     * no transaction. Quarkus ArC implements interceptors with generated subclasses and supports
     * intercepted self-invocation, so the transaction IS started here.
     */
    public boolean saveViaSelfInvocation(String message) {
        return save(message);
    }

    @Transactional
    public boolean save(String message) {
        AuditLog.of(message).persist();
        return isTransactionActive();
    }

    // ---------------------------------------------------------------- #2 checked exceptions

    /** PITFALL #2: a checked exception escapes, yet the data is COMMITTED (JTA default, same as Spring). */
    @Transactional
    public void checkedExceptionCommits(String message) throws PaymentDeclinedException {
        AuditLog.of(message).persist();
        throw new PaymentDeclinedException("Card declined");
    }

    /** Fix: rollbackOn (Spring: rollbackFor). */
    @Transactional(rollbackOn = PaymentDeclinedException.class)
    public void checkedExceptionRollsBack(String message) throws PaymentDeclinedException {
        AuditLog.of(message).persist();
        throw new PaymentDeclinedException("Card declined");
    }

    // ---------------------------------------------------------------- #3 REQUIRES_NEW

    /** PITFALL #3: the audit entry is written in its own transaction and survives the outer rollback. */
    @Transactional
    public void failWithIndependentAudit(String message) {
        auditService.recordInNewTransaction(message + ":attempt");
        AuditLog.of(message + ":payment").persist();
        throw new IllegalStateException("Payment failed after audit");
    }

    private boolean isTransactionActive() {
        try {
            return tm.getStatus() == Status.STATUS_ACTIVE;
        } catch (SystemException e) {
            throw new IllegalStateException(e);
        }
    }
}
