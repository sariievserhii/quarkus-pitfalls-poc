package dev.sariiev.pitfalls;

import dev.sariiev.pitfalls.async.AsyncPitfalls;
import dev.sariiev.pitfalls.cdi.ForgottenFeeCalculator;
import dev.sariiev.pitfalls.cdi.LazyReferenceDataCache;
import dev.sariiev.pitfalls.cdi.LegacyFeeCalculator;
import dev.sariiev.pitfalls.cdi.ReferenceDataCache;
import io.quarkus.arc.Arc;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.context.ContextNotActiveException;
import jakarta.inject.Inject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

@QuarkusTest
class CdiAndAsyncPitfallsTest {

    @Inject
    ReferenceDataCache eagerCache;

    @Inject
    LazyReferenceDataCache lazyCache;

    @Inject
    AsyncPitfalls async;

    @Test
    @DisplayName("#15 Unused beans are removed at build time unless @Unremovable")
    void unusedBeansAreRemoved() {
        assertTrue(Arc.container().instance(LegacyFeeCalculator.class).isAvailable(), "@Unremovable bean is kept");
        assertFalse(Arc.container().instance(ForgottenFeeCalculator.class).isAvailable(), "unused bean was removed");
    }

    @Test
    @DisplayName("#16 @ApplicationScoped is lazy: warm-up must observe StartupEvent")
    void startupObserverWarmsUpEagerly() {
        assertTrue(eagerCache.isWarm(), "StartupEvent observer ran at startup");

        // The app is fully started, yet the @PostConstruct "warm-up" has not run: the bean does not exist yet.
        assertFalse(LazyReferenceDataCache.isCreated());
        assertTrue(lazyCache.isWarm(), "the first call creates the bean and warms it up, inside this call");
        assertTrue(LazyReferenceDataCache.isCreated());
    }

    @Test
    @DisplayName("#16b ManagedExecutor propagates the request context, CompletableFuture does not")
    void contextPropagation() {
        assertEquals("corr-1", async.withManagedExecutor("corr-1"));
        assertInstanceOf(ContextNotActiveException.class, async.withPlainCompletableFuture("corr-2"));
    }
}
