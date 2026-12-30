package com.openframe.gateway.service;

import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.reactive.repository.tool.ReactiveIntegratedToolRepository;
import com.openframe.gateway.audit.GatewayAudit;
import com.openframe.gateway.upstream.ToolUpstreamResolver;
import com.openframe.gateway.upstream.ToolUpstreamResolverRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.test.publisher.PublisherProbe;

import java.net.URI;
import java.util.Map;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RestProxyServiceAuditTest {

    private static final String FLEET = "fleetmdm-server";
    private static final String POLICY_PATH = "/api/latest/fleet/policies/7";
    private static final String DEVICES_PATH = "/api/v1/fleet/policies/7/hosts";
    private static final URI DEVICES_URI = URI.create("http://fleet:8080" + DEVICES_PATH);
    private static final String BODY = "{\"host_ids\":[1]}";
    private static final IntegratedTool TOOL = IntegratedTool.builder().name("Fleet").enabled(true).build();

    @Mock private ReactiveIntegratedToolRepository toolRepository;
    @Mock private ToolUpstreamResolverRegistry upstreamRegistry;
    @Mock private ToolUpstreamResolver upstreamResolver;
    @Mock private ToolApiKeyHeadersResolver apiKeyHeadersResolver;
    @Mock private FleetEndpointAllowlist fleetEndpointAllowlist;
    @Mock private GatewayAudit gatewayAudit;
    @Mock private ExchangeFunction upstream;

    @Captor private ArgumentCaptor<ClientRequest> upstreamRequest;
    @Captor private ArgumentCaptor<Function<String, Mono<ResponseEntity<String>>>> read;
    @Captor private ArgumentCaptor<Mono<ResponseEntity<String>>> work;

    @Spy
    @InjectMocks
    private RestProxyService service;

    @Test
    void proxyApiRequest_change_letsTheAuditReadARecordOfTheToolAndMakeTheCall() {
        // setup
        ServerHttpRequest request = request(HttpMethod.PUT);
        ResponseEntity<String> recordedAnswer = ResponseEntity.ok("recorded");
        toolAllows(request);
        when(apiKeyHeadersResolver.resolve(TOOL)).thenReturn(Map.of("Authorization", "Bearer fleet-key"));
        when(gatewayAudit.runToolProxyCall(eq(TOOL), eq(request), eq(DEVICES_PATH), eq(BODY), read.capture(),
                work.capture())).thenReturn(Mono.just(recordedAnswer));

        // execution
        ResponseEntity<String> answer = service.proxyApiRequest(FLEET, request, BODY).block();
        read.getValue().apply(POLICY_PATH).block();
        work.getValue().block();

        // verifications
        assertThat(answer).isSameAs(recordedAnswer);
        assertThat(upstreamRequest.getAllValues()).extracting(ClientRequest::method, ClientRequest::url)
                .containsExactly(tuple(HttpMethod.GET, URI.create("http://fleet:8080" + POLICY_PATH)),
                        tuple(HttpMethod.PUT, DEVICES_URI));
        assertThat(upstreamRequest.getAllValues().getFirst().headers().toSingleValueMap())
                .containsEntry("Authorization", "Bearer fleet-key").containsEntry("X-Tenant-Id", "tenant-1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "HEAD", "OPTIONS"})
    void proxyApiRequest_read_isNotRecorded(String method) {
        // setup
        ServerHttpRequest request = request(HttpMethod.valueOf(method));
        toolAllows(request);

        // execution
        ResponseEntity<String> answer = service.proxyApiRequest(FLEET, request, null).block();

        // verifications
        assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.OK);
        verifyNoInteractions(gatewayAudit);
    }

    @Test
    void proxyApiRequest_endpointNotAllowed_recordsTheRefusal() {
        // setup
        ServerHttpRequest request = request(HttpMethod.PUT);
        PublisherProbe<Void> refused = PublisherProbe.empty();
        when(toolRepository.findByKey(FLEET)).thenReturn(Mono.just(TOOL));
        when(fleetEndpointAllowlist.isAllowed(FLEET, HttpMethod.PUT, DEVICES_PATH)).thenReturn(false);
        when(gatewayAudit.recordToolEndpointRefused(TOOL, request, DEVICES_PATH)).thenReturn(refused.mono());

        // execution
        ResponseEntity<String> answer = service.proxyApiRequest(FLEET, request, BODY).block();

        // verifications
        assertThat(refused.wasSubscribed()).isTrue();
        assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    private void toolAllows(ServerHttpRequest request) {
        ClientResponse toolAnswer = ClientResponse.create(HttpStatus.OK).build();
        WebClient webClient = WebClient.builder().exchangeFunction(upstream).build();
        when(toolRepository.findByKey(FLEET)).thenReturn(Mono.just(TOOL));
        when(fleetEndpointAllowlist.isAllowed(FLEET, request.getMethod(), DEVICES_PATH)).thenReturn(true);
        when(upstreamRegistry.resolve(FLEET)).thenReturn(upstreamResolver);
        when(upstreamResolver.resolveRest(TOOL, request, "/tools")).thenReturn(DEVICES_URI);
        when(upstream.exchange(upstreamRequest.capture())).thenReturn(Mono.just(toolAnswer));
        doReturn(webClient).when(service).webClient(any());
    }

    private static ServerHttpRequest request(HttpMethod method) {
        return MockServerHttpRequest.method(method, "/tools/" + FLEET + DEVICES_PATH)
                .header("X-Tenant-Id", "tenant-1").build();
    }
}
