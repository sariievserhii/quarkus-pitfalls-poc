package dev.sariiev.pitfalls.common;

import jakarta.persistence.OptimisticLockException;
import jakarta.ws.rs.core.Response;
import org.jboss.resteasy.reactive.RestResponse;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

public class ExceptionMappers {

    @ServerExceptionMapper
    public RestResponse<ErrorResponse> optimisticLock(OptimisticLockException e) {
        return RestResponse.status(Response.Status.CONFLICT, new ErrorResponse("CONFLICT", e.getMessage()));
    }
}
