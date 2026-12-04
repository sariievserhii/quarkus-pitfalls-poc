# Quarkus Pitfalls PoC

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
| Persistence | Hibernate ORM with Panache, Narayana JTA, PostgreSQL (H2 in tests) |
| Messaging | SmallRye Reactive Messaging + Kafka, transactional outbox, idempotent consumer, DLQ |
| Other | Scheduler, Context Propagation, SmallRye Health |
| Tests | JUnit, `@QuarkusTest`, REST Assured, SmallRye testing connector, Awaitility, `@QuarkusIntegrationTest` |

## Run it

```bash
mvn test                 # 27 tests, no Docker needed (H2 + in-memory messaging)
mvn quarkus:dev          # dev mode, Dev Services start PostgreSQL + Kafka in Docker
                         # Swagger UI: http://localhost:8080/q/swagger-ui
mvn verify -Pnative      # native executable + the same REST tests against it (needs Docker/GraalVM)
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
| 16 | **`@ApplicationScoped` is lazy.** Warm-up must observe `StartupEvent` | `cdi/ReferenceDataCache` | `CdiAndAsyncPitfallsTest` |
| 16b | **No `@Async`.** `CompletableFuture` loses the request context; `ManagedExecutor` propagates it | `async/AsyncPitfalls` | `CdiAndAsyncPitfallsTest` |
| 17 | **`@Scheduled` runs on every pod.** `SKIP` is per instance; `FOR UPDATE SKIP LOCKED` shares work across pods | `outbox/OutboxRelay` | `OutboxAndMessagingTest` |
| 18 | **Build-time config** (`db-kind` etc.) can't be changed at runtime. `@ConfigMapping` owns its whole prefix | `application.properties`, `outbox/OutboxConfig` | – |
| 19 | **Native image.** Reflection for manually serialized types (`@RegisterForReflection`); the same tests run against the native binary | `order/OrderDtos`, `OrderResourceIT` | `mvn verify -Pnative` |
| 20 | **Blocking on the event loop.** A `Uni` return type means the IO thread → `BlockingOperationNotAllowedException`. Fix: `@Blocking` / `@RunOnVirtualThread` | `reactive/ThreadingPitfallsResource`, `messaging/PaymentRequestConsumer` | `ThreadingPitfallsTest` |
| 21 | **Mutiny is lazy and re-executes per subscriber.** Fix: `memoize()` | `reactive/ExchangeRateClient` | `MutinyLazinessTest` |
| 22 | **At-least-once delivery.** An idempotent consumer (message-id table) + **DLQ**, because the default `failure-strategy=fail` stops the channel | `messaging/*`, `application.properties` | `OutboxAndMessagingTest` |

## What surprised me while building it

- **Rollback-only is silent in Quarkus.** Spring throws `UnexpectedRollbackException`. Quarkus returns normally
  and rolls back, so nothing in the caller's code tells you the data is gone (test #5).
- **`CustomerOrder::count` compiles, then fails at runtime.** Panache only enhances direct static calls.
- **Awaitility runs assertions on another thread**, which has no CDI request context, so database reads there need
  `QuarkusTransaction.requiringNew()`.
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
| Reactor `Mono` / `Flux` | Mutiny `Uni` / `Multi` |
| `@KafkaListener` | `@Incoming` |
| `@SpringBootTest` | `@QuarkusTest` |
| Testcontainers setup | Dev Services (automatic) |
