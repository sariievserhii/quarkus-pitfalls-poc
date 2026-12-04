package dev.sariiev.pitfalls.common;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * PITFALL #19 (native image), found by CI: Quarkus registers types returned by resource methods for reflection,
 * but NOT the body of a {@code RestResponse<T>} built in a {@code @ServerExceptionMapper}. On the JVM the 409
 * works; in the native binary Jackson fails with "Record components not available" and the client gets a 500.
 */
@RegisterForReflection
public record ErrorResponse(String code, String message) {
}
