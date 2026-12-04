package dev.sariiev.pitfalls;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;

/** Black-box REST tests. No @Inject here, so the same tests run against the packaged/native app (OrderResourceIT). */
@QuarkusTest
class OrderResourceTest {

    private static final String ORDER = """
            {"customer": "Telenor", "lines": [
              {"product": "SIM card", "quantity": 2, "unitPrice": 5.00},
              {"product": "Router",   "quantity": 1, "unitPrice": 89.90}
            ]}""";

    @Test
    @DisplayName("Create an order and read it back with its lines")
    void createAndGet() {
        int id = given().contentType(ContentType.JSON).body(ORDER)
                .when().post("/api/orders")
                .then().statusCode(201)
                .body("id", notNullValue())
                .body("status", equalTo("NEW"))
                .body("total", equalTo(99.9f))
                .extract().path("id");

        given().when().get("/api/orders/{id}", id)
                .then().statusCode(200)
                .body("lines", hasSize(2));
    }

    @Test
    @DisplayName("Validation errors return 400")
    void invalidOrderIsRejected() {
        given().contentType(ContentType.JSON).body("""
                        {"customer": "", "lines": []}""")
                .when().post("/api/orders")
                .then().statusCode(400);
    }

    @Test
    @DisplayName("#14 A stale version returns 409 Conflict instead of overwriting")
    void staleVersionReturnsConflict() {
        int id = given().contentType(ContentType.JSON).body(ORDER)
                .post("/api/orders").then().statusCode(201).extract().path("id");

        given().contentType(ContentType.JSON).body("""
                        {"status": "PAID", "version": 0}""")
                .put("/api/orders/{id}/status", id)
                .then().statusCode(200).body("version", equalTo(1));

        given().contentType(ContentType.JSON).body("""
                        {"status": "CANCELLED", "version": 0}""")
                .put("/api/orders/{id}/status", id)
                .then().statusCode(409).body("code", equalTo("CONFLICT"));
    }

    @Test
    @DisplayName("Unknown order returns 404")
    void unknownOrderReturns404() {
        given().get("/api/orders/{id}", 999_999).then().statusCode(404);
    }
}
