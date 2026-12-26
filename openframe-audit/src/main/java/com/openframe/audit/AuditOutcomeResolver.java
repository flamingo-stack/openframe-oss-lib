package com.openframe.audit;

import com.openframe.core.dto.HasUserErrors;
import com.openframe.core.exception.AuthFlowException;
import com.openframe.core.exception.BaseException;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.graphql.relay.InvalidRelayIdException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.stereotype.Component;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;
import org.springframework.web.ErrorResponse;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static com.openframe.data.document.audit.AuditOutcome.FAILURE;
import static com.openframe.data.document.audit.AuditOutcome.REFUSED;
import static com.openframe.data.document.audit.AuditOutcome.SUCCESS;
import static com.openframe.data.model.audit.AuditConstants.TOO_MANY_REQUESTS_REASON;
import static com.openframe.data.model.audit.AuditConstants.UNEXPECTED_FAILURE_REASON;

@Component
@RequiredArgsConstructor
public class AuditOutcomeResolver {

    private static final Set<String> OAUTH_SERVER_FAULTS = Set.of(OAuth2ErrorCodes.SERVER_ERROR,
            OAuth2ErrorCodes.TEMPORARILY_UNAVAILABLE, "invalid_token_response", "invalid_user_info_response");
    private static final String MESSAGE_FIELD = "message";
    private static final String DETAIL_FIELD = "detail";

    private final List<AuditFailureStatus> failureStatuses;
    private final ExceptionHandlerStatuses exceptionHandlerStatuses;
    private final ObjectMapper objectMapper;

    public ActionOutcome ofResult(Object result) {
        if (result instanceof HasUserErrors payload) {
            List<String> messages = Objects.requireNonNullElse(payload.userErrorMessages(), List.of());
            if (payload.isPlatformFailure() || !messages.isEmpty()) {
                AuditOutcome outcome = payload.isPlatformFailure() ? FAILURE : REFUSED;
                return new ActionOutcome(outcome, messages.isEmpty() ? null : String.join("; ", messages));
            }
        }
        if (result instanceof ResponseEntity<?> response) {
            return new ActionOutcome(AuditOutcome.ofStatus(response.getStatusCode().value()), null);
        }
        return new ActionOutcome(SUCCESS, null);
    }

    /**
     * A failure's reason is {@code TOO_MANY_REQUESTS_REASON} when the caller was throttled (429), else
     * {@code UNEXPECTED_FAILURE_REASON}; never the exception text: that text is written for developers and stays in
     * the log, found by the event's request id. A refusal keeps its message, which is written for the user.
     */
    public ActionOutcome ofFailure(Throwable failure) {
        Throwable handled = exceptionHandlerStatuses.handledExceptionOf(failure);
        HttpStatusCode status = statusOf(handled);
        AuditOutcome outcome = AuditOutcome.ofStatus(status == null ? null : status.value());
        String type = ClassUtils.getShortName(handled.getClass());
        String reason = outcome == FAILURE
                ? failureReasonOf(status)
                : Objects.requireNonNullElse(refusalReasonOf(handled), type);
        return new ActionOutcome(outcome, reason);
    }

    /**
     * A database exception gives no reason: its message names our collection and record ids, which the tenant must
     * not see. Its short class name is stored instead.
     */
    private String refusalReasonOf(Throwable failure) {
        return switch (failure) {
            case DataAccessException _ -> null;
            case HasAuditReason e -> e.auditReason();
            case AuthFlowException e -> e.getCode().name();
            case ErrorResponse e -> e.getBody().getDetail();
            case RestClientResponseException e -> messageOfBody(e);
            case OAuth2AuthenticationException e ->
                    Objects.requireNonNullElse(e.getMessage(), e.getError().getErrorCode());
            default -> failure.getMessage();
        };
    }

    private String messageOfBody(RestClientResponseException response) {
        try {
            JsonNode body = objectMapper.readTree(response.getResponseBodyAsString());
            return Stream.of(MESSAGE_FIELD, DETAIL_FIELD)
                    .map(field -> body.path(field).asString())
                    .filter(StringUtils::hasText)
                    .findFirst()
                    .orElseGet(response::getMessage);
        } catch (JacksonException unreadable) {
            return response.getMessage();
        }
    }

    private static String failureReasonOf(HttpStatusCode status) {
        return isTooManyRequests(status) ? TOO_MANY_REQUESTS_REASON : UNEXPECTED_FAILURE_REASON;
    }

    public boolean isThrottled(Throwable failure) {
        return isTooManyRequests(statusOf(exceptionHandlerStatuses.handledExceptionOf(failure)));
    }

    private static boolean isTooManyRequests(HttpStatusCode status) {
        return status != null && status.isSameCodeAs(HttpStatus.TOO_MANY_REQUESTS);
    }

    private HttpStatusCode statusOf(Throwable failure) {
        return failureStatuses.stream()
                .map(failureStatus -> failureStatus.statusOf(failure))
                .flatMap(Optional::stream)
                .findFirst()
                .or(() -> Optional.ofNullable(statusOfSecurityException(failure)))
                .or(() -> exceptionHandlerStatuses.statusOf(failure))
                .orElseGet(() -> fallbackStatusOf(failure));
    }

    private static HttpStatusCode statusOfSecurityException(Throwable failure) {
        return switch (failure) {
            case AccessDeniedException _ -> HttpStatus.FORBIDDEN;
            case AuthenticationServiceException _ -> HttpStatus.INTERNAL_SERVER_ERROR;
            case OAuth2AuthenticationException e when OAUTH_SERVER_FAULTS.contains(e.getError().getErrorCode()) ->
                    HttpStatus.INTERNAL_SERVER_ERROR;
            case AuthenticationException _ -> HttpStatus.UNAUTHORIZED;
            default -> null;
        };
    }

    private static HttpStatusCode fallbackStatusOf(Throwable failure) {
        return switch (failure) {
            case BaseException e -> e.getHttpStatus();
            case ErrorResponse e -> e.getStatusCode();
            case InvalidRelayIdException _ -> HttpStatus.BAD_REQUEST;
            default -> null;
        };
    }
}
