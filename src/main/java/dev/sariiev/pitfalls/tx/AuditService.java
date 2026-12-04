package dev.sariiev.pitfalls.tx;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;
import jakarta.transaction.Transactional.TxType;

@ApplicationScoped
public class AuditService {

    /**
     * PITFALL #3: REQUIRES_NEW suspends the caller's transaction and opens a second one,
     * on a SECOND pooled connection. Good for audit logs that must survive a rollback,
     * dangerous in hot paths (connection pool exhaustion under load).
     */
    @Transactional(TxType.REQUIRES_NEW)
    public void recordInNewTransaction(String message) {
        AuditLog.of(message).persist();
    }
}
