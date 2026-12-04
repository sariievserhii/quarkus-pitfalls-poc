# Quarkus Pitfalls PoC

[![CI](https://github.com/sariievserhii/quarkus-pitfalls-poc/actions/workflows/ci.yml/badge.svg)](https://github.com/sariievserhii/quarkus-pitfalls-poc/actions/workflows/ci.yml)

A small **order service** in **Java 21 + Quarkus 4**. Every common Quarkus, JPA, transaction, messaging and
reactive pitfall is written down **in the code and proven by a test**:
the broken behaviour is shown, then the fix.

I'm a Senior Java developer with a Spring Boot background. This project shows that I know where the two
frameworks behave differently, and where the same traps exist in both.

## Stack

| Area | Technology |
|---|---|
| Runtime | Java 21, Quarkus 4.0, GraalVM native-ready |
| REST | Quarkus REST (RESTEasy Reactive) + Jackson 3, Hibernate Validator, OpenAPI |
| Persistence | Hibernate ORM 8 with Panache, Narayana JTA, PostgreSQL 17 (also in tests) |
| Messaging | SmallRye Reactive Messaging + Kafka, transactional outbox, idempotent consumer, DLQ |
| Logging | SLF4J (Lombok `@Slf4j`) on JBoss LogManager; JSON logs in prod (`quarkus-logging-json`), plain text in dev/tests; no customer data in logs, no exception messages in API responses |
| Other | Scheduler, Context Propagation, SmallRye Health, SmallRye Fault Tolerance, Lombok (loggers, injection constructors, entity getters) |
| CI | GitHub Actions: JVM tests on JDK 21 + 25, then a native executable (Mandrel container build) with the REST tests run against it |
| Tests | JUnit, `@QuarkusTest` + Dev Services PostgreSQL (Testcontainers), REST Assured, SmallRye testing connector, Awaitility, `@QuarkusIntegrationTest` |

Tests run against **real PostgreSQL**, not H2: row locks, `NOWAIT`/`SKIP LOCKED`, `lock_timeout`, deadlock
detection and isolation levels are exactly where an in-memory database would give a false green.

## Run it

```bash
mvn test                 # 58 tests against PostgreSQL started by Dev Services (needs Docker), in-memory messaging
mvn quarkus:dev          # dev mode, Dev Services start PostgreSQL + Kafka in Docker
                         # Swagger UI: http://localhost:8080/q/swagger-ui
mvn verify -DskipITs=false   # + the REST tests against the packaged jar (@QuarkusIntegrationTest)
mvn verify -Pnative -Dquarkus.native.container-build=true
                         # native executable built in Docker + the same REST tests against it
```

```bash
curl -X POST localhost:8080/api/orders -H 'Content-Type: application/json' \
  -d '{"customer":"ACME","lines":[{"product":"Router","quantity":1,"unitPrice":89.90}]}'
curl -X PUT localhost:8080/api/orders/1/status -H 'Content-Type: application/json' \
  -d '{"status":"PAID","version":0}'        # repeat it -> 409 Conflict (stale version)
```

## The pitfalls

| # | Pitfall | Where | Proven by |
|---|---|---|---|
| 1 | **Self-invocation.** Spring skips `@Transactional` on `this.method()`. Quarkus ArC **does** intercept it | `tx/TransactionPitfalls` | `TransactionPitfallsTest` |
| 2 | **Private methods** are never intercepted (both frameworks) | docs | – |
| 3 | **Checked exceptions commit** by default. Fix: `rollbackOn` (Spring: `rollbackFor`) | `tx/TransactionPitfalls` | `TransactionPitfallsTest` |
| 4 | **Swallowed exception** means commit | `tx/TransactionPitfalls` | `TransactionPitfallsTest` |
| 5 | **Rollback-only.** An inner `REQUIRED` bean fails, the caller catches the exception, and the data is **silently rolled back** (Spring throws `UnexpectedRollbackException`) | `tx/TransactionPitfalls`, `tx/FraudCheck` | `TransactionPitfallsTest` |
| 6 | **`REQUIRES_NEW`** survives the outer rollback but takes a 2nd pooled connection | `tx/AuditService` | `TransactionPitfallsTest` |
| 7 | **Transaction timeout** (default 60 s): the reaper rolls back long work | `tx/TransactionPitfalls` | `TransactionPitfallsTest` |
| 8 | **Dual write (DB + Kafka).** Fix: transactional **outbox** + `@Observes(during = AFTER_SUCCESS)` | `order/OrderService`, `outbox/*`, `order/OrderNotifier` | `OutboxAndMessagingTest` |
| 9 | **Panache writes need `@Transactional`** (`TransactionRequiredException`) | `tx/TransactionPitfalls` | `TransactionPitfallsTest` |
| 9b | **N+1 queries.** Quarkus batch-fetches by default (`batch-size=16`), but only a fetch join gives one query | `order/OrderService` | `PersistencePitfallsTest` |
| 10 | **Returning entities from REST.** Fix: DTOs and Panache **projections** | `order/OrderDtos` | `OrderResourceTest` |
| 11 | **Panache static method references.** `CustomerOrder::count` bypasses enhancement, use `() -> CustomerOrder.count()` | `reactive/ThreadingPitfallsResource` | `ThreadingPitfallsTest` |
| 12 | **`IDENTITY` ids disable JDBC batching.** Panache uses sequences + `statement-batch-size` | `application.properties` | – |
| 13 | **Entity `equals`/`hashCode`.** Id-based, constant hashCode, no Lombok `@Data` | `order/CustomerOrder` | `EntityEqualityTest` |
| 14 | **Lost update.** `@Version` optimistic locking → 409 Conflict | `order/CustomerOrder`, `common/ExceptionMappers` | `PersistencePitfallsTest`, `OrderResourceTest` |
| 15 | **Unused beans are removed at build time.** Fix: `@Unremovable` | `cdi/*FeeCalculator` | `CdiAndAsyncPitfallsTest` |
| 16 | **`@ApplicationScoped` is lazy.** A `@PostConstruct` warm-up runs on first use, not at startup. Fix: observe `StartupEvent` | `cdi/ReferenceDataCache`, `cdi/LazyReferenceDataCache` | `CdiAndAsyncPitfallsTest` |
| 16b | **No `@Async`.** `CompletableFuture` loses the request context; `ManagedExecutor` propagates it | `async/AsyncPitfalls` | `CdiAndAsyncPitfallsTest` |
| 17 | **`@Scheduled` runs on every pod.** `SKIP` is per instance; `FOR UPDATE SKIP LOCKED` shares work across pods (proven with a second "pod" holding a row lock) | `outbox/OutboxRelay` | `OutboxAndMessagingTest` |
| 18 | **Build-time config** (`db-kind` etc.) can't be changed at runtime. `@ConfigMapping` owns its whole prefix | `application.properties`, `outbox/OutboxConfig` | – |
| 19 | **Native image.** Reflection for manually serialized types and for exception-mapper bodies (`@RegisterForReflection`); the same tests run against the native binary | `order/OrderDtos`, `common/ErrorResponse`, `OrderResourceIT` | `mvn verify -Pnative` |
| 20 | **Blocking on the event loop.** A `Uni` return type means the IO thread → `BlockingOperationNotAllowedException`. Fix: `@Blocking` / `@RunOnVirtualThread` | `reactive/ThreadingPitfallsResource`, `messaging/PaymentRequestConsumer` | `ThreadingPitfallsTest` |
| 21 | **Mutiny is lazy and re-executes per subscriber.** Fix: `memoize()` | `reactive/ExchangeRateClient` | `MutinyLazinessTest` |
| 22 | **At-least-once delivery.** An idempotent consumer (message-id table) + **DLQ**, because the default `failure-strategy=fail` stops the channel | `messaging/*`, `application.properties` | `OutboxAndMessagingTest` |

### Locking (optimistic and pessimistic), proven on PostgreSQL

| # | Pitfall | Where | Proven by |
|---|---|---|---|
| 23 | **`@Retry` + `@Transactional` on one method never retries the transaction.** `@Transactional` (priority `PLATFORM_BEFORE+200`) wraps Fault Tolerance (`PLATFORM_AFTER+10`), and the conflict surfaces at commit, outside the retry. Fix: retry *around* the transactional call | `locking/OptimisticLockingPitfalls` | `OptimisticLockingPitfallsTest` |
| 24 | **Conflict detected at commit.** Java callers get `ArcUndeclaredThrowableException → RollbackException → OptimisticLockException` (so `catch`/`retryOn` miss it), and a response built before commit carries the old version. Fix: `flush()`. (Quarkus REST unwraps both wrappers, so HTTP still gets 409) | `locking/OptimisticLockingPitfalls`, `locking/LockingPitfallsResource` | `OptimisticLockingPitfallsTest` |
| 25 | **Bulk JPQL/Panache `update` bypasses `@Version`.** A stale client overwrites it afterwards. Fix: `version = version + 1 … where version = ?` | `locking/OptimisticLockingPitfalls` | `OptimisticLockingPitfallsTest` |
| 26 | **Changing a child doesn't bump the root's `@Version`.** "Ship a line" and "cancel the order" both commit. Fix: `OPTIMISTIC_FORCE_INCREMENT` on the aggregate root | `locking/OptimisticLockingPitfalls` | `OptimisticLockingPitfallsTest` |
| 27 | **Decisions based on a row you only read.** Fix: `LockModeType.OPTIMISTIC`. Its failure is Hibernate's `OptimisticEntityLockException`, *not* the JPA `OptimisticLockException`: without its own mapper → 500 | `locking/OptimisticLockingPitfalls`, `common/ExceptionMappers` | `OptimisticLockingPitfallsTest` |
| 28 | **Read-modify-write on a hot row without `@Version` or a lock** loses updates under `READ COMMITTED`. Fix: `PESSIMISTIC_WRITE` (20 concurrent buyers, no overselling) | `locking/PessimisticLockingPitfalls` | `PessimisticLockingPitfallsTest` |
| 29 | **A row lock needs a transaction.** Panache reads work without one, lock queries throw `TransactionRequiredException` | `locking/PessimisticLockingPitfalls` | `PessimisticLockingPitfallsTest` |
| 30 | **`em.lock()` on an already loaded entity** locks the row but keeps the stale state. Fix: lock on first read or `refresh(entity, PESSIMISTIC_WRITE)` | `locking/PessimisticLockingPitfalls` | `PessimisticLockingPitfallsTest` |
| 31 | **Lock waits are unbounded by default**: one slow lock holder ties up a connection and a thread per waiter. Fix: `NOWAIT`, the `jakarta.persistence.lock.timeout` hint (honoured on PostgreSQL by Hibernate 8) or `SET LOCAL lock_timeout` | `locking/PessimisticLockingPitfalls` | `PessimisticLockingPitfallsTest` |
| 32 | **Deadlock from opposite lock order.** PostgreSQL kills one transaction (`40P01`). Fix: lock in a global order, in one statement | `locking/PessimisticLockingPitfalls` | `PessimisticLockingPitfallsTest` |
| 33 | **`FOR UPDATE` doesn't stop inserts.** "No shipment yet? Insert one" twice → two shipments. Fix: lock the parent row (or a unique constraint / advisory lock) | `locking/PessimisticLockingPitfalls` | `PessimisticLockingPitfallsTest` |
| 34 | **`PESSIMISTIC_WRITE` + `left join fetch`** compiles, then Hibernate rejects it at runtime (`IllegalQueryOperationException`). Fix: lock the root by id, load children separately | `locking/PessimisticLockingPitfalls` | `PessimisticLockingPitfallsTest` |
| 35 | **`REPEATABLE READ` instead of locks** fails with SQLState `40001`, reported as `PessimisticLockException`, not as an optimistic conflict: `@Version` mappers/retries don't catch it | `locking/PessimisticLockingPitfalls` | `PessimisticLockingPitfallsTest` |

### Lombok and entity encapsulation

| # | Pitfall | Where | Proven by |
|---|---|---|---|
| 36 | **`@RequiredArgsConstructor` drops CDI qualifiers.** `@Channel("order-events")` on the field never reaches the constructor parameter → `Unsatisfied dependency … qualifiers [@Default]` at build time. Fix: `lombok.copyableAnnotations` (and `mvn clean` after changing `lombok.config`: Maven doesn't recompile for it) | `lombok.config`, `outbox/OutboxRelay` | build fails without the config line |
| 37 | **Panache public fields vs encapsulation.** Quarkus rewrites `order.status = x` into `setStatus(x)` and makes the field `protected` at runtime, so a custom setter guards every assignment (only `setAccessible(true)` skips it). But a public field can't say "not settable": invariant state (`total`, `lines`, `version`, line quantities) is private with getters and changed only via `addLine()`/`ship()` | `order/CustomerOrder`, `order/OrderLine` | `EntityEncapsulationTest` |
| 13b | **`@Data` / `@EqualsAndHashCode` on entities** is banned by `lombok.config` (`flagUsage = error`), so #13 is enforced by the compiler, not by code review | `lombok.config` | compiler |

Also: since JDK 23, javac no longer runs annotation processors found on the classpath, so Lombok needs
`annotationProcessorPaths` in the compiler plugin (`pom.xml`).

### Messaging retries

| # | Pitfall | Where | Proven by |
|---|---|---|---|
| 38 | **No retry before the DLQ.** `failure-strategy=dead-letter-queue` sends a message to the DLQ on the first failure, also for transient ones (lock timeout, deadlock, transaction timeout). `@Retry` next to `@Transactional` wouldn't help (#23: the commit runs outside the retry). Fix: `@Retry(maxRetries = 3, delay = 1000, abortOn = IllegalArgumentException.class)` on the `@Incoming` method, the transaction opened inside it (`QuarkusTransaction.requiringNew()`), a `lock_timeout` so a locked row fails fast (#31), and the "paid" log written after commit. For longer outages, SmallRye's `failure-strategy=delayed-retry-topic` retries via extra topics without blocking the partition | `messaging/PaymentRequestConsumer` | `OutboxAndMessagingTest` |

**When to use which:** optimistic (`@Version`) when conflicts are rare and edits span user think time
(the version travels through the DTO); pessimistic for hot rows (stock, balances, counters) and work queues
(`SKIP LOCKED`). Never hold a pessimistic lock across a user interaction.

## What surprised me while building it

- **Rollback-only is silent in Quarkus.** Spring throws `UnexpectedRollbackException`. Quarkus returns normally
  and rolls back, so nothing in the caller's code tells you the data is gone (test #5).
- **`CustomerOrder::count` compiles, then fails at runtime.** Panache only enhances direct static calls.
- **Awaitility runs assertions on another thread**, which has no CDI request context, so database reads there need
  `QuarkusTransaction.requiringNew()`.
- **Three different exception types for "someone else changed it":** `OptimisticLockException` (`@Version`),
  Hibernate's `OptimisticEntityLockException` (`LockModeType.OPTIMISTIC`) and `PessimisticLockException`
  (`REPEATABLE READ` serialization failure, lock timeouts). A single 409 mapper or `retryOn` covers only one of them.
- **Hibernate 8 honours the millisecond lock-timeout hint on PostgreSQL**, which has no `FOR UPDATE WAIT n`.
  Plenty of older answers online claim it is ignored there, so this is worth checking on your own version.
- **Quarkus REST unwraps `RollbackException`**, so a conflict found at commit still reaches the 409 mapper.
  Plain Java callers are not that lucky.
- **Quarkus 4 moved to Jackson 3** (`tools.jackson.*`, unchecked exceptions), and SmallRye 5 renamed the in-memory
  test connector to `smallrye-testing`.

## Spring Boot → Quarkus cheat sheet

| Spring Boot | Quarkus |
|---|---|
| `@RestController`, `@GetMapping` | `@Path`, `@GET` |
| `@Service`, `@Autowired` | `@ApplicationScoped`, constructor injection / `@Inject` |
| `@ConfigurationProperties` | `@ConfigMapping` |
| Spring Data JPA | Hibernate ORM with Panache |
| `@Transactional(rollbackFor=…)` | `@Transactional(rollbackOn=…)` |
| `@TransactionalEventListener(AFTER_COMMIT)` | `@Observes(during = TransactionPhase.AFTER_SUCCESS)` |
| `@Async` | `ManagedExecutor` |
| Logback + SLF4J, `logging.structured.format.console=ecs` | JBoss LogManager + SLF4J, `quarkus-logging-json` (`log-format=ecs` available) |
| Spring Retry `@Retryable` | SmallRye Fault Tolerance `@Retry` (mind the interceptor order, #23) |
| Spring Data `@Lock(PESSIMISTIC_WRITE)` | Panache `.withLock(LockModeType.PESSIMISTIC_WRITE)` / `findById(id, lockMode)` |
| Reactor `Mono` / `Flux` | Mutiny `Uni` / `Multi` |
| `@KafkaListener` | `@Incoming` |
| `@SpringBootTest` | `@QuarkusTest` |
| Testcontainers setup | Dev Services (automatic) |
