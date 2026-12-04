package dev.sariiev.pitfalls.locking;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;

import java.util.List;

/**
 * Pessimistic-locking pitfalls #8 and #9. Proven in PessimisticLockingPitfallsTest against real PostgreSQL:
 * H2 implements row locks and deadlock detection differently, so it can't prove any of this.
 * <p>
 * {@code afterRead}/{@code afterFirstLock} hooks let the tests interleave a competing transaction
 * at a precise point.
 */
@ApplicationScoped
public class PessimisticLockingPitfalls {

    @Transactional
    public long createStock(String sku, int available) {
        StockItem item = new StockItem();
        item.sku = sku;
        item.available = available;
        item.persist();
        return item.id;
    }

    // ---------------------------------------------------------------- #8 hot row, read-modify-write

    /**
     * PITFALL #8: read-modify-write on a row without @Version and without a lock.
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
     * Fix for #8: SELECT ... FOR UPDATE. Competing transactions queue on the row lock and each one reads
     * the value committed by the previous one. (An atomic "UPDATE ... SET available = available - ?
     * WHERE available >= ?" also works and needs no lock at all.)
     */
    @Transactional
    public void reserveLocked(String sku, int quantity) {
        StockItem item = StockItem.<StockItem>find("sku", sku).withLock(LockModeType.PESSIMISTIC_WRITE).firstResult();
        reserve(item, quantity);
    }

    // ---------------------------------------------------------------- #9 deadlock

    /**
     * PITFALL #9: two transfers in opposite directions lock the same two rows in opposite order:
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

    /** Fix for #9: always lock in the same global order (by id), in one statement. */
    @Transactional
    public void transferOrdered(String fromSku, String toSku, int quantity) {
        List<StockItem> locked = StockItem.<StockItem>find("sku in ?1 order by id", List.of(fromSku, toSku))
                .withLock(LockModeType.PESSIMISTIC_WRITE)
                .list();
        StockItem from = locked.stream().filter(i -> i.sku.equals(fromSku)).findFirst().orElseThrow();
        StockItem to = locked.stream().filter(i -> i.sku.equals(toSku)).findFirst().orElseThrow();
        move(from, to, quantity);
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
}
