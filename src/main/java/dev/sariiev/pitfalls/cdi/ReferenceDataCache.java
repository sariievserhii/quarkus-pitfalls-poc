package dev.sariiev.pitfalls.cdi;

import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import lombok.extern.jbosslog.JBossLog;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * PITFALL #16: @ApplicationScoped beans are created LAZILY, on first use. Warm-up code in the
 * constructor would run on the first request, not at startup. Observing StartupEvent fixes it.
 */
@ApplicationScoped
@JBossLog
public class ReferenceDataCache {

    private final Map<String, String> currencies = new ConcurrentHashMap<>();

    void warmUp(@Observes StartupEvent event) {
        currencies.putAll(Map.of("EUR", "Euro", "SEK", "Swedish krona", "USD", "US dollar"));
        LOG.infof("Reference data loaded at startup: %d currencies", currencies.size());
    }

    public boolean isWarm() {
        return !currencies.isEmpty();
    }
}
