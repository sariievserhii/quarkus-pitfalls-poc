package dev.sariiev.pitfalls.locking;

import io.quarkus.hibernate.orm.panache.PanacheEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;

/**
 * A "hot row": many requests decrement the same counter. Classic territory for pessimistic locking.
 * <p>
 * Deliberately has NO {@code @Version}: without it Hibernate cannot detect a stale write at all,
 * which is exactly what the pessimistic pitfalls (#28, #30, #35) need to show.
 */
@Entity
public class StockItem extends PanacheEntity {

    @Column(nullable = false, unique = true)
    public String sku;

    @Column(nullable = false)
    public int available;

    public static StockItem bySku(String sku) {
        return find("sku", sku).firstResult();
    }
}
