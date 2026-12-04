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

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Aggregate root.
 * <p>
 * Panache note: the fields look public, but Quarkus rewrites every field access into
 * generated getters/setters at build time, so Hibernate still sees property access.
 */
@Entity
@Table(name = "customer_order")
public class CustomerOrder extends PanacheEntity {

    @Column(nullable = false)
    public String customer;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    public OrderStatus status = OrderStatus.NEW;

    @Column(nullable = false, precision = 12, scale = 2)
    public BigDecimal total = BigDecimal.ZERO;

    /** PITFALL #14: lost updates. Optimistic locking makes concurrent writers fail instead of silently overwriting. */
    @Version
    public long version;

    /** LAZY by default for @OneToMany. Reading it outside a session/transaction is the classic LazyInitializationException. */
    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    public List<OrderLine> lines = new ArrayList<>();

    public void addLine(OrderLine line) {
        line.order = this;
        lines.add(line);
        total = total.add(line.unitPrice.multiply(BigDecimal.valueOf(line.quantity)));
    }

    /**
     * PITFALL #13: equals/hashCode on entities.
     * Never use Lombok @Data here: it touches lazy collections and breaks when the id is assigned on persist.
     * Identity is the id once assigned; hashCode is constant so the entity stays findable in a HashSet
     * before and after persist.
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
