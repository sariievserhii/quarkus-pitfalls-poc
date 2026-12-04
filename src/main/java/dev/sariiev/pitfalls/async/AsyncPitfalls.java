package dev.sariiev.pitfalls.async;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.control.ActivateRequestContext;
import org.eclipse.microprofile.context.ManagedExecutor;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * PITFALL #16b: Quarkus has no @Async. Plain CompletableFuture.supplyAsync() runs on the common
 * ForkJoinPool, which knows nothing about the CDI request context or the transaction.
 * ManagedExecutor (MicroProfile Context Propagation) carries the context over to the new thread.
 */
@ApplicationScoped
public class AsyncPitfalls {

    private final ManagedExecutor executor;
    private final CorrelationContext context;

    AsyncPitfalls(ManagedExecutor executor, CorrelationContext context) {
        this.executor = executor;
        this.context = context;
    }

    @ActivateRequestContext
    public String withManagedExecutor(String correlationId) {
        context.set(correlationId);
        return executor.supplyAsync(context::get).toCompletableFuture().join();
    }

    /** Anti-pattern: returns the exception that the worker thread got. */
    @ActivateRequestContext
    public Throwable withPlainCompletableFuture(String correlationId) {
        context.set(correlationId);
        try {
            CompletableFuture.supplyAsync(context::get).join();
            return null;
        } catch (CompletionException e) {
            return e.getCause();
        }
    }
}
