package dev.sariiev.pitfalls.messaging;

import dev.sariiev.pitfalls.order.CustomerOrder;
import dev.sariiev.pitfalls.order.OrderStatus;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.smallrye.common.annotation.Blocking;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.faulttolerance.Retry;
import org.eclipse.microprofile.reactive.messaging.Incoming;

/**
 * An @Incoming method runs on the Vert.x event loop unless it is @Blocking (same rule as PITFALL #14).
 * JDBC on the event loop blocks every other message and request on that thread.
 * <p>
 * PITFALL #12: Kafka delivery is at-least-once (rebalances, retries, outbox re-sends), so the consumer
 * is idempotent: the message id is stored in the same transaction as the business change.
 * A message that still fails goes to the dead-letter queue (see application.properties).
 */
@ApplicationScoped
@Slf4j
public class PaymentRequestConsumer {

    /**
     * By default PostgreSQL waits forever for a row lock, and a message waiting forever stalls its whole
     * partition. Fail fast instead and let the retry below try again.
     */
    static final String LOCK_TIMEOUT = "500ms";

    /**
     * PITFALL #13: {@code failure-strategy=dead-letter-queue} does not retry. A transient failure (lock timeout,
     * deadlock, transaction timeout, database restart) sends the message straight to the DLQ.
     * <p>
     * Fix: {@code @Retry} here, and the transaction opened INSIDE the method, so every attempt gets a new one.
     * With {@code @Transactional} on this method the commit (where lock and timeout errors surface) would run
     * outside the retry and nothing would be retried (same trap as #7). Retrying is safe because the
     * idempotency record rolls back together with the failed attempt.
     * An unknown order is not transient: {@code abortOn} sends it to the DLQ without retrying.
     */
    @Incoming("payment-requests")
    @Blocking
    @Retry(maxRetries = 3, delay = 1000, abortOn = IllegalArgumentException.class)
    public void onPaymentRequested(PaymentRequested request) {
        boolean paid = QuarkusTransaction.requiringNew().call(() -> process(request));
        // Logged after the commit: lock timeouts surface AT commit, so a log line inside the transaction
        // would claim "paid" for an attempt that is then rolled back.
        if (paid) {
            LOG.info("Order {} paid (message {})", request.orderId(), request.messageId());
        } else {
            LOG.info("Duplicate message {} ignored", request.messageId());
        }
    }

    private static boolean process(PaymentRequested request) {
        if (ProcessedMessage.findById(request.messageId()) != null) {
            return false;
        }
        // Jakarta Persistence 4: typed native query (the untyped getSingleResult() is deprecated for removal).
        ProcessedMessage.getEntityManager()
                .createNativeQuery("select set_config('lock_timeout', :timeout, true)", String.class)
                .setParameter("timeout", LOCK_TIMEOUT)
                .getSingleResult();
        ProcessedMessage.of(request.messageId()).persist();

        CustomerOrder order = CustomerOrder.<CustomerOrder>findByIdOptional(request.orderId())
                .orElseThrow(() -> new IllegalArgumentException("Unknown order " + request.orderId()));
        order.status = OrderStatus.PAID;
        return true;
    }
}
