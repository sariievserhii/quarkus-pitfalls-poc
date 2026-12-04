package dev.sariiev.pitfalls.order;

import dev.sariiev.pitfalls.order.OrderDtos.ChangeStatusRequest;
import dev.sariiev.pitfalls.order.OrderDtos.CreateOrderRequest;
import dev.sariiev.pitfalls.order.OrderDtos.OrderDetails;
import dev.sariiev.pitfalls.order.OrderDtos.OrderView;
import jakarta.validation.Valid;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import org.jboss.resteasy.reactive.ResponseStatus;

import java.util.List;

/**
 * Methods return plain objects (not Uni), so Quarkus REST runs them on a worker thread
 * where blocking JDBC calls are allowed. See {@code reactive.ThreadingPitfallsResource}.
 */
@Path("/api/orders")
public class OrderResource {

    private final OrderService orders;

    OrderResource(OrderService orders) {
        this.orders = orders;
    }

    @POST
    @ResponseStatus(201)
    public OrderView create(@Valid CreateOrderRequest request) {
        return orders.create(request);
    }

    @GET
    public List<OrderView> list() {
        return orders.list();
    }

    @GET
    @Path("/{id}")
    public OrderDetails get(@PathParam("id") long id) {
        return orders.details(id);
    }

    @PUT
    @Path("/{id}/status")
    public OrderView changeStatus(@PathParam("id") long id, @Valid ChangeStatusRequest request) {
        return orders.changeStatus(id, request);
    }
}
