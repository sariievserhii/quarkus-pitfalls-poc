package dev.sariiev.pitfalls.common;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * Native image: Quarkus registers types returned by resource methods for reflection, but NOT the body of a
 * {@code RestResponse<T>} built in a {@code @ServerExceptionMapper}. On the JVM the 409 works; in the native
 * binary Jackson failed with "Record components not available" and the client got a 500 (found by CI).
 */
@RegisterForReflection
public record ErrorResponse(String code, String message) {
}
