package dev.sariiev.pitfalls.order;

import io.quarkus.hibernate.orm.panache.PanacheEntity;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Aggregate root. Plain data ({@code customer}, {@code status}) is a public field, idiomatic Panache.
 * State that must stay consistent ({@code total}, {@code lines}, {@code version}) is private with getters
 * and changes only through {@link #addLine}.
 */
@Entity
@Table(name = "customer_order")
public class CustomerOrder extends PanacheEntity {

    @Column(nullable = false)
    public String customer;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    public OrderStatus status = OrderStatus.NEW;

    /** Derived from the lines: only {@link #addLine} changes it. */
    @Getter
    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal total = BigDecimal.ZERO;

    /** PITFALL #6: lost updates. Optimistic locking makes concurrent writers fail instead of silently overwriting. */
    @Getter
    @Version
    private long version;

    /**
     * LAZY by default for @OneToMany. Reading it outside a session/transaction is the classic LazyInitializationException.
     * Not final although IntelliJ suggests it: Hibernate replaces this list with its own PersistentBag on load.
     */
    @SuppressWarnings("FieldMayBeFinal")
    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<OrderLine> lines = new ArrayList<>();

    public void addLine(OrderLine line) {
        line.attachTo(this);
        lines.add(line);
        total = total.add(line.getUnitPrice().multiply(BigDecimal.valueOf(line.getQuantity())));
    }

    /** Read-only view: lines are added through {@link #addLine}, which also keeps the total right. */
    public List<OrderLine> getLines() {
        return Collections.unmodifiableList(lines);
    }

    /**
     * Id-based equality. Never Lombok @Data on an entity (lombok.config bans it): it touches lazy collections
     * and the hashCode changes when the id is assigned on persist. A constant hashCode keeps the entity
     * findable in a HashSet before and after persist.
     */
    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof CustomerOrder other)) {
            return false;
        }
        return id != null && id.equals(other.id);
    }

    @Override
    public int hashCode() {
        return CustomerOrder.class.hashCode();
    }
}
