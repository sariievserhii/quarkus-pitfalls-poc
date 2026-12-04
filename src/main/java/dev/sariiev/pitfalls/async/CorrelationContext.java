package dev.sariiev.pitfalls.async;

import jakarta.enterprise.context.RequestScoped;

/** Request-scoped state, like Spring's ThreadLocal-based contexts (security, MDC, transactions). */
@RequestScoped
public class CorrelationContext {

    private String correlationId;

    public String get() {
        return correlationId;
    }

    public void set(String correlationId) {
        this.correlationId = correlationId;
    }
}
