package dev.sariiev.pitfalls;

import dev.sariiev.pitfalls.locking.PessimisticLockingPitfalls;
import dev.sariiev.pitfalls.locking.Shipment;
import dev.sariiev.pitfalls.locking.StockItem;
import dev.sariiev.pitfalls.order.OrderService;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.PessimisticLockException;
import jakarta.persistence.TransactionRequiredException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs against real PostgreSQL (Dev Services). Row locks block real threads here, so these tests
 * use an executor, latches and barriers; a nested REQUIRES_NEW transaction is used only where no lock
 * is held yet (otherwise the test thread would wait for itself).
 */
@QuarkusTest
class PessimisticLockingPitfallsTest {

    @Inject
    PessimisticLockingPitfalls pitfalls;

    @Inject
    OrderService orders;

    private final ExecutorService pool = Executors.newFixedThreadPool(12);

    @AfterEach
    void shutdown() {
        pool.shutdownNow();
    }

    @Test
    @DisplayName("#28 Read-modify-write without a lock: a concurrent reservation is silently lost")
    void unlockedReadModifyWriteLosesUpdate() {
        String sku = stock(10);

        pitfalls.reserveUnlocked(sku, 2, () -> QuarkusTransaction.requiringNew().run(() -> pitfalls.reserveLocked(sku, 3)));

        assertEquals(8, available(sku), "10 - 2 - 3 should be 5: the other reservation of 3 vanished");
    }

    @Test
    @DisplayName("#28 Fix: SELECT ... FOR UPDATE serialises 20 concurrent buyers, no overselling")
    void forUpdateSerialisesBuyers() throws Exception {
        String sku = stock(10);
        AtomicInteger soldOut = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);

        List<Future<?>> buyers = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            buyers.add(pool.submit(() -> {
                start.await();
                try {
                    pitfalls.reserveLocked(sku, 1);
                } catch (IllegalStateException e) {
                    soldOut.incrementAndGet();
                }
                return null;
            }));
        }
        start.countDown();
        for (Future<?> buyer : buyers) {
            buyer.get(30, TimeUnit.SECONDS);
        }

        assertEquals(0, available(sku));
        assertEquals(10, soldOut.get(), "exactly 10 buyers got nothing");
    }

    @Test
    @DisplayName("#29 A pessimistic lock outside a transaction fails")
    void lockNeedsTransaction() {
        String sku = stock(1);
        assertThrows(TransactionRequiredException.class, () -> pitfalls.lockWithoutTransaction(sku));
    }

    @Test
    @DisplayName("#30 em.lock() on an already loaded entity locks the row but keeps the stale state")
    void lockAfterReadKeepsStaleState() {
        String sku = stock(10);

        pitfalls.reserveLockingAfterRead(sku, 2,
                () -> QuarkusTransaction.requiringNew().run(() -> pitfalls.reserveLocked(sku, 3)));

        assertEquals(8, available(sku), "we held FOR UPDATE and still overwrote the other reservation");
    }

    @Test
    @DisplayName("#30 Fix: refresh(entity, PESSIMISTIC_WRITE) reloads the row under the lock")
    void refreshWithLockSeesCurrentState() {
        String sku = stock(10);

        pitfalls.reserveRefreshingWithLock(sku, 2,
                () -> QuarkusTransaction.requiringNew().run(() -> pitfalls.reserveLocked(sku, 3)));

        assertEquals(5, available(sku));
    }

    @Test
    @DisplayName("#31 By default a lock waiter blocks as long as the holder holds the lock")
    void lockWaitsForeverByDefault() throws Exception {
        String sku = stock(1);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<?> holder = pool.submit(() -> pitfalls.holdLock(sku, () -> {
            locked.countDown();
            await(release);
        }));
        try {
            assertTrue(locked.await(10, TimeUnit.SECONDS));
            Future<?> waiter = pool.submit(() -> pitfalls.lockWithDefaults(sku));

            Thread.sleep(2_000);
            assertFalse(waiter.isDone(), "still blocked after 2 s: no timeout, holding a connection and a thread");

            release.countDown();
            waiter.get(10, TimeUnit.SECONDS); // gets the lock the moment the holder commits
        } finally {
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
        }
    }

    @Test
    @DisplayName("#31 Fix: NOWAIT fails at once, the JPA hint and SET LOCAL lock_timeout bound the wait")
    void boundedLockWaits() throws Exception {
        String sku = stock(1);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<?> holder = pool.submit(() -> pitfalls.holdLock(sku, () -> {
            locked.countDown();
            await(release);
        }));
        try {
            assertTrue(locked.await(10, TimeUnit.SECONDS));

            AtomicReference<Throwable> error = new AtomicReference<>();
            long noWait = timed(() -> error.set(assertThrows(Throwable.class, () -> pitfalls.lockNoWait(sku))));
            assertTrue(noWait < 1_000, "NOWAIT took " + noWait + " ms");
            assertEquals("55P03", TestData.sqlState(error.get()), TestData.causeChain(error.get())); // lock_not_available

            long hinted = timed(() -> error.set(assertThrows(Throwable.class, () -> pitfalls.lockWithTimeoutHint(sku, 500))));
            assertTrue(hinted >= 400 && hinted < 2_000, "JPA hint 500 ms took " + hinted + " ms");
            // Note the type: jakarta.persistence.PessimisticLockException, not LockTimeoutException.
            assertInstanceOf(PessimisticLockException.class, error.get(), TestData.causeChain(error.get()));

            long dbTimeout = timed(() -> error.set(assertThrows(Throwable.class,
                    () -> pitfalls.lockWithDatabaseLockTimeout(sku, 500))));
            assertTrue(dbTimeout >= 400 && dbTimeout < 2_000, "lock_timeout 500 ms took " + dbTimeout + " ms");
            assertEquals("55P03", TestData.sqlState(error.get()), TestData.causeChain(error.get()));
        } finally {
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
        }
    }

    @Test
    @DisplayName("#32 Locking two rows in opposite order deadlocks; PostgreSQL kills one transaction (40P01)")
    void oppositeLockOrderDeadlocks() throws Exception {
        String a = stock(10);
        String b = stock(10);
        CyclicBarrier bothHoldFirstLock = new CyclicBarrier(2);
        Runnable rendezvous = () -> {
            try {
                bothHoldFirstLock.await(10, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        };

        Future<?> t1 = pool.submit(() -> pitfalls.transferUnordered(a, b, 1, rendezvous));
        Future<?> t2 = pool.submit(() -> pitfalls.transferUnordered(b, a, 1, rendezvous));

        List<Throwable> failures = new ArrayList<>();
        for (Future<?> t : List.of(t1, t2)) {
            try {
                t.get(30, TimeUnit.SECONDS);
            } catch (java.util.concurrent.ExecutionException e) {
                failures.add(e.getCause());
            }
        }

        assertEquals(1, failures.size(), "exactly one transaction is chosen as the deadlock victim");
        assertEquals("40P01", TestData.sqlState(failures.getFirst()), TestData.causeChain(failures.getFirst()));
        assertEquals(20, available(a) + available(b));
    }

    @Test
    @DisplayName("#32 Fix: lock in a global order (by id) and opposite transfers just queue")
    void orderedLockingDoesNotDeadlock() throws Exception {
        String a = stock(10);
        String b = stock(10);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> transfers = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            boolean forward = i % 2 == 0;
            transfers.add(pool.submit(() -> {
                start.await();
                pitfalls.transferOrdered(forward ? a : b, forward ? b : a, 1);
                return null;
            }));
        }
        start.countDown();
        for (Future<?> t : transfers) {
            t.get(30, TimeUnit.SECONDS); // would throw ExecutionException on a deadlock
        }
        assertEquals(10, available(a));
        assertEquals(10, available(b));
    }

    @Test
    @DisplayName("#33 FOR UPDATE on an empty result locks nothing: two shipments for one order")
    void forUpdateDoesNotPreventInserts() {
        long orderId = orders.create(TestData.order(1)).id();

        pitfalls.shipOnceLockingChildren(orderId,
                () -> QuarkusTransaction.requiringNew().run(() -> pitfalls.shipOnceLockingChildren(orderId, () -> { })));

        assertEquals(2, shipments(orderId), "the 'at most one shipment' rule is broken");
    }

    @Test
    @DisplayName("#33 Fix: lock the parent row as the mutex; the second transaction waits and sees the first shipment")
    void lockingParentPreventsDuplicate() throws Exception {
        long orderId = orders.create(TestData.order(1)).id();
        CountDownLatch firstChecked = new CountDownLatch(1);

        Future<?> first = pool.submit(() -> pitfalls.shipOnceLockingParent(orderId, () -> {
            firstChecked.countDown();
            sleep(Duration.ofMillis(500)); // still holding the parent lock
        }));
        assertTrue(firstChecked.await(10, TimeUnit.SECONDS));
        Future<?> second = pool.submit(() -> pitfalls.shipOnceLockingParent(orderId, () -> { }));

        first.get(10, TimeUnit.SECONDS);
        java.util.concurrent.ExecutionException error =
                assertThrows(java.util.concurrent.ExecutionException.class, () -> second.get(10, TimeUnit.SECONDS));
        assertTrue(error.getCause().getMessage().contains("already shipped"), TestData.causeChain(error));
        assertEquals(1, shipments(orderId));
    }

    @Test
    @DisplayName("#34 PESSIMISTIC_WRITE + left join fetch compiles, then fails at runtime")
    void lockWithOuterJoinFetchFails() {
        long orderId = orders.create(TestData.order(2)).id();

        Throwable error = assertThrows(Throwable.class, () -> pitfalls.lockOrderWithLinesFetchJoin(orderId));

        assertTrue(TestData.causeChainMentions(error, "IllegalQueryOperationException"), TestData.causeChain(error));
    }

    @Test
    @DisplayName("#34 Fix: lock the root by id, load the children with a separate query")
    void lockRootThenLoadChildren() {
        long orderId = orders.create(TestData.order(2)).id();
        assertEquals(2, pitfalls.lockOrderThenLoadLines(orderId));
    }

    @Test
    @DisplayName("#35 REPEATABLE READ: a concurrent update fails with SQLState 40001, not OptimisticLockException")
    void repeatableReadSerializationFailure() {
        String sku = stock(10);

        Throwable error = assertThrows(Throwable.class, () -> pitfalls.reserveRepeatableRead(sku, 2,
                () -> QuarkusTransaction.requiringNew().run(() -> pitfalls.reserveLocked(sku, 3))));

        assertEquals("40001", TestData.sqlState(error), TestData.causeChain(error));
        // Hibernate reports it as a PESSIMISTIC lock problem, although nobody asked for a lock.
        assertInstanceOf(PessimisticLockException.class, error, TestData.causeChain(error));
        assertFalse(TestData.causeChainMentions(error, "OptimisticLock", "StaleObjectState"), TestData.causeChain(error));
        assertEquals(7, available(sku), "no lost update: the other reservation is kept, ours must be retried");
    }

    // ---------------------------------------------------------------- helpers

    private String stock(int available) {
        String sku = TestData.unique("sku");
        pitfalls.createStock(sku, available);
        return sku;
    }

    private static int available(String sku) {
        return QuarkusTransaction.requiringNew().call(() -> StockItem.bySku(sku).available);
    }

    private static long shipments(long orderId) {
        return QuarkusTransaction.requiringNew().call(() -> Shipment.countForOrder(orderId));
    }

    private static long timed(Runnable action) {
        long start = System.nanoTime();
        action.run();
        return Duration.ofNanos(System.nanoTime() - start).toMillis();
    }

    /** Used inside a lock holder: if the test never releases it, fail loudly instead of silently committing. */
    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("latch not released within 30 s");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
