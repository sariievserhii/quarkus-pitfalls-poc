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

import java.time.Duration;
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
    @DisplayName("#8 Outbox: the event is stored with the order and published after commit")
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
    @DisplayName("#8 AFTER_SUCCESS observer fires only when the transaction commits")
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
    @DisplayName("#22 Idempotent consumer: a redelivered message is processed once")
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
}
