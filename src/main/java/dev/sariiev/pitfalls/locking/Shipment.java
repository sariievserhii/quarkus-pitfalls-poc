package dev.sariiev.pitfalls.locking;

import io.quarkus.hibernate.orm.panache.PanacheEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;

/**
 * Business rule: at most ONE shipment per order. Intentionally no unique constraint on orderId,
 * so the rule is enforced only by application code (PITFALL #33).
 */
@Entity
public class Shipment extends PanacheEntity {

    @Column(nullable = false)
    public Long orderId;

    public static long countForOrder(long orderId) {
        return count("orderId", orderId);
    }
}
