package com.openframe.api.exception;

import com.openframe.graphql.relay.InvalidRelayIdException;
import com.openframe.core.exception.ApiErrorCode;
import com.openframe.core.exception.BaseException;
import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.loki.client.LokiQueryException;
import com.openframe.data.loki.client.LokiQueryRejectedException;
import com.openframe.data.pinot.repository.exception.PinotQueryException;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import com.openframe.sdk.fleetmdm.exception.FleetMdmException;
import com.openframe.security.authentication.AccessDeniedErrorCode;
import graphql.GraphQLError;
import graphql.execution.DataFetcherExceptionHandlerParameters;
import graphql.execution.DataFetcherExceptionHandlerResult;
import graphql.execution.ResultPath;
import graphql.execution.SimpleDataFetcherExceptionHandler;
import jakarta.validation.ConstraintViolationException;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

@Component
@Slf4j
public class GraphQLExceptionHandler extends SimpleDataFetcherExceptionHandler {

    private static final String CONFLICT_MESSAGE = "This item was changed by someone else. Reload it and try again.";
    private static final String FLEET_UNAVAILABLE = "Device management is temporarily unavailable. Please try again later.";

    @Override
    public CompletableFuture<DataFetcherExceptionHandlerResult> handleException(
            DataFetcherExceptionHandlerParameters handlerParameters) {

        Throwable exception = handlerParameters.getException();
        ResultPath path = handlerParameters.getPath();
        if (exception instanceof GrantNotAllowedException refused) {
            log.warn("GraphQL grant refused ({}): {}", refused.getRefusal(), refused.getMessage());
            return result(buildError(refused.getMessage(), ErrorCode.GRANT_NOT_ALLOWED)
                    .extensions(withExtra(ErrorCode.GRANT_NOT_ALLOWED, "reason", refused.getRefusal().name())), path);
        }
        if (exception instanceof LevelDependencyException unmet) {
            log.warn("GraphQL role refused: {}", unmet.getMessage());
            return result(buildError(unmet.getMessage(), ErrorCode.LEVEL_DEPENDENCY)
                    .extensions(withExtra(ErrorCode.LEVEL_DEPENDENCY, "dependencies", dependencies(unmet))), path);
        }
        if (exception instanceof AccessDeniedException) {
            ErrorCode code = AccessDeniedErrorCode.forCurrentCaller();
            log.warn("GraphQL access denied ({}): {}", code.getCode(), exception.getMessage());
            return result(buildError(AccessDeniedErrorCode.MESSAGE, code), path);
        }
        if (exception instanceof OptimisticLockingFailureException) {
            log.warn("GraphQL conflict: {}", exception.getMessage());
            return result(buildError(CONFLICT_MESSAGE, ErrorCode.CONFLICT), path);
        }
        if (exception instanceof FleetMdmApiException fleetRefusal && isRefusal(fleetRefusal)) {
            log.warn("GraphQL Fleet refusal: {}", fleetRefusal.getMessage());
            return result(fleetRefusalError(fleetRefusal), path);
        }
        if (exception instanceof InvalidRelayIdException) {
            String message = exception.getMessage();
            log.warn("GraphQL invalid id: {}", message);
            return result(buildError(message, ErrorCode.INVALID_ID), path);
        }
        log.error("GraphQL error occurred", exception);

        GraphQLError.Builder<?> error;

        if (exception instanceof PinotQueryException) {
            error = buildError("Query failed. Please try again later.", ErrorCode.PINOT_QUERY_ERROR);
        } else if (exception instanceof LokiQueryRejectedException) {
            // Checked before LokiQueryException, its supertype: retrying this unchanged would hit the same limit
            error = buildError("This log search covers too much data. Narrow the time range, or filter by device or level.",
                    ErrorCode.LOKI_QUERY_REJECTED);
        } else if (exception instanceof LokiQueryException) {
            error = buildError("Logs are temporarily unavailable. Please try again later.", ErrorCode.LOKI_QUERY_ERROR);
        } else if (exception instanceof FleetMdmException) {
            error = buildError(FLEET_UNAVAILABLE, ErrorCode.FLEET_ERROR);
        } else if (exception instanceof DataAccessException) {
            error = buildError("Database operation failed. Please try again later.", ErrorCode.DATABASE_ERROR);
        } else if (exception instanceof NotFoundException nfe) {
            error = buildError(nfe.getMessage(), nfe.getErrorCode());
        } else if (exception instanceof ConflictException ce) {
            error = buildError(ce.getMessage(), ce.getErrorCode());
        } else if (exception instanceof BaseException be) {
            error = buildError(be.getMessage(), be.getErrorCode());
        } else if (exception instanceof ConstraintViolationException cve) {
            // Thrown by the @Validated data fetchers for an invalid argument; not an internal error.
            error = buildError(validationMessage(cve), ErrorCode.VALIDATION_ERROR);
        } else if (exception instanceof IllegalArgumentException || exception instanceof IllegalStateException) {
            error = buildError(exception.getMessage(), ErrorCode.VALIDATION_ERROR);
        } else if (exception instanceof RuntimeException) {
            error = buildError("An unexpected error occurred. Please try again later.", ErrorCode.INTERNAL_ERROR);
        } else {
            error = buildError("An unexpected error occurred. Please try again later.", ErrorCode.INTERNAL_ERROR);
        }

        return result(error, path);
    }

    // The path is how graphql-java knows a null non-null field already has its error; without it it adds a second one.
    private static CompletableFuture<DataFetcherExceptionHandlerResult> result(GraphQLError.Builder<?> error, ResultPath path) {
        return CompletableFuture.completedFuture(
                DataFetcherExceptionHandlerResult.newResult()
                        .error(error.path(path).build())
                        .build()
        );
    }

    private static boolean isRefusal(FleetMdmApiException exception) {
        HttpStatus status = HttpStatus.resolve(exception.getStatusCode());
        return status != null && status.is4xxClientError()
                && status != HttpStatus.UNAUTHORIZED && status != HttpStatus.FORBIDDEN;
    }

    private GraphQLError.Builder<?> fleetRefusalError(FleetMdmApiException exception) {
        HttpStatus status = HttpStatus.valueOf(exception.getStatusCode());
        String reason = Objects.requireNonNullElse(exception.getReason(), "Device management refused the request.");
        return switch (status) {
            case NOT_FOUND -> buildError("Not found in device management.", ErrorCode.NOT_FOUND);
            case CONFLICT -> buildError(reason, ErrorCode.CONFLICT);
            case PAYMENT_REQUIRED -> buildError("This action is not available yet.", ErrorCode.BAD_REQUEST);
            default -> buildError(reason, ErrorCode.BAD_REQUEST);
        };
    }

    private static String validationMessage(ConstraintViolationException exception) {
        return exception.getConstraintViolations().stream()
                .map(violation -> violation.getPropertyPath() + ": " + violation.getMessage())
                .sorted()
                .collect(Collectors.joining("; "));
    }

    /** The usual extensions plus one more. */
    private static Map<String, Object> withExtra(ApiErrorCode errorCode, String key, Object value) {
        Map<String, Object> extensions = new LinkedHashMap<>();
        extensions.put("code", errorCode.getCode());
        extensions.put("httpStatus", errorCode.getHttpStatus());
        extensions.put("timestamp", System.currentTimeMillis());
        extensions.put(key, value);
        return extensions;
    }

    /** The unmet dependencies as {@code {area, level, requiredArea, requiredLevel}} maps. */
    private static List<Map<String, String>> dependencies(LevelDependencyException exception) {
        return exception.getUnmet().stream()
                .map(dependency -> Map.of(
                        "area", dependency.area().name(),
                        "level", dependency.level().name(),
                        "requiredArea", dependency.requiredArea().name(),
                        "requiredLevel", dependency.requiredLevel().name()))
                .toList();
    }

    private GraphQLError.Builder<?> buildError(String message, ApiErrorCode errorCode) {
        return GraphQLError.newError()
                .message(message)
                .extensions(Map.of(
                        "code", errorCode.getCode(),
                        "httpStatus", errorCode.getHttpStatus(),
                        "timestamp", System.currentTimeMillis()
                ));
    }
}
