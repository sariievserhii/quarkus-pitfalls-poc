package dev.sariiev.pitfalls.order;

/** CDI event fired inside the transaction; observed AFTER_SUCCESS (after commit). */
public record OrderCreated(Long orderId) {
}
