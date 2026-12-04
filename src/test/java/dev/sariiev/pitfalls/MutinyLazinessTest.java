package dev.sariiev.pitfalls;

import dev.sariiev.pitfalls.reactive.ExchangeRateClient;
import io.smallrye.mutiny.Uni;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MutinyLazinessTest {

    @Test
    @DisplayName("#21 A Uni does nothing until subscribed, and runs again for every subscriber")
    void uniIsLazyAndReExecuted() {
        ExchangeRateClient client = new ExchangeRateClient();

        Uni<BigDecimal> rate = client.rate();
        assertEquals(0, client.remoteCalls(), "nothing happens without a subscriber");

        rate.await().indefinitely();
        rate.await().indefinitely();
        assertEquals(2, client.remoteCalls(), "each subscription repeats the remote call");
    }

    @Test
    @DisplayName("#21 Fix: memoize() shares one result between subscribers")
    void memoizeCachesTheResult() {
        ExchangeRateClient client = new ExchangeRateClient();

        Uni<BigDecimal> rate = client.cachedRate();
        rate.await().indefinitely();
        rate.await().indefinitely();
        assertEquals(1, client.remoteCalls());
    }
}
