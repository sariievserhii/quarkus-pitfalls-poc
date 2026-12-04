package dev.sariiev.pitfalls.cdi;

import jakarta.enterprise.context.ApplicationScoped;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** PITFALL #16, the lazy variant: nothing happens at startup, the bean is created on first call. */
@ApplicationScoped
public class LazyReferenceDataCache {

    private final Map<String, String> currencies = new ConcurrentHashMap<>();

    public boolean isWarm() {
        return !currencies.isEmpty();
    }
}
