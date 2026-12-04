package dev.sariiev.pitfalls;

import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static io.restassured.RestAssured.get;

@QuarkusTest
class ThreadingPitfallsTest {

    @Test
    @DisplayName("#20 Blocking JDBC on the event loop is rejected")
    void blockingOnEventLoopFails() {
        get("/api/threading/orders/count/event-loop").then().statusCode(500);
    }

    @Test
    @DisplayName("#20 Fix: @Blocking moves the work to a worker thread")
    void blockingAnnotationWorks() {
        get("/api/threading/orders/count/worker").then().statusCode(200);
    }

    @Test
    @DisplayName("#20 Fix: @RunOnVirtualThread (Java 21+)")
    void virtualThreadWorks() {
        get("/api/threading/orders/count/virtual").then().statusCode(200);
    }
}
