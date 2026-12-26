package com.openframe.security.oauth.exception.person;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
@AllArgsConstructor
public enum PersonAuthRefusal {

    INVALID_REQUEST(HttpStatus.BAD_REQUEST),
    DEVICE_TOKEN_REQUIRED(HttpStatus.UNAUTHORIZED),
    MSP_BLOCKED(HttpStatus.FORBIDDEN),
    UNKNOWN_ADDRESS(HttpStatus.NOT_FOUND),
    UPSTREAM_FAILED(HttpStatus.BAD_GATEWAY),
    UPSTREAM_UNREACHABLE(HttpStatus.SERVICE_UNAVAILABLE);

    private final HttpStatus status;
}
