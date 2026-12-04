package dev.sariiev.pitfalls.order;

import io.quarkus.hibernate.orm.panache.PanacheEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;

import java.math.BigDecimal;

@Entity
public class OrderLine extends PanacheEntity {

    @Column(nullable = false)
    public String product;

    @Column(nullable = false)
    public int quantity;

    @Column(nullable = false, precision = 12, scale = 2)
    public BigDecimal unitPrice;

    /** Set when the line leaves the warehouse. Used by the aggregate-locking pitfalls (#26, #27). */
    @Column(nullable = false)
    public boolean shipped;

    /** @ManyToOne is EAGER by default in JPA. Always make it LAZY explicitly. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id")
    public CustomerOrder order;

    public static OrderLine of(String product, int quantity, BigDecimal unitPrice) {
        OrderLine line = new OrderLine();
        line.product = product;
        line.quantity = quantity;
        line.unitPrice = unitPrice;
        return line;
    }
}
