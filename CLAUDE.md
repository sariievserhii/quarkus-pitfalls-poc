# Project context for Claude

Portfolio PoC of Serhii Sariiev (Senior Java developer, Spring Boot background, B2B contractor).
Goal: show recruiters and interviewers awareness of Quarkus/JPA/transaction/messaging/reactive pitfalls.
`main` is deliberately small: 14 pitfalls (#1–#14), each one the owner can explain. Each is commented in code as
`PITFALL #n` and proven by a test; the README holds the table, keep it in sync with code and tests.
The `extended` branch keeps the earlier, larger set (38 pitfalls, own numbering). Don't add pitfalls to `main`
unless asked.

- Quarkus 4.0.1, Java 21 (`maven.compiler.release`), local JDK is 26.
- Quarkus 4 specifics: Jackson 3 (`tools.jackson.*`), `quarkus-junit` (not junit5),
  SmallRye 5 test connector `smallrye-testing` (`TestingConnector`, artifact `smallrye-reactive-messaging-testing`).
- Hibernate ORM 8.0 (CR) comes with Quarkus 4.0.1; check exception types empirically, they differ from older docs.
- Tests run on real PostgreSQL 17 via Dev Services (needs Docker; H2 was removed on purpose) + the testing
  connector for Kafka: `mvn test` (24 tests, all green).
- Dev mode needs Docker (Dev Services for PostgreSQL + Kafka), fixed host ports 55432 / 59092.
- Panache: never use static method references like `CustomerOrder::count`; use lambdas.
- Logging: SLF4J via Lombok `@Slf4j` (field `LOG`, `{}` placeholders). Plain console in dev/test, JSON in prod
  (`quarkus-logging-json`). Log ids/statuses/amounts, never customer data; log facts after commit.
  The 409 mapper logs at WARN without stack trace and never returns exception messages to clients.
- Lombok: `@Slf4j` and `@RequiredArgsConstructor` on beans; `@Getter` on entities with private fields is fine.
  `@Data`/`@EqualsAndHashCode` fail the build via `lombok.config`. A CDI qualifier on a constructor-injected field
  must be listed in `lombok.copyableAnnotations`. Run `mvn clean` after editing `lombok.config`.
- Jakarta Persistence 4: use `createNativeStatement(..).execute()` / typed `createNativeQuery(sql, Type.class)`;
  untyped `Query.executeUpdate()`/`getSingleResult()` are deprecated for removal.
- Locking tests: a nested `QuarkusTransaction.requiringNew()` plays the "concurrent user" only while the outer
  transaction holds no row lock; otherwise use threads + latches (else the test thread waits for itself).
- CI: `.github/workflows/ci.yml`: JVM tests + `OrderResourceIT` on JDK 21/25, then a native container build
  running `OrderResourceIT` against the binary. `@QuarkusIntegrationTest` also gets Dev Services PostgreSQL.
- IntelliJ inspections can't run headless while the IDE is open; use Qodana in Docker on a copy of the project.
