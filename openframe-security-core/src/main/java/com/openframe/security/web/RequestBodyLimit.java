package com.openframe.security.web;

import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

@Slf4j
public class RequestBodyLimit {

    private static final byte[] NO_BODY = new byte[0];
    private static final Map<String, String> TOO_LARGE = Map.of("code", "REQUEST_TOO_LARGE");

    private final ObjectMapper objectMapper;
    private final int largestBody;
    private final List<PathPattern> limitedPaths;

    public RequestBodyLimit(ObjectMapper objectMapper, int largestBody, List<String> limitedPaths) {
        this.objectMapper = objectMapper;
        this.largestBody = largestBody;
        this.limitedPaths = limitedPaths.stream().map(PathPatternParser.defaultInstance::parse).toList();
    }

    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        if (!isLimited(request)) {
            return chain.filter(exchange);
        }
        if (request.getHeaders().getContentLength() > largestBody) {
            return refuse(exchange);
        }
        return readWithinTheLimit(exchange)
                .flatMap(body -> passOn(exchange, chain, body));
    }

    public boolean isLimited(ServerHttpRequest request) {
        PathContainer path = request.getPath().pathWithinApplication();
        return limitedPaths.stream().anyMatch(limited -> limited.matches(path));
    }

    private Mono<byte[]> readWithinTheLimit(ServerWebExchange exchange) {
        Flux<DataBuffer> body = exchange.getRequest().getBody();
        Mono<byte[]> nothingToPassOn = Mono.empty();
        return DataBufferUtils.join(body, largestBody)
                .map(RequestBodyLimit::bytesOf)
                .defaultIfEmpty(NO_BODY)
                .onErrorResume(DataBufferLimitException.class, tooLarge -> refuse(exchange).then(nothingToPassOn));
    }

    private static byte[] bytesOf(DataBuffer joined) {
        int length = joined.readableByteCount();
        byte[] bytes = new byte[length];
        joined.read(bytes);
        DataBufferUtils.release(joined);
        return bytes;
    }

    private static Mono<Void> passOn(ServerWebExchange exchange, WebFilterChain chain, byte[] body) {
        ServerHttpRequest request = exchange.getRequest();
        Flux<DataBuffer> readBody = bufferOf(exchange, body).flux();
        ServerHttpRequest withReadBody = new ServerHttpRequestDecorator(request) {
            @Override
            public Flux<DataBuffer> getBody() {
                return readBody;
            }
        };
        ServerWebExchange withinTheLimit = exchange.mutate()
                .request(withReadBody)
                .build();
        return chain.filter(withinTheLimit);
    }

    private static Mono<DataBuffer> bufferOf(ServerWebExchange exchange, byte[] bytes) {
        return Mono.fromSupplier(() -> exchange.getResponse().bufferFactory().wrap(bytes));
    }

    private Mono<Void> refuse(ServerWebExchange exchange) {
        log.info("Request refused, its body is over the limit: path={}",
                exchange.getRequest().getPath().value());
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(HttpStatus.CONTENT_TOO_LARGE);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        byte[] json = objectMapper.writeValueAsBytes(TOO_LARGE);
        Mono<DataBuffer> content = bufferOf(exchange, json);
        return response.writeWith(content);
    }
}
