package dev.sariiev.pitfalls;

import dev.sariiev.pitfalls.order.OrderDtos.CreateOrderRequest;
import dev.sariiev.pitfalls.order.OrderDtos.LineRequest;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public final class TestData {

    private TestData() {
    }

    public static CreateOrderRequest order(int lines) {
        List<LineRequest> lineRequests = java.util.stream.IntStream.rangeClosed(1, lines)
                .mapToObj(i -> new LineRequest("product-" + i, i, new BigDecimal("9.99")))
                .toList();
        return new CreateOrderRequest("customer-" + UUID.randomUUID(), lineRequests);
    }

    public static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }

    /** SQLState of the first SQLException in the cause chain, e.g. 40001 (serialization) or 40P01 (deadlock). */
    public static String sqlState(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            if (c instanceof java.sql.SQLException sql) {
                return sql.getSQLState();
            }
        }
        return null;
    }

    /** "Outer -> Cause -> Root", handy in assertion messages. */
    public static String causeChain(Throwable t) {
        StringBuilder sb = new StringBuilder();
        for (Throwable c = t; c != null; c = c.getCause()) {
            sb.append(sb.isEmpty() ? "" : " -> ").append(c.getClass().getName());
        }
        return sb.toString();
    }

    public static boolean causeChainMentions(Throwable t, String... names) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            for (String name : names) {
                if (c.getClass().getName().contains(name)) {
                    return true;
                }
            }
        }
        return false;
    }
}
