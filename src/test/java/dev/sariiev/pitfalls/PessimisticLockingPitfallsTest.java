package dev.sariiev.pitfalls;

import dev.sariiev.pitfalls.locking.PessimisticLockingPitfalls;
import dev.sariiev.pitfalls.locking.StockItem;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Runs against real PostgreSQL (Dev Services). Row locks block real threads here, so these tests
 * use an executor, latches and barriers; a nested REQUIRES_NEW transaction is used only where no lock
 * is held yet (otherwise the test thread would wait for itself).
 */
@QuarkusTest
class PessimisticLockingPitfallsTest {

    @Inject
    PessimisticLockingPitfalls pitfalls;

    private final ExecutorService pool = Executors.newFixedThreadPool(12);

    @AfterEach
    void shutdown() {
        pool.shutdownNow();
    }

    @Test
    @DisplayName("#8 Read-modify-write without a lock: a concurrent reservation is silently lost")
    void unlockedReadModifyWriteLosesUpdate() {
        String sku = stock(10);

        pitfalls.reserveUnlocked(sku, 2, () -> QuarkusTransaction.requiringNew().run(() -> pitfalls.reserveLocked(sku, 3)));

        assertEquals(8, available(sku), "10 - 2 - 3 should be 5: the other reservation of 3 vanished");
    }

    @Test
    @DisplayName("#8 Fix: SELECT ... FOR UPDATE serialises 20 concurrent buyers, no overselling")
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
    @DisplayName("#9 Locking two rows in opposite order deadlocks; PostgreSQL kills one transaction (40P01)")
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
            } catch (ExecutionException e) {
                failures.add(e.getCause());
            }
        }

        assertEquals(1, failures.size(), "exactly one transaction is chosen as the deadlock victim");
        assertEquals("40P01", TestData.sqlState(failures.getFirst()), TestData.causeChain(failures.getFirst()));
        assertEquals(20, available(a) + available(b));
    }

    @Test
    @DisplayName("#9 Fix: lock in a global order (by id) and opposite transfers just queue")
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

    // ---------------------------------------------------------------- helpers

    private String stock(int available) {
        String sku = TestData.unique("sku");
        pitfalls.createStock(sku, available);
        return sku;
    }

    private static int available(String sku) {
        return QuarkusTransaction.requiringNew().call(() -> StockItem.bySku(sku).available);
    }
}
