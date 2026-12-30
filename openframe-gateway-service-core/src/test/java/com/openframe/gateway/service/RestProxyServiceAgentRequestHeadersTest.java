package com.openframe.gateway.service;

import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.reactive.repository.tool.ReactiveIntegratedToolRepository;
import com.openframe.gateway.audit.GatewayAudit;
import com.openframe.gateway.config.prop.FleetMultiTenancyProperties;
import com.openframe.gateway.upstream.ToolUpstreamResolver;
import com.openframe.gateway.upstream.ToolUpstreamResolverRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

class RestProxyServiceAgentRequestHeadersTest {

    private static final String FLEET = "fleetmdm-server";
    private static final String CONFIG_PATH = "/api/fleet/orbit/config";
    private static final String FLEET_CAPABILITIES = "X-Fleet-Capabilities";
    private static final String CAPABILITIES = "end_user_auth,escrow_buddy,setup_experience,windows_mdm_sync";
    private static final String BODY = "{\"orbit_node_key\":\"node-key\"}";

    private final AtomicReference<ClientRequest> sentToTool = new AtomicReference<>();
    private RestProxyService service;

    @BeforeEach
    void setUp() {
        IntegratedTool tool = new IntegratedTool();
        tool.setName("Fleet");
        tool.setEnabled(true);
        ReactiveIntegratedToolRepository toolRepository = mock(ReactiveIntegratedToolRepository.class);
        when(toolRepository.findByKey(FLEET)).thenReturn(Mono.just(tool));

        ToolUpstreamResolver resolver = mock(ToolUpstreamResolver.class);
        when(resolver.resolveRest(any(), any(), any())).thenReturn(URI.create("http://fleet:8080" + CONFIG_PATH));
        ToolUpstreamResolverRegistry registry = mock(ToolUpstreamResolverRegistry.class);
        when(registry.resolve(FLEET)).thenReturn(resolver);

        FleetMultiTenancyProperties props = new FleetMultiTenancyProperties();
        props.setAllowedEndpoints(List.of("GET /api/{v}/fleet/hosts"));

        service = spy(new RestProxyService(
                toolRepository,
                registry,
                mock(ToolApiKeyHeadersResolver.class),
                new FleetEndpointAllowlist(props),
                mock(GatewayAudit.class)));

        WebClient webClient = WebClient.builder()
                .exchangeFunction(request -> {
                    sentToTool.set(request);
                    return Mono.just(ClientResponse.create(HttpStatus.OK).build());
                })
                .build();
        doReturn(webClient).when(service).webClient(any());
    }

    @Test
    void sendsFleetCapabilitiesToTheTool() {
        HttpHeaders headers = proxy(agentRequest().header(FLEET_CAPABILITIES, CAPABILITIES));

        assertThat(headers.get(FLEET_CAPABILITIES)).containsExactly(CAPABILITIES);
    }

    @Test
    void sendsNoFleetCapabilitiesWhenTheAgentSentNone() {
        assertThat(proxy(agentRequest()).containsHeader(FLEET_CAPABILITIES)).isFalse();
    }

    @Test
    void sendsNoFleetCapabilitiesWhenTheAgentSentBlank() {
        HttpHeaders headers = proxy(agentRequest().header(FLEET_CAPABILITIES, " "));

        assertThat(headers.containsHeader(FLEET_CAPABILITIES)).isFalse();
    }

    @Test
    void sendsNoOtherHeaderOfTheAgent() {
        HttpHeaders headers = proxy(agentRequest()
                .header(HttpHeaders.AUTHORIZATION, "Bearer machine-token")
                .header("Tool-Authorization", "Bearer tool-token")
                .header(FLEET_CAPABILITIES, CAPABILITIES)
                .header("X-Machine-Id", "machine-1")
                .header("X-Tenant-Id", "tenant-1")
                .header("X-Forwarded-For", "203.0.113.7")
                .header(HttpHeaders.COOKIE, "session=agent"));

        assertThat(headers.headerNames()).containsExactlyInAnyOrder(
                HttpHeaders.ACCEPT, HttpHeaders.CONTENT_TYPE, HttpHeaders.AUTHORIZATION, FLEET_CAPABILITIES);
        assertThat(headers.get(HttpHeaders.AUTHORIZATION)).containsExactly("Bearer tool-token");
        assertThat(headers.getAccept()).containsExactly(MediaType.APPLICATION_JSON);
        assertThat(headers.getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
    }

    private static MockServerHttpRequest.BodyBuilder agentRequest() {
        return MockServerHttpRequest.post("/tools/agent/" + FLEET + CONFIG_PATH);
    }

    private HttpHeaders proxy(MockServerHttpRequest.BodyBuilder request) {
        service.proxyAgentRequest(FLEET, request.build(), BODY).block();
        assertThat(sentToTool.get()).as("request sent to the tool").isNotNull();
        return sentToTool.get().headers();
    }
}
