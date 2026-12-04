# Project context for Claude

Portfolio PoC of Serhii Sariiev (Senior Java developer, Spring Boot background, B2B contractor).
Goal: show recruiters and interviewers awareness of Quarkus/JPA/transaction/messaging/reactive pitfalls.
Each pitfall is numbered (#1–#35; #23–#35 are optimistic/pessimistic locking in `locking/`), commented in code as `PITFALL #n`, and proven by a test.
The README holds the full table; keep it in sync with code and tests.

- Quarkus 4.0.1, Java 21 (`maven.compiler.release`), local JDK is 26.
- Quarkus 4 specifics: Jackson 3 (`tools.jackson.*`), `quarkus-junit` (not junit5),
  SmallRye 5 test connector `smallrye-testing` (`TestingConnector`, artifact `smallrye-reactive-messaging-testing`),
  `io.quarkus.narayana.jta.runtime.TransactionConfiguration`.
- Hibernate ORM 8.0 (CR) comes with Quarkus 4.0.1; check exception types empirically, they differ from older docs.
- Tests run on real PostgreSQL 17 via Dev Services (needs Docker; H2 was removed on purpose) + the testing
  connector for Kafka: `mvn test` (55 tests, all green).
- Dev mode needs Docker (Dev Services for PostgreSQL + Kafka).
- Panache: never use static method references like `CustomerOrder::count`; use lambdas.
- Locking tests: a nested `QuarkusTransaction.requiringNew()` plays the "concurrent user" only while the outer
  transaction holds no row lock; otherwise use threads + latches (else the test thread waits for itself).

Possible next steps: Flyway migrations, a GitHub Actions CI with a native build, OpenTelemetry tracing,
a Spring Boot twin project for comparison.
