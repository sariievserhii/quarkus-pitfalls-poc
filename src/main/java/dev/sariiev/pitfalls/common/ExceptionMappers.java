package dev.sariiev.pitfalls.common;

import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.PessimisticLockException;
import jakarta.ws.rs.core.Response;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.dialect.lock.spi.LockingStrategyException;
import org.jboss.resteasy.reactive.RestResponse;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

/**
 * Quarkus REST unwraps ArcUndeclaredThrowableException and jakarta.transaction.RollbackException before
 * choosing a mapper, so these also catch conflicts that are only detected at commit (PITFALL #24).
 * <p>
 * Logging: expected, client-caused outcomes are WARN without a stack trace (a stack trace per 409 floods the
 * logs and hides real errors). Unexpected exceptions are not mapped here: Quarkus logs them at ERROR with a
 * stack trace and returns 500 with the same error id, so a support ticket can be matched to the log line.
 */
@Slf4j
public class ExceptionMappers {

    private static final String MODIFIED = "The resource was modified by someone else. Reload it and retry.";
    private static final String BUSY = "The resource is being changed by another request. Retry shortly.";

    @ServerExceptionMapper
    public RestResponse<ErrorResponse> optimisticLock(OptimisticLockException e) {
        return conflict("CONFLICT", MODIFIED, e);
    }

    /**
     * PITFALL #27: a failed LockModeType.OPTIMISTIC / *_FORCE_INCREMENT check throws Hibernate's own
     * OptimisticEntityLockException, which is NOT a jakarta.persistence.OptimisticLockException.
     * Without this mapper the client gets 500 for an ordinary concurrent edit.
     */
    @ServerExceptionMapper
    public RestResponse<ErrorResponse> lockingStrategy(LockingStrategyException e) {
        return conflict("CONFLICT", MODIFIED, e);
    }

    /**
     * Lock timeouts, NOWAIT, deadlock victims (#31, #32) and REPEATABLE READ serialization failures (#35) all
     * arrive as PessimisticLockException. They are transient: the client may simply retry.
     */
    @ServerExceptionMapper
    public RestResponse<ErrorResponse> pessimisticLock(PessimisticLockException e) {
        return conflict("LOCKED", BUSY, e);
    }

    /**
     * Details go to the log, a neutral message to the client: Hibernate's exception messages contain the SQL
     * statement ("update customer_order set customer=?, ..."), which would expose the schema in the API.
     */
    private static RestResponse<ErrorResponse> conflict(String code, String clientMessage, Exception e) {
        LOG.warn("409 {}: {}", code, e.getMessage());
        return RestResponse.status(Response.Status.CONFLICT, new ErrorResponse(code, clientMessage));
    }
}
