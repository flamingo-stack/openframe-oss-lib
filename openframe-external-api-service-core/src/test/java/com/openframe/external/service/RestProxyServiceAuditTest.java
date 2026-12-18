package com.openframe.external.service;

import com.openframe.api.service.ApiAudit;
import com.openframe.core.service.ProxyUrlResolver;
import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.document.tool.ToolUrl;
import com.openframe.data.document.tool.ToolUrlType;
import com.openframe.data.repository.tool.IntegratedToolRepository;
import com.openframe.data.service.ToolUrlService;
import com.openframe.external.config.ToolProxyHttpClientConfig;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RestProxyServiceAuditTest {

    private static final String TOOL_KEY = "fleetmdm-server";
    private static final String TOOL_DOCUMENT_ID = "tool-document-1";

    @Mock
    private IntegratedToolRepository toolRepository;
    @Mock
    private ApiAudit apiAudit;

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

        IntegratedTool tool = IntegratedTool.builder()
                .id(TOOL_DOCUMENT_ID).key(TOOL_KEY).name("Fleet MDM").enabled(true)
                .toolUrls(List.of(new ToolUrl("http://127.0.0.1",
                        String.valueOf(upstream.getAddress().getPort()), ToolUrlType.API)))
                .build();
        when(toolRepository.findByKey(TOOL_KEY)).thenReturn(Optional.of(tool));

        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("test");
        ToolProxyPolicies policies = new ToolProxyPolicies(Map.of(), (toolId, method, toolPath) -> Map.of());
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
        runsTheWork();

        ResponseEntity<String> response = service.proxyApiRequest(TOOL_KEY,
                request(method, "/tools/fleetmdm-server/api/v1/fleet/policies/7", "team_id=1"), "{}");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(apiAudit).runToolProxyCall(eq(TOOL_DOCUMENT_ID), eq(method), eq("/api/v1/fleet/policies/7"), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "HEAD", "OPTIONS"})
    void proxyApiRequest_read_notRecorded(String method) {
        ResponseEntity<String> response = service.proxyApiRequest(TOOL_KEY,
                request(method, "/tools/fleetmdm-server/api/v1/fleet/hosts", null), null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verifyNoInteractions(apiAudit);
    }

    @Test
    void proxyApiRequest_lowercaseWriteMethod_stillRecorded() {
        runsTheWork();

        service.proxyApiRequest(TOOL_KEY, request("post", "/tools/fleetmdm-server/api/v1/fleet/labels", null), "{}");

        verify(apiAudit).runToolProxyCall(eq(TOOL_DOCUMENT_ID), eq("post"), eq("/api/v1/fleet/labels"), any());
    }

    private void runsTheWork() {
        when(apiAudit.runToolProxyCall(any(), any(), any(), any()))
                .thenAnswer(invocation -> invocation.<Supplier<ResponseEntity<String>>>getArgument(3).get());
    }

    private static MockHttpServletRequest request(String method, String uri, String queryString) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.setQueryString(queryString);
        return request;
    }
}
