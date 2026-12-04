package dev.sariiev.pitfalls.reactive;

import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * PITFALL #21: a Uni is LAZY and is re-executed for EVERY subscriber.
 * Two subscribers to {@link #rate()} mean two remote calls. memoize() caches the result.
 */
@ApplicationScoped
public class ExchangeRateClient {

    private final AtomicInteger remoteCalls = new AtomicInteger();

    public Uni<BigDecimal> rate() {
        return Uni.createFrom().item(() -> {
            remoteCalls.incrementAndGet(); // pretend this is an HTTP call
            return new BigDecimal("11.45");
        });
    }

    public Uni<BigDecimal> cachedRate() {
        return rate().memoize().indefinitely();
    }

    public int remoteCalls() {
        return remoteCalls.get();
    }
}
