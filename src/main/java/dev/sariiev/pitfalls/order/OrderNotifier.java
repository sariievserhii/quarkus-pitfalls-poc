package dev.sariiev.pitfalls.order;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.event.TransactionPhase;
import org.jboss.logging.Logger;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Quarkus equivalent of Spring's {@code @TransactionalEventListener(phase = AFTER_COMMIT)}:
 * a CDI transactional observer. If the transaction rolls back, this is never called,
 * so we never notify anybody about an order that doesn't exist.
 */
@ApplicationScoped
public class OrderNotifier {

    private static final Logger LOG = Logger.getLogger(OrderNotifier.class);

    private final Set<Long> notified = ConcurrentHashMap.newKeySet();

    void onOrderCreated(@Observes(during = TransactionPhase.AFTER_SUCCESS) OrderCreated event) {
        LOG.infof("Order %d committed, safe to send the confirmation e-mail", event.orderId());
        notified.add(event.orderId());
    }

    public boolean wasNotified(Long orderId) {
        return notified.contains(orderId);
    }
}
