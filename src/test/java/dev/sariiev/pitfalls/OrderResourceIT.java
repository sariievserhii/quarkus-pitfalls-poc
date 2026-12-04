package dev.sariiev.pitfalls;

import io.quarkus.test.junit.QuarkusIntegrationTest;

/**
 * Native images can break code that works on the JVM (reflection, resources, static init).
 * `mvn verify -Pnative` runs the same REST tests against the native executable.
 */
@QuarkusIntegrationTest
class OrderResourceIT extends OrderResourceTest {
}
