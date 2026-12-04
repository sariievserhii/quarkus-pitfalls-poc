package dev.sariiev.pitfalls.locking;

import dev.sariiev.pitfalls.order.CustomerOrder;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.OptimisticLockException;
import jakarta.transaction.Transactional;
import org.eclipse.microprofile.faulttolerance.Retry;

/**
 * PITFALL #7, proven in OptimisticLockingPitfallsTest against real PostgreSQL.
 * <p>
 * The {@code afterRead} hook runs between "read" and "write". The tests use it to commit a competing
 * transaction at exactly that moment, which is what another pod does in production, only less predictably.
 */
@ApplicationScoped
public class OptimisticLockingPitfalls {

    /**
     * PITFALL #7: {@code @Retry} and {@code @Transactional} on the SAME method do not retry the transaction.
     * Interceptor priorities: Narayana's @Transactional is PLATFORM_BEFORE + 200 (outer),
     * SmallRye Fault Tolerance is PLATFORM_AFTER + 10 (inner). So the retry loop runs INSIDE one transaction,
     * and the conflict is detected at commit, after the retry interceptor has already returned.
     * Result: no retry at all, the caller gets the failure.
     */
    @Retry(retryOn = OptimisticLockException.class) // defaults: 3 retries, delay 0 ms + up to 200 ms jitter
    @Transactional
    public void renameWithRetryOnSameMethod(long orderId, String customer, Runnable afterRead) {
        CustomerOrder order = CustomerOrder.findById(orderId);
        afterRead.run();
        order.customer = customer;
    }

    /**
     * Fix for #7: retry OUTSIDE the transaction. Every attempt calls a @Transactional method,
     * so every attempt gets a fresh transaction and a fresh persistence context.
     * (Calling it on {@code this} works because ArC intercepts self-invocation, see PITFALL #1;
     * in Spring this would have to be a separate bean.)
     */
    @Retry(retryOn = OptimisticLockException.class)
    public void renameWithRetryAroundTransaction(long orderId, String customer, Runnable afterRead) {
        renameAndFlush(orderId, customer, afterRead);
    }

    /**
     * flush() writes now, so a conflict is thrown inside this method as OptimisticLockException.
     * Without it the UPDATE runs at commit and the caller gets it wrapped in RollbackException.
     */
    @Transactional
    public void renameAndFlush(long orderId, String customer, Runnable afterRead) {
        CustomerOrder order = CustomerOrder.findById(orderId);
        afterRead.run();
        order.customer = customer;
        CustomerOrder.flush();
    }
}
