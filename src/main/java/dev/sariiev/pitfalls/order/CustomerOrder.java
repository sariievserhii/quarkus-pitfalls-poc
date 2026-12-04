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
 * Aggregate root.
 * <p>
 * PITFALL #37 (encapsulation with Panache): a hybrid on purpose.
 * <ul>
 *     <li>Plain data ({@code customer}, {@code status}) stays a public field, idiomatic Panache. Quarkus generates
 *     accessors and rewrites every {@code order.status = x} in application code into {@code setStatus(x)},
 *     so a hand-written setter still guards every assignment (see {@link #setStatus}). At runtime the field is
 *     even downgraded to {@code protected}: plain reflection and Jackson see only the accessors.</li>
 *     <li>State with invariants ({@code total}, {@code lines}, {@code version}) is private with a getter only.
 *     A public field, even with a guarding setter, can't express "not settable from outside".</li>
 * </ul>
 * Hibernate uses FIELD access here (the id mapping in PanacheEntity is on a field), so private fields and
 * custom accessors don't change what is persisted.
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

    /** PITFALL #14: lost updates. Optimistic locking makes concurrent writers fail instead of silently overwriting. */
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

    /**
     * Custom setter for a public field: Panache uses it instead of generating one, and every
     * {@code order.status = x} in application code is compiled into a call to it.
     * Rule: a cancelled order is final.
     */
    public void setStatus(OrderStatus status) {
        if (this.status == OrderStatus.CANCELLED && status != OrderStatus.CANCELLED) {
            throw new IllegalStateException("Order " + id + " is cancelled and can't become " + status);
        }
        this.status = status;
    }

    /** Read-only view: lines are added through {@link #addLine}, which also keeps the total right. */
    public List<OrderLine> getLines() {
        return Collections.unmodifiableList(lines);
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
