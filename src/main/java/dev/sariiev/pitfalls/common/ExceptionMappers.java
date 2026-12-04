package dev.sariiev.pitfalls.common;

import jakarta.persistence.OptimisticLockException;
import jakarta.ws.rs.core.Response;
import org.hibernate.dialect.lock.spi.LockingStrategyException;
import org.jboss.resteasy.reactive.RestResponse;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

/**
 * Quarkus REST unwraps ArcUndeclaredThrowableException and jakarta.transaction.RollbackException before
 * choosing a mapper, so these also catch conflicts that are only detected at commit (PITFALL #24).
 */
public class ExceptionMappers {

    @ServerExceptionMapper
    public RestResponse<ErrorResponse> optimisticLock(OptimisticLockException e) {
        return conflict(e);
    }

    /**
     * PITFALL #27: a failed LockModeType.OPTIMISTIC / *_FORCE_INCREMENT check throws Hibernate's own
     * OptimisticEntityLockException, which is NOT a jakarta.persistence.OptimisticLockException.
     * Without this mapper the client gets 500 for an ordinary concurrent edit.
     */
    @ServerExceptionMapper
    public RestResponse<ErrorResponse> lockingStrategy(LockingStrategyException e) {
        return conflict(e);
    }

    private static RestResponse<ErrorResponse> conflict(Exception e) {
        return RestResponse.status(Response.Status.CONFLICT, new ErrorResponse("CONFLICT", e.getMessage()));
    }
}
