package dev.sariiev.pitfalls.locking;

import dev.sariiev.pitfalls.order.CustomerOrder;
import dev.sariiev.pitfalls.order.OrderDtos.OrderView;
import dev.sariiev.pitfalls.order.OrderStatus;
import io.quarkus.narayana.jta.QuarkusTransaction;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;

/**
 * Demo endpoint for PITFALL #24 (what the HTTP client sees). It simulates "another user" who changes
 * the order between our read and our write, so the conflict is deterministic.
 */
@Path("/api/locking")
public class LockingPitfallsResource {

    private final OptimisticLockingPitfalls pitfalls;

    LockingPitfallsResource(OptimisticLockingPitfalls pitfalls) {
        this.pitfalls = pitfalls;
    }

    @PUT
    @Path("/orders/{id}/status/{status}/with-concurrent-edit")
    public OrderView changeStatusWithConcurrentEdit(@PathParam("id") long id, @PathParam("status") OrderStatus status,
                                                    @QueryParam("flush") boolean flush) {
        Runnable otherUser = () -> QuarkusTransaction.requiringNew().run(() -> {
            CustomerOrder order = CustomerOrder.findById(id);
            order.customer = order.customer + " (edited)";
        });
        return flush
                ? pitfalls.changeStatusConflictAtFlush(id, status, otherUser)
                : pitfalls.changeStatusConflictAtCommit(id, status, otherUser);
    }

    /** PITFALL #27 over HTTP: the order is cancelled while we ship one of its lines. */
    @PUT
    @Path("/orders/{orderId}/lines/{lineId}/ship-with-concurrent-cancel")
    public void shipWithConcurrentCancel(@PathParam("orderId") long orderId, @PathParam("lineId") long lineId) {
        pitfalls.shipLineOptimistic(lineId,
                () -> QuarkusTransaction.requiringNew().run(() -> pitfalls.cancel(orderId, () -> { })));
    }
}
