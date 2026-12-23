package com.openframe.external.security;

import com.openframe.security.access.AccessUnavailableException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** 503 with {@code Retry-After} when the access store is down, otherwise 401; fixed bodies, nothing echoed. */
class ApiKeyEntryPoint implements AuthenticationEntryPoint {

    /** Seconds a client waits before it retries. */
    static final String RETRY_AFTER_SECONDS = "5";

    private static final String UNAUTHORIZED_BODY =
            "{\"code\":\"UNAUTHORIZED\",\"message\":\"The API key is not valid for this request\"}";
    private static final String UNAVAILABLE_BODY =
            "{\"code\":\"SERVICE_UNAVAILABLE\",\"message\":\"Access could not be verified, try again\"}";

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException failure)
            throws IOException {
        if (failure instanceof AccessUnavailableException) {
            response.setHeader(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS);
            write(response, HttpStatus.SERVICE_UNAVAILABLE, UNAVAILABLE_BODY);
            return;
        }
        write(response, HttpStatus.UNAUTHORIZED, UNAUTHORIZED_BODY);
    }

    private static void write(HttpServletResponse response, HttpStatus status, String body) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(body);
    }
}
