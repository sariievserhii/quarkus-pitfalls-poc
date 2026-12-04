package dev.sariiev.pitfalls.order;

import dev.sariiev.pitfalls.order.OrderDtos.ChangeStatusRequest;
import dev.sariiev.pitfalls.order.OrderDtos.CreateOrderRequest;
import dev.sariiev.pitfalls.order.OrderDtos.OrderCreatedPayload;
import dev.sariiev.pitfalls.order.OrderDtos.OrderDetails;
import dev.sariiev.pitfalls.order.OrderDtos.OrderSummary;
import dev.sariiev.pitfalls.order.OrderDtos.OrderView;
import dev.sariiev.pitfalls.outbox.OutboxEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.persistence.OptimisticLockException;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.NotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

/**
 * Logging rules used in this service: ids, statuses and amounts only, never customer data (GDPR: logs are
 * copied to many systems and kept long). "Order created" is logged at INFO by OrderNotifier AFTER the commit;
 * logging it here would also report orders that are rolled back a moment later.
 */
@ApplicationScoped
@Slf4j
@RequiredArgsConstructor
public class OrderService {

    private final Event<OrderCreated> orderCreated;
    private final ObjectMapper objectMapper;

    /**
     * PITFALL #10 (dual write): we do NOT call Kafka here. The event is stored in the outbox table
     * in the same DB transaction, and {@link dev.sariiev.pitfalls.outbox.OutboxRelay} publishes it later.
     * Either both the order and the event are committed, or neither is.
     */
    @Transactional
    public OrderView create(CreateOrderRequest request) {
        CustomerOrder order = new CustomerOrder();
        order.customer = request.customer();
        request.lines().forEach(l -> order.addLine(OrderLine.of(l.product(), l.quantity(), l.unitPrice())));
        order.persist();
        LOG.debug("Order {} persisted, not committed yet: {} line(s), total {}",
                order.id, order.getLines().size(), order.getTotal());

        OutboxEvent.record("Order", order.id, "OrderCreated",
                toJson(new OrderCreatedPayload(order.id, order.customer, order.getTotal())));

        // Observed with TransactionPhase.AFTER_SUCCESS: the observer runs only if this transaction commits.
        orderCreated.fire(new OrderCreated(order.id));
        return OrderView.from(order);
    }

    /** Reads don't need a transaction in Quarkus; the fetch join loads lines in the same query. */
    public OrderDetails details(long id) {
        return CustomerOrder.<CustomerOrder>find("from CustomerOrder o left join fetch o.lines where o.id = ?1", id)
                .firstResultOptional()
                .map(OrderDetails::from)
                .orElseThrow(() -> new NotFoundException("Order " + id + " not found"));
    }

    /** DTO projection: selects only the needed columns, no entities, no lazy loading. */
    public List<OrderView> list() {
        return CustomerOrder.findAll().project(OrderView.class).list();
    }

    /**
     * PITFALL #4 (N+1), anti-pattern kept on purpose for the test:
     * 1 query for the orders + 1 query per order to initialise {@code lines}.
     * Quarkus mitigates this by default with batch fetching (quarkus.hibernate-orm.fetch.batch-size=16),
     * so it becomes 1 + N/16 queries, but it is still more than one.
     */
    @Transactional
    public List<OrderSummary> summariesNaive() {
        List<CustomerOrder> orders = CustomerOrder.listAll();
        return orders.stream().map(o -> new OrderSummary(o.id, o.customer, o.getLines().size())).toList();
    }

    /** Fix for PITFALL #4: one query with a fetch join. */
    @Transactional
    public List<OrderSummary> summariesWithFetchJoin() {
        List<CustomerOrder> orders = CustomerOrder.list("select distinct o from CustomerOrder o left join fetch o.lines");
        return orders.stream().map(o -> new OrderSummary(o.id, o.customer, o.getLines().size())).toList();
    }

    /**
     * PITFALL #6 (lost update): the client sends the version it last saw. If someone changed the
     * order in the meantime, we answer 409 instead of overwriting their change.
     * The @Version column additionally protects against two concurrent transactions.
     */
    @Transactional
    public OrderView changeStatus(long id, ChangeStatusRequest request) {
        CustomerOrder order = CustomerOrder.<CustomerOrder>findByIdOptional(id)
                .orElseThrow(() -> new NotFoundException("Order " + id + " not found"));
        if (order.getVersion() != request.version()) {
            throw new OptimisticLockException("Order " + id + " was modified concurrently (your version "
                    + request.version() + ", current " + order.getVersion() + ")");
        }
        OrderStatus previous = order.status;
        order.status = request.status();
        CustomerOrder.flush(); // flush now so the response carries the incremented version
        // After the flush the UPDATE has matched its version, so only a failing commit could still undo this.
        LOG.info("Order {} status {} -> {} (version {})", id, previous, order.status, order.getVersion());
        return OrderView.from(order);
    }

    /** Quarkus 4 uses Jackson 3 (tools.jackson): exceptions are unchecked, no try/catch needed. */
    private String toJson(Object payload) {
        return objectMapper.writeValueAsString(payload);
    }
}
