package dev.sariiev.pitfalls.messaging;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import java.time.Instant;

/** Idempotency store: the primary key makes a second processing of the same message impossible. */
@Entity
public class ProcessedMessage extends PanacheEntityBase {

    @Id
    public String messageId;

    @Column(nullable = false)
    public Instant processedAt = Instant.now();

    public static ProcessedMessage of(String messageId) {
        ProcessedMessage processed = new ProcessedMessage();
        processed.messageId = messageId;
        return processed;
    }
}
