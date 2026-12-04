package dev.sariiev.pitfalls;

import dev.sariiev.pitfalls.messaging.PaymentRequested;
import dev.sariiev.pitfalls.messaging.ProcessedMessage;
import dev.sariiev.pitfalls.order.CustomerOrder;
import dev.sariiev.pitfalls.order.OrderNotifier;
import dev.sariiev.pitfalls.order.OrderService;
import dev.sariiev.pitfalls.order.OrderStatus;
import dev.sariiev.pitfalls.outbox.OutboxEvent;
import dev.sariiev.pitfalls.outbox.OutboxRelay;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.reactive.messaging.memory.TestOutgoing;
import io.smallrye.reactive.messaging.memory.TestingConnector;
import org.eclipse.microprofile.reactive.messaging.spi.Connector;
import jakarta.inject.Inject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import jakarta.persistence.LockModeType;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@QuarkusTest
class OutboxAndMessagingTest {

    @Inject
    OrderService orders;

    @Inject
    OutboxRelay relay;

    @Inject
    OrderNotifier notifier;

    @Inject
    @Connector(TestingConnector.CONNECTOR)
    TestingConnector connector;

    @Test
    @DisplayName("#10 Outbox: the event is stored with the order and published after commit")
    void outboxPublishesAfterCommit() {
        TestOutgoing<String> sink = connector.sink("order-events");
        sink.clear();

        Long id = orders.create(TestData.order(2)).id();
        assertEquals(1, OutboxEvent.count("aggregateId = ?1 and publishedAt is null", String.valueOf(id)));

        relay.publishPending();

        assertTrue(sink.sent().stream().anyMatch(m -> m.getPayload().contains("\"orderId\":" + id)));
        assertEquals(0, OutboxEvent.count("aggregateId = ?1 and publishedAt is null", String.valueOf(id)));
    }

    @Test
    @DisplayName("#11 SKIP LOCKED on PostgreSQL: the relay skips rows another pod has claimed instead of waiting")
    void skipLockedSharesWorkAcrossPods() throws Exception {
        TestOutgoing<String> sink = connector.sink("order-events");
        sink.clear();
        String claimed = String.valueOf(orders.create(TestData.order(1)).id());
        String free = String.valueOf(orders.create(TestData.order(1)).id());

        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        // ExecutorService is AutoCloseable since Java 19, and close() WAITS for running tasks. Resources close in
        // reverse order, so the lock is released first and pod 2 can finish even when an assertion fails.
        try (ExecutorService otherPod = Executors.newSingleThreadExecutor();
             AutoCloseable releaseLockOnExit = release::countDown) {
            // "Pod 2" is in the middle of publishing the first event: it holds the row lock.
            Future<?> pod2 = otherPod.submit(() -> QuarkusTransaction.requiringNew().run(() -> {
                OutboxEvent.find("aggregateId", claimed).withLock(LockModeType.PESSIMISTIC_WRITE).firstResult();
                locked.countDown();
                try {
                    if (!release.await(30, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("the test never released the lock");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
            assertTrue(locked.await(10, TimeUnit.SECONDS));

            long start = System.nanoTime();
            relay.publishPending(); // "pod 1"
            assertTrue(Duration.ofNanos(System.nanoTime() - start).toMillis() < 2_000, "did not wait for the lock");

            assertTrue(sink.sent().stream().anyMatch(m -> m.getPayload().contains("\"orderId\":" + free)));
            assertFalse(sink.sent().stream().anyMatch(m -> m.getPayload().contains("\"orderId\":" + claimed)),
                    "the claimed row was skipped, not published twice");

            release.countDown();
            pod2.get(10, TimeUnit.SECONDS);
            relay.publishPending(); // pod 2 "crashed" without publishing: the row is picked up later
            assertEquals(0, OutboxEvent.count("aggregateId = ?1 and publishedAt is null", claimed));
        }
    }

    @Test
    @DisplayName("#10 AFTER_SUCCESS observer fires only when the transaction commits")
    void afterSuccessObserverIgnoresRollback() {
        Long committed = orders.create(TestData.order(1)).id();
        assertTrue(notifier.wasNotified(committed));

        AtomicLong rolledBack = new AtomicLong();
        assertThrows(RuntimeException.class, () -> QuarkusTransaction.requiringNew().run(() -> {
            rolledBack.set(orders.create(TestData.order(1)).id()); // joins the outer transaction
            throw new IllegalStateException("something failed after the order was created");
        }));
        assertFalse(notifier.wasNotified(rolledBack.get()), "no e-mail for an order that was rolled back");
        assertEquals(0, CustomerOrder.count("id", rolledBack.get()));
        assertEquals(0, OutboxEvent.count("aggregateId", String.valueOf(rolledBack.get())));
    }

    @Test
    @DisplayName("#12 Idempotent consumer: a redelivered message is processed once")
    void duplicateMessageIsProcessedOnce() {
        Long id = orders.create(TestData.order(1)).id();
        String messageId = TestData.unique("msg");
        PaymentRequested request = new PaymentRequested(messageId, id);

        connector.<PaymentRequested>source("payment-requests").deliver(request);
        connector.<PaymentRequested>source("payment-requests").deliver(request); // at-least-once delivery

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            // Awaitility polls on another thread: no request context there, so open a transaction explicitly.
            CustomerOrder order = QuarkusTransaction.requiringNew().call(() -> CustomerOrder.findById(id));
            assertEquals(OrderStatus.PAID, order.status);
        });
        assertEquals(1, ProcessedMessage.count("messageId", messageId));
    }

    @Test
    @DisplayName("#13 A transient failure (lock timeout) is retried in a new transaction instead of going to the DLQ")
    void transientFailureIsRetried() throws Exception {
        Long id = orders.create(TestData.order(1)).id();
        String messageId = TestData.unique("msg");
        CountDownLatch locked = new CountDownLatch(1);

        try (ExecutorService otherRequest = Executors.newSingleThreadExecutor()) {
            // Another request holds the order row for 800 ms. The consumer's lock_timeout is 500 ms, so its first
            // attempt MUST fail; the retry starts after ~1 s, when the lock is gone.
            Future<?> holder = otherRequest.submit(() -> QuarkusTransaction.requiringNew().run(() -> {
                CustomerOrder.findById(id, LockModeType.PESSIMISTIC_WRITE);
                locked.countDown();
                pause(800);
            }));
            assertTrue(locked.await(10, TimeUnit.SECONDS));

            connector.<PaymentRequested>source("payment-requests").deliver(new PaymentRequested(messageId, id));
            holder.get(10, TimeUnit.SECONDS);
        }

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            CustomerOrder order = QuarkusTransaction.requiringNew().call(() -> CustomerOrder.findById(id));
            assertEquals(OrderStatus.PAID, order.status);
        });
        assertEquals(1, ProcessedMessage.count("messageId", messageId), "the failed attempt left no idempotency record");
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
