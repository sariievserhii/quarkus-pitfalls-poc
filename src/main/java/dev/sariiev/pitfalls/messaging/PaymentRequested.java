package dev.sariiev.pitfalls.messaging;

/** Kafka payload. messageId is the idempotency key. Quarkus generates the Jackson deserializer for it. */
public record PaymentRequested(String messageId, Long orderId) {
}
