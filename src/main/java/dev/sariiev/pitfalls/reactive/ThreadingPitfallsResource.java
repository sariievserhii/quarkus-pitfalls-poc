package dev.sariiev.pitfalls.reactive;

import dev.sariiev.pitfalls.order.CustomerOrder;
import io.smallrye.common.annotation.Blocking;
import io.smallrye.common.annotation.RunOnVirtualThread;
import io.smallrye.mutiny.Uni;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;

/**
 * PITFALL #20: Quarkus REST picks the thread from the method SIGNATURE.
 * Returning Uni/Multi means "I'm non-blocking", so the method runs on the Vert.x event loop.
 * Calling JDBC there blocks the event loop; Quarkus detects it and fails the request.
 */
@Path("/api/threading/orders/count")
public class ThreadingPitfallsResource {

    /** Anti-pattern kept on purpose: blocking Hibernate ORM call on the event loop -> HTTP 500. */
    @GET
    @Path("/event-loop")
    public Uni<Long> countOnEventLoop() {
        return Uni.createFrom().item(() -> CustomerOrder.count());
    }

    /**
     * Fix 1: keep the reactive signature, but run on a worker thread.
     * <p>
     * Panache pitfall: write {@code () -> CustomerOrder.count()}, NOT {@code CustomerOrder::count}.
     * A method reference binds to PanacheEntityBase.count(), which Quarkus does not enhance, and fails with
     * "did you forget to annotate your entity with @Entity?".
     */
    @GET
    @Path("/worker")
    @Blocking
    public Uni<Long> countOnWorkerThread() {
        return Uni.createFrom().item(() -> CustomerOrder.count());
    }

    /** Fix 2 (Java 21+): blocking code style on a cheap virtual thread. */
    @GET
    @Path("/virtual")
    @RunOnVirtualThread
    public long countOnVirtualThread() {
        return CustomerOrder.count();
    }
}
