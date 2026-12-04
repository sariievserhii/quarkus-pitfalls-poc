package dev.sariiev.pitfalls;

import dev.sariiev.pitfalls.locking.OptimisticLockingPitfalls;
import dev.sariiev.pitfalls.order.CustomerOrder;
import dev.sariiev.pitfalls.order.OrderDtos.ChangeStatusRequest;
import dev.sariiev.pitfalls.order.OrderLine;
import dev.sariiev.pitfalls.order.OrderService;
import dev.sariiev.pitfalls.order.OrderStatus;
import io.quarkus.arc.ArcUndeclaredThrowableException;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import jakarta.inject.Inject;
import jakarta.persistence.OptimisticLockException;
import jakarta.transaction.RollbackException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsStringIgnoringCase;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs against real PostgreSQL (Dev Services). A "concurrent user" is a nested REQUIRES_NEW transaction
 * that commits between our read and our write, which makes every race deterministic.
 */
@QuarkusTest
class OptimisticLockingPitfallsTest {

    @Inject
    OptimisticLockingPitfalls pitfalls;

    @Inject
    OrderService orders;

    @Test
    @DisplayName("#23 @Retry + @Transactional on one method: the conflict happens at commit, outside the retry")
    void retryOnTransactionalMethodDoesNotRetry() {
        long id = orders.create(TestData.order(1)).id();
        AtomicInteger attempts = new AtomicInteger();

        Throwable error = assertThrows(Throwable.class, () -> pitfalls.renameWithRetryOnSameMethod(id, "Alice",
                () -> {
                    if (attempts.incrementAndGet() == 1) {
                        renameInOtherTransaction(id, "Bob");
                    }
                }));

        assertEquals(1, attempts.get(), "@Retry never saw the failure, so it never retried");
        assertTrue(TestData.causeChainMentions(error, "OptimisticLock", "StaleObjectState"), TestData.causeChain(error));
        assertEquals("Bob", customerOf(id), "our change is lost, although @Retry was supposed to handle it");
    }

    @Test
    @DisplayName("#23 Fix: @Retry around the transaction gets a fresh transaction per attempt")
    void retryAroundTransactionRetries() {
        long id = orders.create(TestData.order(1)).id();
        AtomicInteger attempts = new AtomicInteger();

        pitfalls.renameWithRetryAroundTransaction(id, "Alice", () -> {
            if (attempts.incrementAndGet() == 1) {
                renameInOtherTransaction(id, "Bob");
            }
        });

        assertEquals(2, attempts.get(), "first attempt conflicted, second one succeeded");
        assertEquals("Alice", customerOf(id));
    }

    @Test
    @DisplayName("#24 A conflict detected at commit reaches Java callers wrapped, not as OptimisticLockException")
    void conflictAtCommitIsWrapped() {
        long id = orders.create(TestData.order(1)).id();

        Throwable atCommit = assertThrows(Throwable.class,
                () -> pitfalls.changeStatusConflictAtCommit(id, OrderStatus.PAID, () -> renameInOtherTransaction(id, "Bob")));
        assertInstanceOf(ArcUndeclaredThrowableException.class, atCommit, TestData.causeChain(atCommit));
        assertInstanceOf(RollbackException.class, atCommit.getCause(), TestData.causeChain(atCommit));
        assertInstanceOf(OptimisticLockException.class, atCommit.getCause().getCause(), TestData.causeChain(atCommit));

        Throwable atFlush = assertThrows(Throwable.class,
                () -> pitfalls.changeStatusConflictAtFlush(id, OrderStatus.PAID, () -> renameInOtherTransaction(id, "Carol")));
        assertInstanceOf(OptimisticLockException.class, atFlush, TestData.causeChain(atFlush));
    }

    @Test
    @DisplayName("#24 Without a flush the response carries the version from BEFORE the commit")
    void responseBuiltBeforeCommitHasStaleVersion() {
        long id = orders.create(TestData.order(1)).id();

        long returned = pitfalls.changeStatusConflictAtCommit(id, OrderStatus.PAID, () -> { }).version();
        long flushed = pitfalls.changeStatusConflictAtFlush(id, OrderStatus.CANCELLED, () -> { }).version();

        assertEquals(0, returned, "the client is told version 0...");
        assertEquals(2, flushed, "...but the commit made it 1, so the client's next update would be a 409");
        assertEquals(2, versionOf(id));
    }

    @Test
    @DisplayName("#24 Over HTTP Quarkus REST unwraps ArcUndeclaredThrowable/RollbackException: 409 either way")
    void conflictAtCommitOverHttp() {
        long id = orders.create(TestData.order(1)).id();

        given().contentType(ContentType.JSON)
                .put("/api/locking/orders/{id}/status/PAID/with-concurrent-edit?flush=false", id)
                .then().statusCode(409).body("code", equalTo("CONFLICT"))
                // Hibernate's message contains the SQL statement: it must stay in the log, not in the API.
                .body("message", not(containsStringIgnoringCase("update customer_order")));

        given().contentType(ContentType.JSON)
                .put("/api/locking/orders/{id}/status/PAID/with-concurrent-edit?flush=true", id)
                .then().statusCode(409).body("code", equalTo("CONFLICT"));
    }

    @Test
    @DisplayName("#25 A bulk update bypasses @Version: a stale client overwrites it afterwards")
    void bulkUpdateBypassesVersion() {
        long id = orders.create(TestData.order(1)).id(); // version 0, a client keeps it

        assertEquals(1, pitfalls.markPaidBulk(id));
        assertEquals(0, versionOf(id), "the bulk update did not increment the version");

        // The client with version 0 cancels: accepted, the payment is silently overwritten.
        assertDoesNotThrow(() -> orders.changeStatus(id, new ChangeStatusRequest(OrderStatus.CANCELLED, 0L)));
        assertEquals(OrderStatus.CANCELLED, statusOf(id));
    }

    @Test
    @DisplayName("#25 Fix: the bulk update checks and increments the version itself")
    void versionedBulkUpdate() {
        long id = orders.create(TestData.order(1)).id();

        pitfalls.markPaidBulkVersioned(id, 0);
        assertEquals(1, versionOf(id));

        assertThrows(OptimisticLockException.class,
                () -> orders.changeStatus(id, new ChangeStatusRequest(OrderStatus.CANCELLED, 0L)));
        assertThrows(OptimisticLockException.class, () -> pitfalls.markPaidBulkVersioned(id, 0));
        assertEquals(OrderStatus.PAID, statusOf(id));
    }

    @Test
    @DisplayName("#26 Changing a child does not bump the root @Version: cancel wins over a just-shipped line")
    void childChangeDoesNotBumpRootVersion() {
        long orderId = orders.create(TestData.order(1)).id();
        long lineId = firstLineId(orderId);

        // Cancel reads the lines (none shipped); meanwhile the warehouse ships a line and commits.
        pitfalls.cancel(orderId, () -> QuarkusTransaction.requiringNew().run(() -> pitfalls.shipLine(lineId, () -> { })));

        assertEquals(OrderStatus.CANCELLED, statusOf(orderId));
        assertTrue(isShipped(lineId), "invariant broken: a cancelled order with a shipped line");
    }

    @Test
    @DisplayName("#26 OPTIMISTIC alone is not enough when the child commits first")
    void optimisticDoesNotHelpWhenChildCommitsFirst() {
        long orderId = orders.create(TestData.order(1)).id();
        long lineId = firstLineId(orderId);

        pitfalls.cancel(orderId,
                () -> QuarkusTransaction.requiringNew().run(() -> pitfalls.shipLineOptimistic(lineId, () -> { })));

        assertEquals(OrderStatus.CANCELLED, statusOf(orderId));
        assertTrue(isShipped(lineId), "the root version was only checked, never incremented");
    }

    @Test
    @DisplayName("#26 Fix: OPTIMISTIC_FORCE_INCREMENT on the root makes the competing cancel fail")
    void forceIncrementProtectsAggregate() {
        long orderId = orders.create(TestData.order(1)).id();
        long lineId = firstLineId(orderId);

        Throwable error = assertThrows(Throwable.class, () -> pitfalls.cancel(orderId,
                () -> QuarkusTransaction.requiringNew().run(() -> pitfalls.shipLineForceIncrement(lineId, () -> { }))));

        assertTrue(TestData.causeChainMentions(error, "OptimisticLock", "StaleObjectState"), TestData.causeChain(error));
        assertEquals(OrderStatus.NEW, statusOf(orderId));
        assertTrue(isShipped(lineId));
    }

    @Test
    @DisplayName("#27 A decision based on a row we only read: we ship a line of an order cancelled meanwhile")
    void readOnlyDependencyIsNotChecked() {
        long orderId = orders.create(TestData.order(1)).id();
        long lineId = firstLineId(orderId);

        pitfalls.shipLine(lineId, () -> QuarkusTransaction.requiringNew().run(() -> pitfalls.cancel(orderId, () -> { })));

        assertEquals(OrderStatus.CANCELLED, statusOf(orderId));
        assertTrue(isShipped(lineId), "invariant broken: shipped although the order was cancelled");
    }

    @Test
    @DisplayName("#27 Fix: LockModeType.OPTIMISTIC re-checks the version of the row we read at commit")
    void optimisticLockModeChecksReadRow() {
        long orderId = orders.create(TestData.order(1)).id();
        long lineId = firstLineId(orderId);

        Throwable error = assertThrows(Throwable.class, () -> pitfalls.shipLineOptimistic(lineId,
                () -> QuarkusTransaction.requiringNew().run(() -> pitfalls.cancel(orderId, () -> { }))));

        // Surprise: Hibernate's own exception type, not jakarta.persistence.OptimisticLockException.
        assertTrue(TestData.causeChainMentions(error, "OptimisticEntityLockException"), TestData.causeChain(error));
        assertFalse(TestData.causeChainMentions(error, "jakarta.persistence.OptimisticLockException"), TestData.causeChain(error));
        assertEquals(OrderStatus.CANCELLED, statusOf(orderId));
        assertFalse(isShipped(lineId));
    }

    @Test
    @DisplayName("#27 Over HTTP the OPTIMISTIC check failure still maps to 409 (needs its own mapper)")
    void optimisticLockModeConflictOverHttp() {
        long orderId = orders.create(TestData.order(1)).id();
        long lineId = firstLineId(orderId);

        given().put("/api/locking/orders/{orderId}/lines/{lineId}/ship-with-concurrent-cancel", orderId, lineId)
                .then().statusCode(409).body("code", equalTo("CONFLICT"));
    }

    // ---------------------------------------------------------------- helpers

    private static void renameInOtherTransaction(long id, String customer) {
        QuarkusTransaction.requiringNew().run(() -> {
            CustomerOrder order = CustomerOrder.findById(id);
            order.customer = customer;
        });
    }

    private static CustomerOrder load(long id) {
        return QuarkusTransaction.requiringNew().call(() -> CustomerOrder.findById(id));
    }

    private static String customerOf(long id) {
        return load(id).customer;
    }

    private static OrderStatus statusOf(long id) {
        return load(id).status;
    }

    private static long versionOf(long id) {
        return load(id).getVersion();
    }

    private static long firstLineId(long orderId) {
        return QuarkusTransaction.requiringNew().call(
                () -> OrderLine.<OrderLine>find("order.id", orderId).firstResult().id);
    }

    private static boolean isShipped(long lineId) {
        return QuarkusTransaction.requiringNew().call(() -> OrderLine.<OrderLine>findById(lineId).isShipped());
    }
}
