package dev.sariiev.pitfalls.order;

import io.quarkus.hibernate.orm.panache.PanacheEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import lombok.Getter;

import java.math.BigDecimal;

/**
 * Child of the {@link CustomerOrder} aggregate. Read-only from outside: changing quantity or price after the
 * line was added would silently make the order's total wrong.
 */
@Entity
@Getter
public class OrderLine extends PanacheEntity {

    @Column(nullable = false)
    private String product;

    @Column(nullable = false)
    private int quantity;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal unitPrice;

    /** {@code @ManyToOne} is EAGER by default in JPA. Always make it LAZY explicitly. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id")
    private CustomerOrder order;

    public static OrderLine of(String product, int quantity, BigDecimal unitPrice) {
        OrderLine line = new OrderLine();
        line.product = product;
        line.quantity = quantity;
        line.unitPrice = unitPrice;
        return line;
    }

    /** Only the aggregate root wires the back-reference, see {@link CustomerOrder#addLine}. */
    void attachTo(CustomerOrder order) {
        this.order = order;
    }
}
