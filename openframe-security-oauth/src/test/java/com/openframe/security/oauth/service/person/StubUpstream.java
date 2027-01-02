package com.openframe.security.oauth.service.person;

import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.client.reactive.MockClientHttpRequest;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;

import java.net.ConnectException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpHeaders.CONTENT_TYPE;
import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

final class StubUpstream {

    private final List<ClientRequest> requests = new CopyOnWriteArrayList<>();
    private final Function<ClientRequest, Mono<ClientResponse>> reply;

    private StubUpstream(Function<ClientRequest, Mono<ClientResponse>> reply) {
        this.reply = reply;
    }

    static StubUpstream answering(HttpStatus status, String body) {
        return new StubUpstream(request -> Mono.just(jsonResponse(status, body)));
    }

    static StubUpstream answering(HttpStatus status) {
        return new StubUpstream(request -> Mono.just(ClientResponse.create(status).build()));
    }

    static StubUpstream unreachable() {
        return new StubUpstream(request -> Mono.error(connectionRefused(request)));
    }

    static StubUpstream silent() {
        return new StubUpstream(request -> Mono.never());
    }

    WebClient.Builder webClientBuilder() {
        return WebClient.builder().exchangeFunction(this::exchange);
    }

    int callCount() {
        return requests.size();
    }

    HttpMethod sentMethod() {
        return sentRequest().method();
    }

    URI sentUrl() {
        return sentRequest().url();
    }

    Map<String, String> sentHeaders() {
        return sentRequest().headers().toSingleValueMap();
    }

    Map<String, String> sentForm() {
        ClientRequest request = sentRequest();
        MockClientHttpRequest written = new MockClientHttpRequest(request.method(), request.url());
        request.writeTo(written, ExchangeStrategies.withDefaults()).block();
        String body = written.getBodyAsString().block();
        Map<String, String> form = new LinkedHashMap<>();
        UriComponentsBuilder.newInstance().query(body).build().getQueryParams()
                .forEach((name, values) -> form.put(name, URLDecoder.decode(values.getFirst(), StandardCharsets.UTF_8)));
        return form;
    }

    private ClientRequest sentRequest() {
        assertThat(requests).as("requests sent upstream").hasSize(1);
        return requests.getFirst();
    }

    private Mono<ClientResponse> exchange(ClientRequest request) {
        requests.add(request);
        return reply.apply(request);
    }

    private static ClientResponse jsonResponse(HttpStatus status, String body) {
        return ClientResponse.create(status)
                .header(CONTENT_TYPE, APPLICATION_JSON_VALUE)
                .body(body)
                .build();
    }

    private static WebClientRequestException connectionRefused(ClientRequest request) {
        ConnectException cause = new ConnectException("Connection refused");
        return new WebClientRequestException(cause, request.method(), request.url(), request.headers());
    }
}
