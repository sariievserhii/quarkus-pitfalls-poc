# Quarkus Pitfalls PoC

[![CI](https://github.com/sariievserhii/quarkus-pitfalls-poc/actions/workflows/ci.yml/badge.svg)](https://github.com/sariievserhii/quarkus-pitfalls-poc/actions/workflows/ci.yml)

A small **order service** in **Java 21 + Quarkus 4**. It shows 14 pitfalls I'd watch for when moving from
Spring Boot to Quarkus: transactions, JPA, locking, messaging and threading. Each one is marked `PITFALL #n`
in the code and has a test that shows the broken behaviour, then the fix.

Tests run against **real PostgreSQL** (Dev Services), not H2: row locks, deadlock detection and
`SKIP LOCKED` are exactly where an in-memory database gives a false green.

More pitfalls (lock timeouts, aggregate versioning, CDI, Mutiny, Lombok) are on the
[`extended`](https://github.com/sariievserhii/quarkus-pitfalls-poc/tree/extended) branch.

## Stack

Quarkus 4 (REST, Hibernate ORM with Panache, Narayana JTA), PostgreSQL 17, Kafka via SmallRye Reactive
Messaging, SmallRye Fault Tolerance, Lombok, SLF4J with JSON logs in prod. CI on GitHub Actions runs the tests
on JDK 21 and 25, then builds a native executable and runs the REST tests against it.

## Run it

```bash
mvn test                 # 24 tests, PostgreSQL started by Dev Services (needs Docker)
mvn quarkus:dev          # dev mode: PostgreSQL on localhost:55432, Kafka on localhost:59092
                         # Swagger UI: http://localhost:8080/q/swagger-ui, Dev UI: http://localhost:8080/q/dev-ui
```

```bash
curl -X POST localhost:8080/api/orders -H 'Content-Type: application/json' \
  -d '{"customer":"ACME","lines":[{"product":"Router","quantity":1,"unitPrice":89.90}]}'
curl -X PUT localhost:8080/api/orders/1/status -H 'Content-Type: application/json' \
  -d '{"status":"PAID","version":0}'        # repeat it -> 409 Conflict (stale version)
```

## The pitfalls

| # | Pitfall | Test |
|---|---|---|
| | **Transactions** | |
| 1 | **Self-invocation.** Spring skips `@Transactional` on `this.method()`; Quarkus ArC intercepts it | `TransactionPitfallsTest` |
| 2 | **Checked exceptions commit** by default. Fix: `rollbackOn` (Spring: `rollbackFor`) | `TransactionPitfallsTest` |
| 3 | **`REQUIRES_NEW`** survives the outer rollback, but takes a second pooled connection | `TransactionPitfallsTest` |
| | **JPA** | |
| 4 | **N+1 queries.** Quarkus batch-fetches lazy collections, but only a fetch join gives one query | `PersistencePitfallsTest` |
| 5 | **Returning entities from REST.** Fix: DTOs and Panache projections | `OrderResourceTest` |
| 6 | **Lost update.** `@Version` + the client's version in the request → 409 Conflict | `PersistencePitfallsTest`, `OrderResourceTest` |
| | **Locking** | |
| 7 | **`@Retry` + `@Transactional` on one method never retries.** The transaction wraps the retry, so the conflict at commit happens outside it. Fix: retry around the transactional call | `OptimisticLockingPitfallsTest` |
| 8 | **Read-modify-write on a hot row** without a lock loses updates under `READ COMMITTED`. Fix: `PESSIMISTIC_WRITE` | `PessimisticLockingPitfallsTest` |
| 9 | **Deadlock from opposite lock order.** PostgreSQL kills one transaction (`40P01`). Fix: lock rows in one global order | `PessimisticLockingPitfallsTest` |
| | **Messaging** | |
| 10 | **Dual write (DB + Kafka).** Fix: transactional outbox; side effects in an `AFTER_SUCCESS` observer | `OutboxAndMessagingTest` |
| 11 | **`@Scheduled` runs on every pod.** Fix: the relay claims rows with `FOR UPDATE SKIP LOCKED` | `OutboxAndMessagingTest` |
| 12 | **At-least-once delivery.** Fix: idempotent consumer (processed-message table) + dead-letter topic | `OutboxAndMessagingTest` |
| 13 | **No retry before the DLQ.** A lock timeout sends the message straight to the DLQ. Fix: `@Retry` on the consumer with a new transaction per attempt | `OutboxAndMessagingTest` |
| | **Threading** | |
| 14 | **Blocking on the event loop.** A `Uni` return type runs on the IO thread, and JDBC there fails. Fix: `@Blocking` / `@RunOnVirtualThread` | `ThreadingPitfallsTest` |

## What surprised me

- **Self-invocation works in Quarkus.** The Spring habit of moving a method into a second bean "so the proxy
  sees it" isn't needed here.
- **`@Retry` next to `@Transactional` does nothing for commit-time conflicts** (#7). The same trap applies to a
  Kafka consumer (#13).
- **CI found a native-only bug.** The 409 response body worked on the JVM and returned 500 in the native
  binary, because Quarkus doesn't register exception-mapper bodies for reflection (`common/ErrorResponse`).
- **Quarkus REST unwraps `RollbackException`**, so a conflict found at commit still reaches the 409 mapper.
  Plain Java callers get it wrapped.
- **Quarkus 4 moved to Jackson 3** (`tools.jackson.*`), and SmallRye 5 renamed the in-memory test connector to
  `smallrye-testing`.

## Spring Boot → Quarkus

| Spring Boot | Quarkus |
|---|---|
| `@RestController`, `@GetMapping` | `@Path`, `@GET` |
| Spring Data JPA | Hibernate ORM with Panache |
| `@Transactional(rollbackFor=…)` | `@Transactional(rollbackOn=…)` |
| `@TransactionalEventListener(AFTER_COMMIT)` | `@Observes(during = TransactionPhase.AFTER_SUCCESS)` |
| Spring Retry `@Retryable` | SmallRye Fault Tolerance `@Retry` |
| `@KafkaListener` | `@Incoming` |
| `@SpringBootTest` + Testcontainers setup | `@QuarkusTest` + Dev Services |
