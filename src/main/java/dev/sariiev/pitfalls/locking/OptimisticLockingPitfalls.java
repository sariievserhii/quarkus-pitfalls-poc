package dev.sariiev.pitfalls.locking;

import dev.sariiev.pitfalls.order.CustomerOrder;
import dev.sariiev.pitfalls.order.OrderDtos.OrderView;
import dev.sariiev.pitfalls.order.OrderLine;
import dev.sariiev.pitfalls.order.OrderStatus;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.LockModeType;
import jakarta.persistence.OptimisticLockException;
import jakarta.transaction.Transactional;
import org.eclipse.microprofile.faulttolerance.Retry;

/**
 * Optimistic-locking pitfalls (#23-#27). Proven in OptimisticLockingPitfallsTest against real PostgreSQL.
 * <p>
 * The {@code afterRead} hook runs between "read" and "write". The tests use it to commit a competing
 * transaction at exactly that moment, which is what another pod does in production, only less predictably.
 */
@ApplicationScoped
public class OptimisticLockingPitfalls {

    // ---------------------------------------------------------------- #23 @Retry + @Transactional

    /**
     * PITFALL #23: {@code @Retry} and {@code @Transactional} on the SAME method do not retry the transaction.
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
     * Fix for #23: retry OUTSIDE the transaction. Every attempt calls a @Transactional method,
     * so every attempt gets a fresh transaction and a fresh persistence context.
     * (Calling it on {@code this} works because ArC intercepts self-invocation, see PITFALL #1;
     * in Spring this would have to be a separate bean.)
     */
    @Retry(retryOn = OptimisticLockException.class)
    public void renameWithRetryAroundTransaction(long orderId, String customer, Runnable afterRead) {
        renameAndFlush(orderId, customer, afterRead);
    }

    /** flush() surfaces the conflict as OptimisticLockException inside the method, see #24. */
    @Transactional
    public void renameAndFlush(long orderId, String customer, Runnable afterRead) {
        CustomerOrder order = CustomerOrder.findById(orderId);
        afterRead.run();
        order.customer = customer;
        CustomerOrder.flush();
    }

    // ---------------------------------------------------------------- #24 conflict at commit

    /**
     * PITFALL #24: without a flush, Hibernate writes at COMMIT, i.e. inside the @Transactional interceptor,
     * after this method has returned. The conflict reaches Java callers as
     * ArcUndeclaredThrowableException -> RollbackException -> OptimisticLockException, so
     * {@code catch (OptimisticLockException e)} and {@code @Retry(retryOn = OptimisticLockException.class)}
     * in the caller miss it. Even without a conflict, the returned view carries the OLD version,
     * because the increment happens after it was built.
     * (Over HTTP Quarkus REST unwraps both wrappers, so the 409 mapper still fires; see the test.)
     */
    @Transactional
    public OrderView changeStatusConflictAtCommit(long orderId, OrderStatus status, Runnable afterRead) {
        CustomerOrder order = CustomerOrder.findById(orderId);
        afterRead.run();
        order.status = status;
        return OrderView.from(order);
    }

    /** Fix for #24: flush inside the method, the conflict surfaces as OptimisticLockException. */
    @Transactional
    public OrderView changeStatusConflictAtFlush(long orderId, OrderStatus status, Runnable afterRead) {
        CustomerOrder order = CustomerOrder.findById(orderId);
        afterRead.run();
        order.status = status;
        CustomerOrder.flush();
        return OrderView.from(order);
    }

    // ---------------------------------------------------------------- #25 bulk update

    /**
     * PITFALL #25: a bulk JPQL/Panache update bypasses @Version: it neither checks nor increments it.
     * A client still holding version 0 can afterwards overwrite this change (lost update is back).
     */
    @Transactional
    public int markPaidBulk(long orderId) {
        return CustomerOrder.update("status = ?1 where id = ?2", OrderStatus.PAID, orderId);
    }

    /** Fix for #25: check and increment the version yourself. 0 rows updated = conflict. */
    @Transactional
    public void markPaidBulkVersioned(long orderId, long expectedVersion) {
        int updated = CustomerOrder.update("status = ?1, version = version + 1 where id = ?2 and version = ?3",
                OrderStatus.PAID, orderId, expectedVersion);
        if (updated == 0) {
            throw new OptimisticLockException("Order " + orderId + " is not at version " + expectedVersion);
        }
    }

    // ---------------------------------------------------------------- #26 / #27 aggregate invariants

    /** Rule: an order with a shipped line can't be cancelled. Writes the ROOT only. */
    @Transactional
    public void cancel(long orderId, Runnable afterRead) {
        CustomerOrder order = CustomerOrder.findById(orderId);
        if (order.getLines().stream().anyMatch(OrderLine::isShipped)) {
            throw new IllegalStateException("Order " + orderId + " has shipped lines");
        }
        afterRead.run();
        order.status = OrderStatus.CANCELLED;
    }

    /**
     * Rule: a line of a cancelled order can't be shipped. Writes the CHILD only.
     * <p>
     * PITFALL #26: changing a child does NOT increment the root's @Version. If this commits first and
     * {@link #cancel} commits second, cancel's version check passes: a cancelled order with a shipped line.
     * <p>
     * PITFALL #27: the decision depends on order.status, a row we only READ. Without a lock mode, nobody
     * checks that it is still NEW at commit: if cancel commits first, we still ship.
     */
    @Transactional
    public void shipLine(long lineId, Runnable afterRead) {
        shipLine(lineId, null, afterRead);
    }

    /**
     * Fix for #27 only: OPTIMISTIC re-checks the root's version at commit (SELECT version ...).
     * Watch out: a failed check throws Hibernate's own OptimisticEntityLockException, which is NOT a
     * jakarta.persistence.OptimisticLockException. A 409 mapper or a retryOn for the JPA type misses it,
     * see ExceptionMappers.
     */
    @Transactional
    public void shipLineOptimistic(long lineId, Runnable afterRead) {
        shipLine(lineId, LockModeType.OPTIMISTIC, afterRead);
    }

    /**
     * Fix for #26 and #27: OPTIMISTIC_FORCE_INCREMENT bumps the root's version at commit
     * (UPDATE ... SET version = version + 1 WHERE version = ?). Any concurrent change to the aggregate,
     * through the root or through a child, now conflicts.
     */
    @Transactional
    public void shipLineForceIncrement(long lineId, Runnable afterRead) {
        shipLine(lineId, LockModeType.OPTIMISTIC_FORCE_INCREMENT, afterRead);
    }

    private void shipLine(long lineId, LockModeType rootLock, Runnable afterRead) {
        OrderLine line = OrderLine.findById(lineId);
        CustomerOrder order = line.getOrder();
        if (rootLock != null) {
            CustomerOrder.getEntityManager().lock(order, rootLock);
        }
        if (order.status == OrderStatus.CANCELLED) {
            throw new IllegalStateException("Order " + order.id + " is cancelled");
        }
        afterRead.run();
        line.ship();
    }
}
