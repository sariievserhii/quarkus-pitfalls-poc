package dev.sariiev.pitfalls.cdi;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * PITFALL #16, the broken variant: warm-up in {@code @PostConstruct} (or the constructor) looks like
 * "load at startup", but an @ApplicationScoped bean is only created on its FIRST USE.
 * So the first request pays for the warm-up, and a broken data source is only noticed in production traffic.
 */
@ApplicationScoped
public class LazyReferenceDataCache {

    /** Static on purpose: lets the test ask "was the bean created?" without creating it via the client proxy. */
    private static final AtomicBoolean CREATED = new AtomicBoolean();

    private final Map<String, String> currencies = new ConcurrentHashMap<>();

    @PostConstruct
    void warmUp() {
        currencies.putAll(Map.of("EUR", "Euro", "SEK", "Swedish krona", "USD", "US dollar"));
        CREATED.set(true);
    }

    public static boolean isCreated() {
        return CREATED.get();
    }

    public boolean isWarm() {
        return !currencies.isEmpty();
    }
}
