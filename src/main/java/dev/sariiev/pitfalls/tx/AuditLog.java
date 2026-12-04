package dev.sariiev.pitfalls.tx;

import io.quarkus.hibernate.orm.panache.PanacheEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;

import java.time.Instant;

/** Simple table used to prove whether a transaction committed or rolled back. */
@Entity
public class AuditLog extends PanacheEntity {

    @Column(nullable = false)
    public String message;

    @Column(nullable = false)
    public Instant createdAt = Instant.now();

    public static AuditLog of(String message) {
        AuditLog log = new AuditLog();
        log.message = message;
        return log;
    }

    public static long countByMessage(String message) {
        return count("message", message);
    }
}
