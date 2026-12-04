package dev.sariiev.pitfalls.messaging;

import dev.sariiev.pitfalls.order.CustomerOrder;
import dev.sariiev.pitfalls.order.OrderStatus;
import io.smallrye.common.annotation.Blocking;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.jboss.logging.Logger;

/**
 * PITFALL #20: an @Incoming method runs on the Vert.x event loop unless it is @Blocking.
 * JDBC on the event loop blocks every other message and request on that thread.
 * <p>
 * PITFALL #22: Kafka delivery is at-least-once (rebalances, retries, outbox re-sends), so the consumer
 * is idempotent: the message id is stored in the same transaction as the business change.
 * A message that still fails goes to the dead-letter queue (see application.properties).
 */
@ApplicationScoped
public class PaymentRequestConsumer {

    private static final Logger LOG = Logger.getLogger(PaymentRequestConsumer.class);

    @Incoming("payment-requests")
    @Blocking
    @Transactional
    public void onPaymentRequested(PaymentRequested request) {
        if (ProcessedMessage.findById(request.messageId()) != null) {
            LOG.infof("Duplicate message %s ignored", request.messageId());
            return;
        }
        ProcessedMessage.of(request.messageId()).persist();

        CustomerOrder order = CustomerOrder.<CustomerOrder>findByIdOptional(request.orderId())
                .orElseThrow(() -> new IllegalArgumentException("Unknown order " + request.orderId()));
        order.status = OrderStatus.PAID;
        LOG.infof("Order %d paid (message %s)", order.id, request.messageId());
    }
}
