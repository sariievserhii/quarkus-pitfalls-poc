package dev.sariiev.pitfalls;

import dev.sariiev.pitfalls.order.CustomerOrder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EntityEqualityTest {

    @Test
    @DisplayName("#13 The entity stays in a HashSet after its id is assigned on persist")
    void hashCodeIsStableAcrossPersist() {
        CustomerOrder order = new CustomerOrder();
        Set<CustomerOrder> set = new HashSet<>();
        set.add(order);

        order.id = 42L; // what persist() does

        assertTrue(set.contains(order));
    }

    @Test
    @DisplayName("#13 Two new (transient) entities are never equal")
    void transientEntitiesAreNotEqual() {
        assertNotEquals(new CustomerOrder(), new CustomerOrder());
    }
}
