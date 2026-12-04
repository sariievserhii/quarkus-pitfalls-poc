package dev.sariiev.pitfalls.outbox;

import io.quarkus.scheduler.Scheduled;
import io.quarkus.scheduler.Scheduled.ConcurrentExecution;
import io.smallrye.reactive.messaging.MutinyEmitter;
import io.smallrye.reactive.messaging.kafka.api.OutgoingKafkaRecordMetadata;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Message;

import java.time.Instant;
import java.util.List;

/**
 * Publishes outbox rows to Kafka. Delivery is at-least-once, so consumers must be idempotent
 * (see PaymentRequestConsumer).
 */
@ApplicationScoped
@Slf4j
@RequiredArgsConstructor
public class OutboxRelay {

    /** Hibernate's lock-timeout value for SKIP LOCKED. */
    private static final int SKIP_LOCKED = -2;

    /** PITFALL #36: this qualifier reaches the generated constructor only via lombok.copyableAnnotations. */
    @Channel("order-events")
    private final MutinyEmitter<String> emitter;
    private final OutboxConfig config;

    /**
     * PITFALL #17: @Scheduled runs on EVERY pod. ConcurrentExecution.SKIP only prevents overlap inside one
     * instance. Across pods we rely on SELECT ... FOR UPDATE SKIP LOCKED: each pod claims different rows
     * (proven on PostgreSQL in OutboxAndMessagingTest).
     * <p>
     * Trade-off: the row locks are held while we wait for Kafka acks. SKIP LOCKED means other pods never
     * wait for them, and rows are locked in id order (no deadlocks, PITFALL #32), but a slow broker keeps
     * this transaction open, so it must stay well below the transaction timeout (PITFALL #7).
     */
    @Scheduled(identity = "outbox-relay", every = "${outbox.relay.interval}", concurrentExecution = ConcurrentExecution.SKIP)
    void scheduledRelay() {
        publishPending();
    }

    @Transactional
    public int publishPending() {
        List<OutboxEvent> batch = OutboxEvent.<OutboxEvent>find("publishedAt is null order by id")
                .withLock(LockModeType.PESSIMISTIC_WRITE)
                .withHint("jakarta.persistence.lock.timeout", SKIP_LOCKED)
                .page(0, config.batchSize())
                .list();

        for (OutboxEvent event : batch) {
            Message<String> message = Message.of(event.payload)
                    .addMetadata(OutgoingKafkaRecordMetadata.<String>builder()
                            .withKey(event.aggregateId) // same key -> same partition -> per-order ordering
                            .build());
            emitter.sendMessageAndAwait(message);
            event.publishedAt = Instant.now();
            LOG.debug("Published outbox event {} ({} for {} {})", event.id, event.type, event.aggregateType, event.aggregateId);
        }
        if (!batch.isEmpty()) {
            LOG.info("Published {} outbox event(s)", batch.size());
        }
        return batch.size();
    }
}
