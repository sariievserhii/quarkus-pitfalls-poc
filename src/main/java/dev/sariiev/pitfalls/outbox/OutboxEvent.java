package dev.sariiev.pitfalls.outbox;

import io.quarkus.hibernate.orm.panache.PanacheEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;

/** Transactional outbox row: written in the same transaction as the business change. */
@Entity
@Table(indexes = @Index(name = "idx_outbox_unpublished", columnList = "publishedAt"))
public class OutboxEvent extends PanacheEntity {

    @Column(nullable = false)
    public String aggregateType;

    @Column(nullable = false)
    public String aggregateId;

    @Column(nullable = false)
    public String type;

    @Column(nullable = false, length = 4000)
    public String payload;

    @Column(nullable = false)
    public Instant createdAt = Instant.now();

    public Instant publishedAt;

    public static OutboxEvent record(String aggregateType, Object aggregateId, String type, String payload) {
        OutboxEvent event = new OutboxEvent();
        event.aggregateType = aggregateType;
        event.aggregateId = String.valueOf(aggregateId);
        event.type = type;
        event.payload = payload;
        event.persist();
        return event;
    }
}
