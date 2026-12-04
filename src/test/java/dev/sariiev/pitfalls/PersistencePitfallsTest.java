package dev.sariiev.pitfalls;

import dev.sariiev.pitfalls.order.CustomerOrder;
import dev.sariiev.pitfalls.order.OrderService;
import dev.sariiev.pitfalls.order.OrderStatus;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@QuarkusTest
class PersistencePitfallsTest {

    @Inject
    OrderService orders;

    @Inject
    SessionFactory sessionFactory;

    @Test
    @DisplayName("#9 N+1: lazy collections cost extra queries, a fetch join needs exactly one")
    void nPlusOneVersusFetchJoin() {
        for (int i = 0; i < 20; i++) {
            orders.create(TestData.order(2));
        }
        Statistics stats = sessionFactory.getStatistics();

        stats.clear();
        orders.summariesNaive();
        long naive = stats.getPrepareStatementCount();

        stats.clear();
        orders.summariesWithFetchJoin();
        long fetchJoin = stats.getPrepareStatementCount();

        System.out.printf("N+1 demo: naive=%d statements, fetch join=%d statement(s), orders=%d%n",
                naive, fetchJoin, CustomerOrder.count());
        assertEquals(1, fetchJoin);
        assertTrue(naive > 1, "lazy loading issued extra queries");
    }

    @Test
    @DisplayName("#14 @Version: the second concurrent writer fails instead of overwriting (lost update)")
    void optimisticLockingPreventsLostUpdate() {
        Long id = orders.create(TestData.order(1)).id();

        // Two users load the same order (detached copies, both version 0)...
        CustomerOrder alice = QuarkusTransaction.requiringNew().call(() -> CustomerOrder.findById(id));
        CustomerOrder bob = QuarkusTransaction.requiringNew().call(() -> CustomerOrder.findById(id));

        // ...Alice saves first,
        alice.status = OrderStatus.PAID;
        QuarkusTransaction.requiringNew().run(() -> CustomerOrder.getEntityManager().merge(alice));

        // ...Bob's change is based on a stale version and is rejected.
        bob.status = OrderStatus.CANCELLED;
        Throwable error = assertThrows(Throwable.class,
                () -> QuarkusTransaction.requiringNew().run(() -> CustomerOrder.getEntityManager().merge(bob)));
        assertTrue(TestData.causeChainMentions(error, "OptimisticLock", "StaleObjectState"), error.toString());

        CustomerOrder stored = CustomerOrder.findById(id);
        assertEquals(OrderStatus.PAID, stored.status);
        assertEquals(1, stored.getVersion());
    }
}
