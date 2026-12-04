# Project context for Claude

Portfolio PoC of Serhii Sariiev (Senior Java developer, Spring Boot background, B2B contractor).
Goal: show recruiters and interviewers awareness of Quarkus/JPA/transaction/messaging/reactive pitfalls.
Each pitfall is numbered (#1–#38; #23–#35 are locking in `locking/`, #36 Lombok, #37 entity encapsulation,
#38 consumer retry before DLQ), commented in code as `PITFALL #n`, and proven by a test.
The README holds the full table; keep it in sync with code and tests.

- Quarkus 4.0.1, Java 21 (`maven.compiler.release`), local JDK is 26.
- Quarkus 4 specifics: Jackson 3 (`tools.jackson.*`), `quarkus-junit` (not junit5),
  SmallRye 5 test connector `smallrye-testing` (`TestingConnector`, artifact `smallrye-reactive-messaging-testing`),
  `io.quarkus.narayana.jta.runtime.TransactionConfiguration`.
- Hibernate ORM 8.0 (CR) comes with Quarkus 4.0.1; check exception types empirically, they differ from older docs.
- Tests run on real PostgreSQL 17 via Dev Services (needs Docker; H2 was removed on purpose) + the testing
  connector for Kafka: `mvn test` (59 tests, all green).
- Dev mode needs Docker (Dev Services for PostgreSQL + Kafka).
- Panache: never use static method references like `CustomerOrder::count`; use lambdas.
- Logging: SLF4J via Lombok `@Slf4j` (field `LOG`, `{}` placeholders). Plain console in dev/test, JSON in prod
  (`quarkus-logging-json`). Log ids/statuses/amounts, never customer data; log "created" facts after commit
  (OrderNotifier). Mappers log 409s at WARN without stack trace and never return exception messages to clients.
- Lombok: `@Slf4j` and `@RequiredArgsConstructor` on beans; `@Getter` on entities with
  private fields is fine. `@Data`/`@EqualsAndHashCode` fail the build via `lombok.config`. A CDI qualifier on a
  constructor-injected field must be listed in `lombok.copyableAnnotations`. Run `mvn clean` after editing `lombok.config`.
- Entities (#37): plain data may be a public Panache field; state with invariants (`CustomerOrder.total/lines/version`,
  all `OrderLine` fields) is private with getters and changed only via behaviour methods (`addLine`, `ship`).
  Enhancement-dependent behaviour (field rewrite) is only visible in `@QuarkusTest`, not plain JUnit tests.
- Jakarta Persistence 4: use `createNativeStatement(..).execute()` / typed `createNativeQuery(sql, Type.class)`;
  untyped `Query.executeUpdate()`/`getSingleResult()` are deprecated for removal.
- IntelliJ inspections can't run headless while the IDE is open; use Qodana in Docker
  (`jetbrains/qodana-jvm-community`, profile `qodana.recommended`) on a copy of the project.
- Locking tests: a nested `QuarkusTransaction.requiringNew()` plays the "concurrent user" only while the outer
  transaction holds no row lock; otherwise use threads + latches (else the test thread waits for itself).

- CI: `.github/workflows/ci.yml`: JVM tests + `OrderResourceIT` on JDK 21/25, then a native container build
  running `OrderResourceIT` against the binary. `@QuarkusIntegrationTest` also gets Dev Services PostgreSQL
  (Quarkus overrides the `%prod` JDBC URL), so no extra profile is needed.

Possible next steps: Flyway migrations, OpenTelemetry tracing, a Spring Boot twin project for comparison.
