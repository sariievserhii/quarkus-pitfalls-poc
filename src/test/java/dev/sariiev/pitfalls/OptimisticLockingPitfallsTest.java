package dev.sariiev.pitfalls;

import dev.sariiev.pitfalls.locking.OptimisticLockingPitfalls;
import dev.sariiev.pitfalls.order.CustomerOrder;
import dev.sariiev.pitfalls.order.OrderService;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs against real PostgreSQL (Dev Services). A "concurrent user" is a nested REQUIRES_NEW transaction
 * that commits between our read and our write, which makes the race deterministic.
 */
@QuarkusTest
class OptimisticLockingPitfallsTest {

    @Inject
    OptimisticLockingPitfalls pitfalls;

    @Inject
    OrderService orders;

    @Test
    @DisplayName("#7 @Retry + @Transactional on one method: the conflict happens at commit, outside the retry")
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
    @DisplayName("#7 Fix: @Retry around the transaction gets a fresh transaction per attempt")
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

    // ---------------------------------------------------------------- helpers

    private static void renameInOtherTransaction(long id, String customer) {
        QuarkusTransaction.requiringNew().run(() -> {
            CustomerOrder order = CustomerOrder.findById(id);
            order.customer = customer;
        });
    }

    private static String customerOf(long id) {
        return QuarkusTransaction.requiringNew().call(() -> CustomerOrder.<CustomerOrder>findById(id).customer);
    }
}
