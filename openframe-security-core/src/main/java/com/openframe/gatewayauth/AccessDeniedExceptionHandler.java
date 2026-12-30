package com.openframe.gatewayauth;

import com.openframe.core.dto.ErrorResponse;
import com.openframe.core.exception.ErrorCode;
import com.openframe.security.authentication.AccessDeniedErrorCode;
import com.openframe.security.authentication.DeniedPermission;
import com.openframe.security.authentication.ExplainedAccessDenial;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Slf4j
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
@RequiredArgsConstructor
public class AccessDeniedExceptionHandler {

    private final ObjectProvider<AccessDeniedObserver> observers;

    /**
     * 401 or 403. A refusal that says why ({@link ExplainedAccessDenial}, a grant rule) answers with its own code,
     * message and {@code reason}; a refused permission check names the permission it required in {@code permission}.
     */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ErrorResponse> handleAccessDenied(AccessDeniedException ex) {
        observers.forEach(observer -> observer.onAccessDenied(ex));
        if (ex instanceof ExplainedAccessDenial explained) {
            ErrorCode code = explained.errorCode();
            log.warn("Access refused ({}, {}): {}", code.getCode(), explained.reason(), ex.getMessage());
            ErrorResponse body = ErrorResponse.of(code, explained.getMessage());
            body.setReason(explained.reason());
            return ResponseEntity.status(code.getHttpStatus()).body(body);
        }
        ErrorCode code = AccessDeniedErrorCode.forCurrentCaller();
        log.warn("Access denied ({}): {}", code.getCode(), ex.getMessage());
        ErrorResponse body = ErrorResponse.of(code, AccessDeniedErrorCode.MESSAGE);
        if (code == ErrorCode.FORBIDDEN) {
            DeniedPermission.of(ex).ifPresent(body::setPermission);
        }
        return ResponseEntity.status(code.getHttpStatus()).body(body);
    }
}
