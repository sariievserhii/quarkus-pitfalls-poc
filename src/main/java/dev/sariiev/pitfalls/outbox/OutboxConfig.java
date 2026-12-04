package dev.sariiev.pitfalls.outbox;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

/**
 * Type-safe RUNTIME configuration (Spring: @ConfigurationProperties).
 * <p>
 * Pitfall: a @ConfigMapping owns its whole prefix. Every {@code outbox.*} property must be declared here,
 * otherwise startup fails with "does not map to any root". It catches typos early.
 */
@ConfigMapping(prefix = "outbox")
public interface OutboxConfig {

    @WithDefault("100")
    int batchSize();

    Relay relay();

    interface Relay {

        /** e.g. "5s", or "off" to disable the scheduled relay (used in tests). */
        @WithDefault("5s")
        String interval();
    }
}
