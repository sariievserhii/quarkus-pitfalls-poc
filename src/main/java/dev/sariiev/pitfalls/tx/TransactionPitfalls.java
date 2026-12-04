package dev.sariiev.pitfalls.tx;

import io.quarkus.narayana.jta.runtime.TransactionConfiguration;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Status;
import jakarta.transaction.SystemException;
import jakarta.transaction.TransactionManager;
import jakarta.transaction.Transactional;
import org.jboss.logging.Logger;

/**
 * Each method demonstrates one transaction pitfall. The behaviour is proven in TransactionPitfallsTest
 * by counting AuditLog rows after the call.
 */
@ApplicationScoped
public class TransactionPitfalls {

    private static final Logger LOG = Logger.getLogger(TransactionPitfalls.class);

    private final TransactionManager tm;
    private final FraudCheck fraudCheck;
    private final AuditService auditService;

    TransactionPitfalls(TransactionManager tm, FraudCheck fraudCheck, AuditService auditService) {
        this.tm = tm;
        this.fraudCheck = fraudCheck;
        this.auditService = auditService;
    }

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

    // ---------------------------------------------------------------- #3 checked exceptions

    /** PITFALL #3: a checked exception escapes, yet the data is COMMITTED (JTA default, same as Spring). */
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

    // ---------------------------------------------------------------- #4 swallowed exceptions

    /** PITFALL #4: catching and only logging means the interceptor never sees the failure, so it commits. */
    @Transactional
    public void swallowedExceptionCommits(String message) {
        AuditLog.of(message).persist();
        try {
            throw new IllegalStateException("Payment gateway timeout");
        } catch (IllegalStateException e) {
            LOG.warn("Swallowed: " + e.getMessage()); // anti-pattern
        }
    }

    // ---------------------------------------------------------------- #5 rollback-only

    /**
     * PITFALL #5: the inner bean joins this transaction and throws. Its interceptor marks the SHARED
     * transaction rollback-only. We catch the exception and carry on, but the transaction can no longer commit.
     * (Spring answers with UnexpectedRollbackException; see the test for what Quarkus does.)
     */
    @Transactional
    public void catchInnerFailure(String message) {
        AuditLog.of(message).persist();
        try {
            fraudCheck.verify(message);
        } catch (IllegalStateException e) {
            LOG.warn("Caught inner failure, but the transaction is already rollback-only: " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------- #6 REQUIRES_NEW

    /** PITFALL #6: the audit entry is written in its own transaction and survives the outer rollback. */
    @Transactional
    public void failWithIndependentAudit(String message) {
        auditService.recordInNewTransaction(message + ":attempt");
        AuditLog.of(message + ":payment").persist();
        throw new IllegalStateException("Payment failed after audit");
    }

    // ---------------------------------------------------------------- #7 timeout

    /** PITFALL #7: work longer than the transaction timeout is rolled back by the Narayana reaper. */
    @Transactional
    @TransactionConfiguration(timeout = 1)
    public void slowBatch(String message) throws InterruptedException {
        AuditLog.of(message).persist();
        Thread.sleep(2_000);
    }

    // ---------------------------------------------------------------- #9 write without a transaction

    /** PITFALL: Panache writes need a transaction. Spring Data repositories are transactional, Panache is not. */
    public void persistWithoutTransaction(String message) {
        AuditLog.of(message).persist();
    }

    private boolean isTransactionActive() {
        try {
            return tm.getStatus() == Status.STATUS_ACTIVE;
        } catch (SystemException e) {
            throw new IllegalStateException(e);
        }
    }
}
