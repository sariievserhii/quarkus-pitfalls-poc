# Project context for Claude

Portfolio PoC of Serhii Sariiev (Senior Java developer, Spring Boot background, B2B contractor).
Goal: show recruiters and interviewers awareness of Quarkus/JPA/transaction/messaging/reactive pitfalls.
Each pitfall is numbered (#1–#22), commented in code as `PITFALL #n`, and proven by a test.
The README holds the full table; keep it in sync with code and tests.

- Quarkus 4.0.1, Java 21 (`maven.compiler.release`), local JDK is 26.
- Quarkus 4 specifics: Jackson 3 (`tools.jackson.*`), `quarkus-junit` (not junit5),
  SmallRye 5 test connector `smallrye-testing` (`TestingConnector`, artifact `smallrye-reactive-messaging-testing`),
  `io.quarkus.narayana.jta.runtime.TransactionConfiguration`.
- Tests use H2 + the testing connector, no Docker needed: `mvn test` (27 tests, all green).
- Dev mode needs Docker (Dev Services for PostgreSQL + Kafka).
- Panache: never use static method references like `CustomerOrder::count`; use lambdas.

Possible next steps: Flyway migrations, a GitHub Actions CI with a native build, OpenTelemetry tracing,
Testcontainers-based tests against PostgreSQL, a Spring Boot twin project for comparison.
