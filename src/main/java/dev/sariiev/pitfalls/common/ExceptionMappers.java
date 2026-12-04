package dev.sariiev.pitfalls.common;

import jakarta.persistence.OptimisticLockException;
import jakarta.ws.rs.core.Response;
import lombok.extern.slf4j.Slf4j;
import org.jboss.resteasy.reactive.RestResponse;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

/**
 * PITFALL #6: a stale version becomes 409 Conflict instead of a 500.
 * Quarkus REST unwraps ArcUndeclaredThrowableException and jakarta.transaction.RollbackException before
 * choosing a mapper, so this also catches conflicts that are only detected at commit.
 * <p>
 * Logging: expected, client-caused outcomes are WARN without a stack trace (a stack trace per 409 floods the
 * logs and hides real errors). Unexpected exceptions are not mapped here: Quarkus logs them at ERROR with a
 * stack trace and returns 500 with the same error id, so a support ticket can be matched to the log line.
 */
@Slf4j
public class ExceptionMappers {

    private static final String MODIFIED = "The resource was modified by someone else. Reload it and retry.";

    /**
     * Details go to the log, a neutral message to the client: Hibernate's exception messages contain the SQL
     * statement ("update customer_order set customer=?, ..."), which would expose the schema in the API.
     */
    @ServerExceptionMapper
    public RestResponse<ErrorResponse> optimisticLock(OptimisticLockException e) {
        LOG.warn("409 CONFLICT: {}", e.getMessage());
        return RestResponse.status(Response.Status.CONFLICT, new ErrorResponse("CONFLICT", MODIFIED));
    }
}
