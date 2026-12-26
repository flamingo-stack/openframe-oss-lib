package com.openframe.external.service;

import com.openframe.api.service.ApiAudit;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.ForbiddenException;
import com.openframe.core.service.ProxyUrlResolver;
import com.openframe.data.document.apikey.APIKeyType;
import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.document.tool.ToolApiKey;
import com.openframe.data.document.tool.ToolCredentials;
import com.openframe.data.document.tool.ToolUrl;
import com.openframe.data.document.tool.ToolUrlType;
import com.openframe.data.repository.tool.IntegratedToolRepository;
import com.openframe.data.service.ToolUrlService;
import com.openframe.external.config.ToolProxyHttpClientConfig;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RestProxyServiceAuditTest {

    private static final String TOOL_KEY = "fleetmdm-server";
    private static final String TOOL_DOCUMENT_ID = "tool-document-1";

    @Mock
    private IntegratedToolRepository toolRepository;
    @Mock
    private ApiAudit apiAudit;
    @Captor
    private ArgumentCaptor<Function<String, ResponseEntity<String>>> read;
    @Captor
    private ArgumentCaptor<Supplier<Optional<IntegratedTool>>> findTool;

    private IntegratedTool tool;
    private Supplier<Map<String, String>> admission = () -> Map.of("X-Tenant-Id", "tenant-1");
    private HttpServer upstream;
    private RestProxyService service;

    @BeforeEach
    void startUpstream() throws IOException {
        upstream = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        upstream.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            byte[] bytes = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        upstream.start();

        tool = IntegratedTool.builder()
                .id(TOOL_DOCUMENT_ID).key(TOOL_KEY).name("Fleet MDM").enabled(true)
                .toolUrls(List.of(new ToolUrl("http://127.0.0.1",
                        String.valueOf(upstream.getAddress().getPort()), ToolUrlType.API)))
                .build();
        when(toolRepository.findByKey(TOOL_KEY)).thenReturn(Optional.of(tool));

        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("test");
        ToolProxyPolicies policies = new ToolProxyPolicies(Map.of(), (_, _, _) -> admission.get());
        service = new RestProxyService(toolRepository, new ProxyUrlResolver(environment), new ToolUrlService(),
                policies, new ToolProxyHttpClientConfig().toolProxyHttpClient(), apiAudit);
    }

    @AfterEach
    void stopUpstream() {
        upstream.stop(0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "PUT", "PATCH", "DELETE"})
    void proxyApiRequest_write_recordedAsToolApiCallWithMethodAndPath(String method) {
        asksThePolicy();
        runsTheWork();

        ResponseEntity<String> response = service.proxyApiRequest(TOOL_KEY,
                request(method, "/tools/fleetmdm-server/api/v1/fleet/policies/7", "team_id=1"), "{}");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(apiAudit).runToolProxyCall(eq(tool), eq(method), eq("/api/v1/fleet/policies/7"), eq("{}"), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "HEAD", "OPTIONS"})
    void proxyApiRequest_read_notRecorded(String method) {
        asksThePolicy();

        ResponseEntity<String> response = service.proxyApiRequest(TOOL_KEY,
                request(method, "/tools/fleetmdm-server/api/v1/fleet/hosts", null), null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(apiAudit, never()).runToolProxyCall(any(), any(), any(), any(), any(), any());
    }

    @Test
    void proxyApiRequest_lowercaseWriteMethod_stillRecorded() {
        asksThePolicy();
        runsTheWork();

        service.proxyApiRequest(TOOL_KEY, request("post", "/tools/fleetmdm-server/api/v1/fleet/labels", null), "{}");

        verify(apiAudit).runToolProxyCall(eq(tool), eq("post"), eq("/api/v1/fleet/labels"), eq("{}"), any(), any());
    }

    @Test
    void proxyApiRequest_refusedByThePolicy_isRefusedInsideTheAudit() {
        // setup
        ForbiddenException refusal = new ForbiddenException(ErrorCode.ENDPOINT_NOT_ALLOWED, "Endpoint not allowed");
        admission = () -> {
            throw refusal;
        };
        MockHttpServletRequest request = request("DELETE", "/tools/fleetmdm-server/api/v1/fleet/hosts/42", null);
        asksThePolicy();

        // execution
        assertThatThrownBy(() -> service.proxyApiRequest(TOOL_KEY, request, null)).isSameAs(refusal);

        // verifications
        verify(apiAudit).runToolAdmission(eq(TOOL_KEY), eq("DELETE"), eq("/api/v1/fleet/hosts/42"), any(), findTool.capture());
        assertThat(findTool.getValue().get()).contains(tool);
    }

    @Test
    void proxyApiRequest_write_letsTheAuditReadARecordOfTheToolAsThisTenant() {
        // setup
        upstream.createContext("/api/v1/fleet/policies/7", RestProxyServiceAuditTest::answerWithTheCall);
        ToolApiKey fleetKey = new ToolApiKey();
        fleetKey.setType(APIKeyType.BEARER_TOKEN);
        fleetKey.setKey("fleet-key");
        ToolCredentials credentials = new ToolCredentials();
        credentials.setApiKey(fleetKey);
        tool.setCredentials(credentials);
        asksThePolicy();
        service.proxyApiRequest(TOOL_KEY, request("PUT", "/tools/fleetmdm-server/api/v1/fleet/policies/7/hosts", null), "{}");
        verify(apiAudit).runToolProxyCall(any(), any(), any(), any(), read.capture(), any());

        // execution
        ResponseEntity<String> policy = read.getValue().apply("/api/v1/fleet/policies/7");

        // verifications
        assertThat(policy.getBody()).isEqualTo("GET /api/v1/fleet/policies/7 tenant-1 Bearer fleet-key");
    }

    private static void answerWithTheCall(HttpExchange exchange) throws IOException {
        String tenantId = exchange.getRequestHeaders().getFirst("X-Tenant-Id");
        String credential = exchange.getRequestHeaders().getFirst("Authorization");
        String call = String.join(" ", exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                tenantId, credential);
        byte[] bytes = call.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private void asksThePolicy() {
        when(apiAudit.runToolAdmission(any(), any(), any(), any(), any()))
                .thenAnswer(invocation -> invocation.<Supplier<Map<String, String>>>getArgument(3).get());
    }

    private void runsTheWork() {
        when(apiAudit.runToolProxyCall(any(), any(), any(), any(), any(), any()))
                .thenAnswer(invocation -> invocation.<Supplier<ResponseEntity<String>>>getArgument(5).get());
    }

    private static MockHttpServletRequest request(String method, String uri, String queryString) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.setQueryString(queryString);
        return request;
    }
}
