package com.openframe.security.web;

import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

public class RequestBodyLimit {

    public RequestBodyLimit(ObjectMapper objectMapper, int largestBody, List<String> limitedPaths) {
    }

    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        throw new UnsupportedOperationException();
    }
}
