package dev.sariiev.pitfalls.locking;

import dev.sariiev.pitfalls.order.CustomerOrder;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;

import java.util.List;

/**
 * Pessimistic-locking pitfalls (#28-#35). Proven in PessimisticLockingPitfallsTest against real PostgreSQL:
 * H2 implements row locks, lock timeouts and deadlock detection differently, so it can't prove any of this.
 * <p>
 * {@code afterRead}/{@code afterFirstLock} hooks let the tests interleave a competing transaction
 * at a precise point.
 */
@ApplicationScoped
public class PessimisticLockingPitfalls {

    /** Hibernate's lock-timeout hint values: 0 = NOWAIT, -2 = SKIP LOCKED, -1 = wait forever. */
    public static final String LOCK_TIMEOUT_HINT = "jakarta.persistence.lock.timeout";
    public static final int NO_WAIT = 0;

    @Transactional
    public long createStock(String sku, int available) {
        StockItem item = new StockItem();
        item.sku = sku;
        item.available = available;
        item.persist();
        return item.id;
    }

    // ---------------------------------------------------------------- #28 hot row, read-modify-write

    /**
     * PITFALL #28: read-modify-write on a row without @Version and without a lock.
     * READ COMMITTED does not protect you: a concurrent decrement that commits between our read and our
     * write is silently overwritten (lost update, overselling).
     */
    @Transactional
    public void reserveUnlocked(String sku, int quantity, Runnable afterRead) {
        StockItem item = StockItem.bySku(sku);
        afterRead.run();
        reserve(item, quantity);
    }

    /**
     * Fix for #28: SELECT ... FOR UPDATE. Competing transactions queue on the row lock and each one reads
     * the value committed by the previous one. (An atomic "UPDATE ... SET available = available - ?
     * WHERE available >= ?" also works and needs no lock at all.)
     */
    @Transactional
    public void reserveLocked(String sku, int quantity) {
        StockItem item = StockItem.<StockItem>find("sku", sku).withLock(LockModeType.PESSIMISTIC_WRITE).firstResult();
        reserve(item, quantity);
    }

    // ---------------------------------------------------------------- #29 no transaction

    /**
     * PITFALL #29: a row lock lives exactly as long as the transaction. Panache reads work without
     * {@code @Transactional} in Quarkus, so it is easy to forget it here, and then the lock query fails
     * with TransactionRequiredException. (In Hibernate Reactive: use {@code @WithTransaction}.)
     */
    public StockItem lockWithoutTransaction(String sku) {
        return StockItem.<StockItem>find("sku", sku).withLock(LockModeType.PESSIMISTIC_WRITE).firstResult();
    }

    // ---------------------------------------------------------------- #30 lock after read

    /**
     * PITFALL #30: locking an entity that is ALREADY in the persistence context.
     * em.lock() issues "SELECT id ... FOR UPDATE" but does not reload the state: we hold the lock and still
     * compute with the value read before it. Without @Version nothing detects it.
     */
    @Transactional
    public void reserveLockingAfterRead(String sku, int quantity, Runnable afterRead) {
        StockItem item = StockItem.bySku(sku);
        afterRead.run();
        StockItem.getEntityManager().lock(item, LockModeType.PESSIMISTIC_WRITE);
        reserve(item, quantity);
    }

    /** Fix for #30: lock on the FIRST read, or refresh with the lock (SELECT all columns ... FOR UPDATE). */
    @Transactional
    public void reserveRefreshingWithLock(String sku, int quantity, Runnable afterRead) {
        StockItem item = StockItem.bySku(sku);
        afterRead.run();
        StockItem.getEntityManager().refresh(item, LockModeType.PESSIMISTIC_WRITE);
        reserve(item, quantity);
    }

    // ---------------------------------------------------------------- #31 waiting for a lock

    /** Holds the row lock until {@code whileLocked} returns: a slow transaction, e.g. a Kafka call under lock. */
    @Transactional
    public void holdLock(String sku, Runnable whileLocked) {
        StockItem.find("sku", sku).withLock(LockModeType.PESSIMISTIC_WRITE).firstResult();
        whileLocked.run();
    }

    /**
     * PITFALL #31: by default a lock request waits FOREVER (PostgreSQL lock_timeout = 0 = disabled).
     * One slow lock holder (a Kafka call under lock, a debugger, a stuck pod) makes every other request
     * queue up behind it, each one holding a pooled connection and a worker thread, until the pool is
     * exhausted.
     */
    @Transactional
    public void lockWithDefaults(String sku) {
        StockItem.find("sku", sku).withLock(LockModeType.PESSIMISTIC_WRITE).firstResult();
    }

    /**
     * Fix for #31: bound the wait with the JPA hint. PostgreSQL's FOR UPDATE has no "WAIT n" clause;
     * Hibernate 8 honours it there anyway (proven by the test); verify this on your own Hibernate version.
     */
    @Transactional
    public void lockWithTimeoutHint(String sku, int timeoutMillis) {
        StockItem.find("sku", sku)
                .withLock(LockModeType.PESSIMISTIC_WRITE)
                .withHint(LOCK_TIMEOUT_HINT, timeoutMillis)
                .firstResult();
    }

    /** Fail immediately instead of queueing: hint 0 becomes FOR UPDATE NOWAIT. */
    @Transactional
    public void lockNoWait(String sku) {
        StockItem.find("sku", sku)
                .withLock(LockModeType.PESSIMISTIC_WRITE)
                .withHint(LOCK_TIMEOUT_HINT, NO_WAIT)
                .firstResult();
    }

    /** Reliable bounded wait on PostgreSQL: SET LOCAL lock_timeout, valid until the end of this transaction. */
    @Transactional
    public void lockWithDatabaseLockTimeout(String sku, int timeoutMillis) {
        // Jakarta Persistence 4: the untyped Query.getSingleResult() is deprecated for removal, use a typed query.
        StockItem.getEntityManager()
                .createNativeQuery("select set_config('lock_timeout', :timeout, true)", String.class)
                .setParameter("timeout", timeoutMillis + "ms")
                .getSingleResult();
        StockItem.find("sku", sku).withLock(LockModeType.PESSIMISTIC_WRITE).firstResult();
    }

    // ---------------------------------------------------------------- #32 deadlock

    /**
     * PITFALL #32: two transfers in opposite directions lock the same two rows in opposite order:
     * T1 locks A then waits for B, T2 locks B then waits for A. PostgreSQL detects the cycle after
     * deadlock_timeout (1s by default) and kills one of them (SQLState 40P01).
     */
    @Transactional
    public void transferUnordered(String fromSku, String toSku, int quantity, Runnable afterFirstLock) {
        StockItem from = lockBySku(fromSku);
        afterFirstLock.run();
        StockItem to = lockBySku(toSku);
        move(from, to, quantity);
    }

    /** Fix for #32: always lock in the same global order (by id), in one statement. */
    @Transactional
    public void transferOrdered(String fromSku, String toSku, int quantity) {
        List<StockItem> locked = StockItem.<StockItem>find("sku in ?1 order by id", List.of(fromSku, toSku))
                .withLock(LockModeType.PESSIMISTIC_WRITE)
                .list();
        StockItem from = locked.stream().filter(i -> i.sku.equals(fromSku)).findFirst().orElseThrow();
        StockItem to = locked.stream().filter(i -> i.sku.equals(toSku)).findFirst().orElseThrow();
        move(from, to, quantity);
    }

    // ---------------------------------------------------------------- #33 phantoms

    /**
     * PITFALL #33: FOR UPDATE locks rows that EXIST. "Check that there is no shipment, then insert one"
     * locks nothing when there is none, so two transactions both see an empty result and both insert.
     */
    @Transactional
    public void shipOnceLockingChildren(long orderId, Runnable afterCheck) {
        List<Shipment> existing = Shipment.<Shipment>find("orderId", orderId)
                .withLock(LockModeType.PESSIMISTIC_WRITE)
                .list();
        createShipment(orderId, existing.isEmpty(), afterCheck);
    }

    /**
     * Fix for #33: lock a row that always exists, the parent order, as the mutex for "its shipments".
     * The second transaction waits, then sees the first one's shipment. The strongest guarantee is still a
     * unique constraint (or pg_advisory_xact_lock) in the database.
     */
    @Transactional
    public void shipOnceLockingParent(long orderId, Runnable afterCheck) {
        CustomerOrder.findById(orderId, LockModeType.PESSIMISTIC_WRITE);
        createShipment(orderId, Shipment.countForOrder(orderId) == 0, afterCheck);
    }

    // ---------------------------------------------------------------- #34 lock + outer join

    /**
     * PITFALL #34: lock + outer join fetch. PostgreSQL forbids FOR UPDATE on the nullable side of an outer join,
     * and Hibernate 8 refuses the query shape before it even reaches the database
     * (IllegalQueryOperationException: "Follow-on locking cannot acquire all requested locks").
     * It compiles, passes code review, and fails only at runtime against the real dialect.
     */
    @Transactional
    public CustomerOrder lockOrderWithLinesFetchJoin(long orderId) {
        return CustomerOrder.<CustomerOrder>find("from CustomerOrder o left join fetch o.lines where o.id = ?1", orderId)
                .withLock(LockModeType.PESSIMISTIC_WRITE)
                .firstResult();
    }

    /** Fix for #34: lock the root by id (FOR UPDATE on one table), then load the children separately. */
    @Transactional
    public int lockOrderThenLoadLines(long orderId) {
        CustomerOrder order = CustomerOrder.findById(orderId, LockModeType.PESSIMISTIC_WRITE);
        return order.getLines().size();
    }

    // ---------------------------------------------------------------- #35 isolation levels

    /**
     * PITFALL #35: raising the isolation level instead of locking. Under REPEATABLE READ PostgreSQL refuses
     * to update a row changed since our snapshot: "could not serialize access due to concurrent update",
     * SQLState 40001. It is NOT an OptimisticLockException, so 409 mappers and @Retry(retryOn = ...)
     * written for @Version conflicts don't catch it. The whole transaction has to be retried.
     */
    @Transactional
    public void reserveRepeatableRead(String sku, int quantity, Runnable afterRead) {
        EntityManager em = StockItem.getEntityManager();
        // Must be the first statement of the transaction. Quarkus has no per-@Transactional isolation level;
        // the global default is quarkus.datasource.jdbc.transaction-isolation-level.
        // Jakarta Persistence 4: statements are no longer queries (Query.executeUpdate() is deprecated for removal).
        em.createNativeStatement("set transaction isolation level repeatable read").execute();
        StockItem item = StockItem.bySku(sku);
        afterRead.run();
        reserve(item, quantity);
        em.flush();
    }

    // ---------------------------------------------------------------- helpers

    private static StockItem lockBySku(String sku) {
        return StockItem.<StockItem>find("sku", sku).withLock(LockModeType.PESSIMISTIC_WRITE).firstResult();
    }

    private static void reserve(StockItem item, int quantity) {
        if (item.available < quantity) {
            throw new IllegalStateException("Only " + item.available + " of " + item.sku + " left");
        }
        item.available -= quantity;
    }

    private static void move(StockItem from, StockItem to, int quantity) {
        reserve(from, quantity);
        to.available += quantity;
    }

    private static void createShipment(long orderId, boolean noShipmentYet, Runnable afterCheck) {
        if (!noShipmentYet) {
            throw new IllegalStateException("Order " + orderId + " is already shipped");
        }
        afterCheck.run();
        Shipment shipment = new Shipment();
        shipment.orderId = orderId;
        shipment.persist();
    }
}
