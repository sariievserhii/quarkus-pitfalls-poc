package dev.sariiev.pitfalls.order;

import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.util.List;

/**
 * PITFALL #10: never return entities from REST endpoints (lazy loading during JSON
 * serialization, infinite recursion, leaking the schema). Everything public is a DTO.
 */
public final class OrderDtos {

    private OrderDtos() {
    }

    public record CreateOrderRequest(
            @NotBlank String customer,
            @NotEmpty List<@Valid LineRequest> lines) {
    }

    public record LineRequest(
            @NotBlank String product,
            @Positive int quantity,
            @NotNull @Positive BigDecimal unitPrice) {
    }

    public record ChangeStatusRequest(
            @NotNull OrderStatus status,
            @NotNull Long version) {
    }

    /** Also used as a Panache projection target: {@code CustomerOrder.findAll().project(OrderView.class)}. */
    public record OrderView(Long id, String customer, OrderStatus status, BigDecimal total, long version) {

        public static OrderView from(CustomerOrder order) {
            return new OrderView(order.id, order.customer, order.status, order.getTotal(), order.getVersion());
        }
    }

    public record LineView(String product, int quantity, BigDecimal unitPrice) {
    }

    public record OrderDetails(Long id, String customer, OrderStatus status, BigDecimal total, long version,
                               List<LineView> lines) {

        public static OrderDetails from(CustomerOrder order) {
            return new OrderDetails(order.id, order.customer, order.status, order.getTotal(), order.getVersion(),
                    order.getLines().stream()
                            .map(l -> new LineView(l.getProduct(), l.getQuantity(), l.getUnitPrice()))
                            .toList());
        }
    }

    public record OrderSummary(Long id, String customer, int lineCount) {
    }

    /**
     * PITFALL #19 (native image): this record is serialized with a plain ObjectMapper call,
     * which Quarkus cannot detect at build time. Without @RegisterForReflection it works on
     * the JVM and fails in a native executable.
     */
    @RegisterForReflection
    public record OrderCreatedPayload(Long orderId, String customer, BigDecimal total) {
    }
}
