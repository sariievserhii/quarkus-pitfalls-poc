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
