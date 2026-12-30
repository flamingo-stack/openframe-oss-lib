package com.openframe.gateway.audit;

import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.audit.AuditOriginTool;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.reactive.repository.device.ReactiveMachineRepository;
import com.openframe.data.reactive.repository.tool.ReactiveToolConnectionRepository;
import com.openframe.gateway.audit.GatewayAudit.TunnelAudit;
import com.openframe.gateway.model.RateLimitStatus;
import com.openframe.gateway.security.RevokedTokenException;
import com.openframe.gateway.service.ApiKeyValidationService.ApiKeyValidationResult;
import com.openframe.gateway.service.ReactiveAuditRecorder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.security.oauth2.jwt.Jwt;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.test.publisher.PublisherProbe;
import reactor.util.context.Context;
import reactor.util.context.ContextView;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

import static com.openframe.data.document.audit.AuditAction.API_KEY_AUTH_FAIL;
import static com.openframe.data.document.audit.AuditAction.API_KEY_RATE_LIMIT_REFUSE;
import static com.openframe.data.document.audit.AuditAction.AUTH_ACCESS_REFUSE;
import static com.openframe.data.document.audit.AuditAction.AUTH_TOKEN_FAIL;
import static com.openframe.data.document.audit.AuditAction.FLEET_POLICY_UPDATE;
import static com.openframe.data.document.audit.AuditAction.REMOTE_CLIPBOARD_SET_REQUEST;
import static com.openframe.data.document.audit.AuditAction.REMOTE_CLIPBOARD_VIEW_REQUEST;
import static com.openframe.data.document.audit.AuditAction.REMOTE_CONTROL_COMMAND_REFUSE;
import static com.openframe.data.document.audit.AuditAction.REMOTE_POWER_CHANGE_REQUEST;
import static com.openframe.data.document.audit.AuditAction.REMOTE_TUNNEL_BROWSER_END;
import static com.openframe.data.document.audit.AuditAction.REMOTE_TUNNEL_REQUEST;
import static com.openframe.data.document.audit.AuditAction.TOOL_ENDPOINT_REFUSE;
import static com.openframe.data.document.audit.AuditAction.TOOL_PROXY_CALL_RUN;
import static com.openframe.data.document.audit.AuditAction.TOOL_WS_SESSION_START;
import static com.openframe.data.document.audit.AuditOutcome.FAILURE;
import static com.openframe.data.document.audit.AuditOutcome.REFUSED;
import static com.openframe.data.document.audit.AuditOutcome.SUCCESS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.InstanceOfAssertFactories.MAP;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GatewayAuditTest {

    private static final JsonMapper JSON = new JsonMapper();
    private static final String TENANT_ID = "tenant-1";
    private static final String CLIENT_IP = "203.0.113.24";
    private static final String DEVICES_ENDPOINT = "GET /api/v1/devices";
    private static final String POLICY_PATH = "/api/v1/fleet/policies/7";
    private static final String POLICY_READ_PATH = "/api/latest/fleet/policies/7";
    private static final String POLICY_DEVICES_PATH = "/api/v1/fleet/policies/7/hosts";
    private static final String SYNC_PATH = "/api/v1/fleet/hosts/42/refetch";
    private static final String RELAY_PATH = "/ws/tools/meshcentral-server/meshrelay.ashx";
    private static final String NODE_ID = "node//abc";
    private static final IntegratedTool FLEET =
            IntegratedTool.builder().id("tool-1").key("fleetmdm-server").name("Fleet").build();
    private static final IntegratedTool MESH =
            IntegratedTool.builder().id("tool-2").key("meshcentral-server").name("MeshCentral").build();
    private static final ApiKey CI_KEY = ApiKey.builder().keyId("ak_1").name("CI key").tenantId("tenant-2")
            .userId("user-7").build();

    @Mock private ReactiveAuditRecorder auditRecorder;
    @Mock private ReactiveToolConnectionRepository toolConnectionRepository;
    @Mock private ReactiveMachineRepository machineRepository;
    @Mock private ObjectProvider<ActiveRemoteSessionLookup> remoteSessionLookup;
    @Mock private ActiveRemoteSessionLookup sessionLookup;
    @Mock private Function<String, Mono<ResponseEntity<String>>> read;
    @Mock private Supplier<ResponseEntity<String>> work;

    @Captor private ArgumentCaptor<AuditEntry> entry;
    @Captor private ArgumentCaptor<Mono<List<AuditEntry>>> entries;

    @InjectMocks private GatewayAudit gatewayAudit;

    private final PublisherProbe<Void> recorded = PublisherProbe.empty();
    private String domainOfTheRecord;

    @Test
    void recordInvalidTokenRefused_tokenWithReadableClaims_namesTheClaimedUserAndDevice() {
        // setup
        ServerHttpRequest request = devicesRequest();
        JWTClaimsSet claims =
                new JWTClaimsSet.Builder().claim("userId", "user-1").claim("machine_id", "machine-1").build();
        recordedOnceFor(request, AuditActor.system(), CLIENT_IP);

        // execution
        gatewayAudit.recordInvalidTokenRefused(request, new PlainJWT(claims).serialize(), "Invalid signature").block();

        // verifications
        assertThat(recordedEntry()).returns(AUTH_TOKEN_FAIL, AuditEntry::getAction)
                .returns(REFUSED, AuditEntry::getOutcome).returns(DEVICES_ENDPOINT, AuditEntry::getTargetId)
                .returns("The access token is not valid", AuditEntry::getReason)
                .extracting(AuditEntry::getDetails, MAP).containsEntry("claimedUserId", "user-1")
                .containsEntry("claimedMachineId", "machine-1").containsEntry("reason", "Invalid signature");
    }

    @ParameterizedTest
    @CsvSource({
            "Invalid issuer https://other.example/tenant-2, Invalid issuer",
            "Unsupported algorithm of none                , Unsupported algorithm"
    })
    void recordInvalidTokenRefused_failedCheckQuotesTheToken_isStoredWithoutTheQuote(String failedCheck,
                                                                                     String stored) {
        // setup
        ServerHttpRequest request = devicesRequest();
        recordedOnceFor(request, AuditActor.system(), CLIENT_IP);

        // execution
        gatewayAudit.recordInvalidTokenRefused(request, "garbage", failedCheck).block();

        // verifications
        assertThat(recordedEntry().getDetails()).isEqualTo(Map.of("reason", stored));
    }

    @Test
    void recordAccessRefused_probeOfTheSharedGateway_namesThePathTheCallerAskedFor() {
        // setup
        ServerHttpRequest request = MockServerHttpRequest.get("/internal/authz/probe")
                .header("X-Probed-Path", "/ws/nats").build();
        recordedOnceBy(request, "GET /ws/nats:null");

        // execution
        gatewayAudit.recordAccessRefused(request).block();

        // verifications
        assertThat(recordedEntry()).returns(AUTH_ACCESS_REFUSE, AuditEntry::getAction)
                .returns(REFUSED, AuditEntry::getOutcome)
                .returns("The role does not allow this request", AuditEntry::getReason)
                .returns("GET /ws/nats", AuditEntry::getTargetName);
    }

    @Test
    void recordAccessRefused_remoteConnection_isStoredForEachDevice() {
        // setup
        ServerHttpRequest request = tunnelRequest();
        recordedOnceBy(request, "GET " + RELAY_PATH + ":" + NODE_ID);

        // execution
        gatewayAudit.recordAccessRefused(request).block();

        // verifications
        assertThat(recordedEntry()).returns("GET " + RELAY_PATH, AuditEntry::getTargetId)
                .extracting(AuditEntry::getDetails, MAP).containsEntry("toolNodeId", NODE_ID);
    }

    @Test
    void refusedRequestEvent_installerDownloadLink_hidesTheTokenOfTheLink() {
        // setup
        ServerHttpRequest request =
                MockServerHttpRequest.get("/api/installer/file/Xq7KpL2mN9vR4tYw8ZcB1dFg6HjS3aEu/info").build();

        // execution
        AuditEntry refused = GatewayAudit.refusedRequestEvent(AUTH_ACCESS_REFUSE, "Refused", request).build();

        // verifications
        assertThat(refused).returns("GET /api/installer/file/***/info", AuditEntry::getTargetId)
                .returns("GET /api/installer/file/***/info", AuditEntry::getTargetName);
    }

    @Test
    void recordVerifiedTokenRefused_revokedToken_isRecordedForTheTokensOwnerWithTheReason() {
        // setup
        ServerHttpRequest request = devicesRequest();
        Jwt token = Jwt.withTokenValue("token").header("alg", "RS256").subject("anna@acme.com").build();
        RevokedTokenException refusal = new RevokedTokenException(token, "The device is deleted");
        when(auditRecorder.recordOnce(entry.capture(), eq(request), eq(token), eq("The device is deleted")))
                .thenReturn(recorded.mono());

        // execution
        gatewayAudit.recordVerifiedTokenRefused(request, refusal).block();

        // verifications
        assertThat(recordedEntry()).returns(AUTH_TOKEN_FAIL, AuditEntry::getAction)
                .returns("The device is deleted", AuditEntry::getReason);
    }

    @Test
    void recordApiKeyRefused_keyOfAnotherTenant_isStoredInTheTenantOfTheKey() {
        // setup
        ServerHttpRequest request = devicesRequest();
        ApiKeyValidationResult result =
                ApiKeyValidationResult.invalid("API key not found", "The request was sent to another tenant", CI_KEY);
        recordedOnceFor(request, AuditActor.system(), "ak_1:The request was sent to another tenant:203.0.113.24");

        // execution
        gatewayAudit.recordApiKeyRefused(request, result).block();

        // verifications
        Map<String, Object> details = Map.of(
                "userId", "user-7",
                "method", "GET",
                "path", "/api/v1/devices");
        assertThat(recordedEntry()).returns(REFUSED, AuditEntry::getOutcome)
                .returns("The request was sent to another tenant", AuditEntry::getReason)
                .returns("tenant-2", AuditEntry::getTenantId).returns("CI key", AuditEntry::getTargetName)
                .returns(details, AuditEntry::getDetails);
    }

    @Test
    void recordApiKeyRefused_unknownKey_isRecordedOncePerIpAddress() {
        // setup
        ServerHttpRequest request = devicesRequest();
        ApiKeyValidationResult result = ApiKeyValidationResult.invalid("API key not found", "ak_guess");
        recordedOnceFor(request, AuditActor.system(), CLIENT_IP);

        // execution
        gatewayAudit.recordApiKeyRefused(request, result).block();

        // verifications
        assertThat(recordedEntry()).returns(API_KEY_AUTH_FAIL, AuditEntry::getAction)
                .returns("ak_guess", AuditEntry::getTargetId).returns(null, AuditEntry::getTenantId);
    }

    @ParameterizedTest
    @CsvSource({
            "3000, false, 30000, false, requestsPerMinute, 100",
            "3001, true,  30000, false, requestsPerHour,   3000",
            "3001, true,  30001, true,  requestsPerDay,    30000"
    })
    void recordRateLimitExceeded_limitedKey_isRecordedForTheKeyWithTheLongestLimitReached(
            int hourRequests, boolean hour, int dayRequests, boolean day, String metric, int limit) {
        // setup
        ServerHttpRequest request = devicesRequest();
        RateLimitStatus status =
                new RateLimitStatus("ak_1", 101, 100, hourRequests, 3000, dayRequests, 30000, true, hour, day);
        Map<String, Object> details = Map.of(
                "method", "GET",
                "path", "/api/v1/devices",
                "metric", metric,
                "limit", limit);
        recordedOnceFor(request, AuditActor.fromApiKey(CI_KEY), metric);

        // execution
        gatewayAudit.recordRateLimitExceeded(request, CI_KEY, status).block();

        // verifications
        assertThat(recordedEntry()).returns(API_KEY_RATE_LIMIT_REFUSE, AuditEntry::getAction)
                .returns(FAILURE, AuditEntry::getOutcome).returns("Too many requests", AuditEntry::getReason)
                .returns("ak_1", AuditEntry::getTargetId)
                .returns(details, AuditEntry::getDetails);
    }

    @Test
    void runToolProxyCall_policyUpdated_comparesItWithThePolicyReadBeforeTheCall() {
        // setup
        when(read.apply(POLICY_READ_PATH)).thenReturn(Mono.just(policyNamed("Firewall")));
        when(work.get()).thenReturn(policyNamed("Firewall on"));

        // execution
        ResponseEntity<String> answer = renamePolicy(Mono.fromSupplier(work));

        // verifications
        assertThat(answer).isEqualTo(policyNamed("Firewall on"));
        Map<String, AuditChange> changes = Map.of("name", new AuditChange("Firewall", "Firewall on"));
        assertThat(recordedEntries()).extracting(AuditEntry::getAction, AuditEntry::getChanges)
                .containsExactly(tuple(FLEET_POLICY_UPDATE, changes));
        InOrder inOrder = inOrder(read, work);
        inOrder.verify(read).apply(POLICY_READ_PATH);
        inOrder.verify(work).get();
    }

    @Test
    void runToolProxyCall_savedQueryRunOnALabel_namesTheQueryAndTheLabel() {
        // setup
        ServerHttpRequest request =
                MockServerHttpRequest.post("/tools/fleetmdm-server/api/v1/fleet/queries/run").build();
        ResponseEntity<String> query =
                ResponseEntity.ok("{\"query\":{\"name\":\"Uptime\",\"query\":\"SELECT saved\"}}");
        ResponseEntity<String> label = ResponseEntity.ok("{\"label\":{\"name\":\"All Hosts\"}}");
        when(read.apply("/api/latest/fleet/queries/5")).thenReturn(Mono.just(query));
        when(read.apply("/api/latest/fleet/labels/6")).thenReturn(Mono.just(label));
        auditIsOn();
        entriesAreRecorded(request);

        // execution
        gatewayAudit.runToolProxyCall(FLEET, request, "/api/v1/fleet/queries/run",
                "{\"query_id\":5,\"selected\":{\"labels\":[6]}}", read, Mono.just(ResponseEntity.ok("{}"))).block();

        // verifications
        Map<String, Object> details = Map.of(
                "name", "Uptime",
                "query", "SELECT saved",
                "label", List.of("All Hosts"));
        assertThat(recordedEntries()).extracting(AuditEntry::getDetails).containsExactly(details);
    }

    @Test
    void runToolProxyCall_policyCannotBeReadBefore_isStillRecordedAndAnswered() {
        // setup
        ResponseEntity<String> failedRead =
                ResponseEntity.status(500).body("An error occurred while processing the proxy request");
        ResponseEntity<String> updated = policyNamed("Firewall on");
        when(read.apply(POLICY_READ_PATH)).thenReturn(Mono.just(failedRead));

        // execution
        ResponseEntity<String> answer = renamePolicy(Mono.just(updated));

        // verifications
        assertThat(answer).isSameAs(updated);
        assertThat(recordedEntries()).extracting(AuditEntry::getOutcome, AuditEntry::getChanges)
                .containsExactly(tuple(SUCCESS, null));
    }

    @Test
    void runToolProxyCall_policySetOnTwoDevices_namesThem() {
        // setup
        ServerHttpRequest request = MockServerHttpRequest.put("/tools/fleetmdm-server" + POLICY_DEVICES_PATH).build();
        when(read.apply(POLICY_READ_PATH)).thenReturn(Mono.just(policyNamed("Firewall")));
        auditIsOn();
        connectionsOf(request, ToolType.FLEET_MDM, List.of("1", "2"),
                connection("1", "machine-1"), connection("2", "machine-2"));
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT_ID),
                argThat(machineIds -> Set.copyOf(machineIds).equals(Set.of("machine-1", "machine-2")))))
                .thenReturn(Flux.just(device("machine-1", "LAPTOP-7F3A"), device("machine-2", "SRV-DB")));
        entriesAreRecorded(request);

        // execution
        gatewayAudit.runToolProxyCall(FLEET, request, POLICY_DEVICES_PATH, "{\"host_ids\":[1,2]}", read,
                Mono.just(ResponseEntity.ok("{}"))).block();

        // verifications
        assertThat(recordedDeviceEntry()).extracting(AuditEntry::getDetails, MAP)
                .containsEntry("addedNames", List.of("LAPTOP-7F3A", "SRV-DB"));
    }

    @Test
    void runToolProxyCall_callerLeavesBeforeTheToolAnswers_isStillRecorded() {
        // setup
        ServerHttpRequest request = syncRequest();
        Sinks.One<ResponseEntity<String>> toolAnswer = Sinks.one();
        auditIsOn();
        connectionsOf(request, ToolType.FLEET_MDM, List.of("42"), connection("42", "machine-1"));
        entriesAreRecorded(request);

        // execution
        syncDevice(request, toolAnswer.asMono()).subscribe().dispose();
        toolAnswer.tryEmitValue(ResponseEntity.ok("{}"));

        // verifications
        assertThat(recordedEntries()).extracting(AuditEntry::getDeviceId).containsExactly("machine-1");
    }

    @Test
    void runToolProxyCall_deviceIsFoundLater_answersAtOnceAndIsStillRecorded() {
        // setup
        ServerHttpRequest request = syncRequest();
        ResponseEntity<String> toolAnswer = ResponseEntity.ok("{}");
        Sinks.Many<ToolConnection> found = Sinks.many().unicast().onBackpressureBuffer();
        auditIsOn();
        connectionsComeFrom(request, ToolType.FLEET_MDM, List.of("42"), found.asFlux());
        entriesAreRecorded(request);

        // execution
        ResponseEntity<String> answer = syncDevice(request, Mono.just(toolAnswer)).block(Duration.ofSeconds(5));
        found.tryEmitNext(connection("42", "machine-1"));
        found.tryEmitComplete();

        // verifications
        assertThat(answer).isSameAs(toolAnswer);
        assertThat(recordedEntries()).extracting(AuditEntry::getDeviceId).containsExactly("machine-1");
    }

    @Test
    void runToolProxyCall_change_isRecordedInTheContextOfTheRequest() {
        // setup
        ServerHttpRequest request = syncRequest();
        auditIsOn();
        when(auditRecorder.recordAll(entries.capture(), eq(request)))
                .thenReturn(Mono.deferContextual(this::keepDomain));

        // execution
        syncDevice(request, Mono.just(ResponseEntity.ok("{}"))).contextWrite(Context.of("sharedDomain", "qa")).block();

        // verifications
        assertThat(domainOfTheRecord).isEqualTo("qa");
    }

    @Test
    void runToolProxyCall_auditOff_onlyMakesTheCall() {
        // setup
        ServerHttpRequest request = syncRequest();
        Mono<ResponseEntity<String>> toolCall = Mono.just(ResponseEntity.ok("{}"));
        when(auditRecorder.isEnabled()).thenReturn(false);

        // execution
        Mono<ResponseEntity<String>> answered = syncDevice(request, toolCall);

        // verifications
        assertThat(answered).isSameAs(toolCall);
    }

    @Test
    void runToolProxyCall_anotherToolRefusesTheCall_leavesOutTheTextOfTheTool() {
        // setup
        ServerHttpRequest request = loginRequest();
        String body = "{\"errors\":[{\"name\":\"base\",\"reason\":\"text of the tool\"}]}";
        ResponseEntity<String> refused = ResponseEntity.status(403).body(body);
        auditIsOn();
        entryIsRecorded(request);

        // execution
        gatewayAudit.runToolProxyCall(MESH, request, "/login", "{}", read, Mono.just(refused)).block();

        // verifications
        assertThat(recordedEntry()).returns(TOOL_PROXY_CALL_RUN, AuditEntry::getAction)
                .returns(REFUSED, AuditEntry::getOutcome).returns(null, AuditEntry::getReason)
                .returns("tool-2", AuditEntry::getTargetId)
                .returns(endpointDetails("POST", "/login"), AuditEntry::getDetails);
    }

    @Test
    void runToolProxyCall_anotherToolFails_isAFailureWithOurReason() {
        // setup
        ServerHttpRequest request = loginRequest();
        ResponseEntity<String> failed = ResponseEntity.status(502).body("{\"message\":\"text of the tool\"}");
        auditIsOn();
        entryIsRecorded(request);

        // execution
        gatewayAudit.runToolProxyCall(MESH, request, "/login", "{}", read, Mono.just(failed)).block();

        // verifications
        assertThat(recordedEntry()).returns(FAILURE, AuditEntry::getOutcome)
                .returns("Something went wrong", AuditEntry::getReason);
    }

    @Test
    void recordToolEndpointRefused_blockedEndpoint_isRecordedOncePerEndpoint() {
        // setup
        ServerHttpRequest request =
                MockServerHttpRequest.delete("/tools/fleetmdm-server/api/v1/fleet/hosts/42").build();
        recordedOnceBy(request, "DELETE /api/v1/fleet/hosts/42");

        // execution
        gatewayAudit.recordToolEndpointRefused(FLEET, request, "/api/v1/fleet/hosts/42").block();

        // verifications
        assertThat(recordedEntry()).returns(TOOL_ENDPOINT_REFUSE, AuditEntry::getAction)
                .returns(REFUSED, AuditEntry::getOutcome)
                .returns("This endpoint of the tool is not allowed", AuditEntry::getReason)
                .returns("Fleet", AuditEntry::getTargetName)
                .returns(endpointDetails("DELETE", "/api/v1/fleet/hosts/42"), AuditEntry::getDetails);
    }

    @Test
    void recordToolEndpointRefused_requestSentWithoutASignIn_isNotRecorded() {
        // setup
        ServerHttpRequest request =
                MockServerHttpRequest.options("/tools/fleetmdm-server/api/v1/fleet/hosts/42").build();

        // execution
        gatewayAudit.recordToolEndpointRefused(FLEET, request, "/api/v1/fleet/hosts/42").block();

        // verifications
        verifyNoInteractions(auditRecorder);
    }

    @Test
    void recordToolSessionStart_socketOfATool_namesTheTool() {
        // setup
        ServerHttpRequest request = MockServerHttpRequest.get("/ws/tools/meshcentral-server/devicefile.ashx").build();
        entryIsRecorded(request);

        // execution
        gatewayAudit.recordToolSessionStart(MESH, request).block();

        // verifications
        assertThat(recordedEntry()).returns(TOOL_WS_SESSION_START, AuditEntry::getAction)
                .returns(SUCCESS, AuditEntry::getOutcome)
                .returns("tool-2", AuditEntry::getTargetId).returns("MeshCentral", AuditEntry::getTargetName)
                .returns(Map.of("path", "/ws/tools/meshcentral-server/devicefile.ashx"), AuditEntry::getDetails);
    }

    @ParameterizedTest
    @CsvSource({"1, terminal", "2, desktop", "5, files", "6, terminal", "8, terminal", "9, terminal", "7, relay",
            ", relay"})
    void recordStart_relayProtocol_namesTheKindOfTheTunnel(String protocol, String kind) {
        // setup
        ServerHttpRequest request = MockServerHttpRequest.get(RELAY_PATH).queryParam("p", protocol).build();
        entriesAreRecorded(request);

        // execution
        gatewayAudit.newTunnelAudit(request).recordStart().block();

        // verifications
        assertThat(recordedDeviceEntry().getDetails()).containsEntry("kind", kind);
    }

    @ParameterizedTest
    @CsvSource({
            "p=1&tcpport=3389&tcpaddr=10.0.0.5, tcp_forward, 10.0.0.5:3389",
            "tcpport=22,                        tcp_forward, 127.0.0.1:22",
            "udpport=53,                        udp_forward, 127.0.0.1:53"
    })
    void recordStart_portForward_namesTheProtocolAndTheTarget(String query, String kind, String target) {
        // setup
        ServerHttpRequest request = MockServerHttpRequest.get(RELAY_PATH + "?" + query).build();
        entriesAreRecorded(request);

        // execution
        gatewayAudit.newTunnelAudit(request).recordStart().block();

        // verifications
        assertThat(recordedDeviceEntry().getDetails()).containsEntry("kind", kind).containsEntry("to", target);
    }

    @Test
    void recordStart_desktopOpenedToWatch_isAWatchTunnel() {
        // setup
        ServerHttpRequest request =
                MockServerHttpRequest.get(RELAY_PATH + "?p=2").header("x-openframe-viewer", "1").build();
        entriesAreRecorded(request);

        // execution
        gatewayAudit.newTunnelAudit(request).recordStart().block();

        // verifications
        assertThat(recordedDeviceEntry().getDetails()).containsEntry("kind", "desktop_watch");
    }

    @Test
    void recordStart_deviceUnknown_keepsTheNodeId() {
        // setup
        ServerHttpRequest request = tunnelRequest();
        connectionsOf(request, ToolType.MESHCENTRAL, List.of(NODE_ID));
        entriesAreRecorded(request);

        // execution
        gatewayAudit.newTunnelAudit(request).recordStart().block();

        // verifications
        assertThat(recordedDeviceEntry()).returns(null, AuditEntry::getDeviceId)
                .extracting(AuditEntry::getDetails, MAP).containsEntry("toolNodeId", NODE_ID);
    }

    @Test
    void recordStart_noActiveRemoteSession_isStillRecordedForTheDevice() {
        // setup
        ServerHttpRequest request = tunnelRequest();
        connectionsOf(request, ToolType.MESHCENTRAL, List.of(NODE_ID), connection(NODE_ID, "machine-1"));
        activeSessionsOf(Set.of("machine-1"), Map.of());
        entriesAreRecorded(request);

        // execution
        gatewayAudit.newTunnelAudit(request).recordStart().block();

        // verifications
        assertThat(recordedDeviceEntry()).returns(REMOTE_TUNNEL_REQUEST, AuditEntry::getAction)
                .returns(SUCCESS, AuditEntry::getOutcome).returns("machine-1", AuditEntry::getTargetId)
                .returns("machine-1", AuditEntry::getDeviceId).returns(null, AuditEntry::getRemoteSessionId)
                .returns(AuditOriginTool.MESHCENTRAL, AuditEntry::getOriginTool);
    }

    @Test
    void recordStart_deviceIsFoundLater_opensTheConnectionAtOnceAndIsStillRecorded() {
        // setup
        ServerHttpRequest request = tunnelRequest();
        Sinks.Many<ToolConnection> found = Sinks.many().unicast().onBackpressureBuffer();
        connectionsComeFrom(request, ToolType.MESHCENTRAL, List.of(NODE_ID), found.asFlux());
        entriesAreRecorded(request);

        // execution
        gatewayAudit.newTunnelAudit(request).recordStart().block(Duration.ofSeconds(5));
        found.tryEmitNext(connection(NODE_ID, "machine-1"));
        found.tryEmitComplete();

        // verifications
        assertThat(recordedDeviceEntry().getDeviceId()).isEqualTo("machine-1");
    }

    @Test
    void recordEnd_openedTunnel_addsTheDurationAndTheReasonToTheDetailsOfTheStart() {
        // setup
        ServerHttpRequest request = MockServerHttpRequest.get(RELAY_PATH + "?p=2&id=relay-1").build();
        entriesAreRecorded(request);

        // execution
        gatewayAudit.newTunnelAudit(request).recordEnd(95, "Signed out").block();

        // verifications
        assertThat(recordedDeviceEntry()).returns(REMOTE_TUNNEL_BROWSER_END, AuditEntry::getAction)
                .returns(SUCCESS, AuditEntry::getOutcome).extracting(AuditEntry::getDetails, MAP)
                .containsEntry("kind", "desktop").containsEntry("relayId", "relay-1")
                .containsEntry("durationSeconds", 95L).containsEntry("closeReason", "Signed out");
    }

    @Test
    void recordEnd_remoteSessionClosedMeanwhile_keepsTheSessionTheTunnelStartedIn() {
        // setup
        ServerHttpRequest request = tunnelRequest();
        connectionsOf(request, ToolType.MESHCENTRAL, List.of(NODE_ID), connection(NODE_ID, "machine-1"));
        when(remoteSessionLookup.getIfAvailable()).thenReturn(sessionLookup);
        when(sessionLookup.sessionIdByMachineId(TENANT_ID, Set.of("machine-1")))
                .thenReturn(Mono.just(Map.of("machine-1", "session-1")), Mono.just(Map.of()));
        entriesAreRecorded(request);
        TunnelAudit tunnelAudit = gatewayAudit.newTunnelAudit(request);
        tunnelAudit.recordStart().block();

        // execution
        tunnelAudit.recordEnd(95, "Signed out").block();

        // verifications
        assertThat(recorded.subscribeCount()).isEqualTo(2);
        List<AuditEntry> startAndEnd =
                Flux.concat(entries.getAllValues()).flatMapIterable(Function.identity()).collectList().block();
        assertThat(startAndEnd).extracting(AuditEntry::getDeviceId, AuditEntry::getRemoteSessionId)
                .containsExactly(tuple("machine-1", "session-1"), tuple("machine-1", "session-1"));
    }

    @ParameterizedTest
    @CsvSource({"302, wake", "4, sleep", "3, restart", "2, shutdown", "10, 10"})
    void recordMeshCommand_powerAction_namesTheAction(int actionType, String powerAction) {
        // setup
        ServerHttpRequest request = controlRequest();
        String command = """
                {"action":"poweraction","nodeids":["node//abc"],"actiontype":%d}""".formatted(actionType);
        connectionsOf(request, ToolType.MESHCENTRAL, List.of(NODE_ID));
        entriesAreRecorded(request);

        // execution
        gatewayAudit.recordMeshCommand(request, json(command)).block();

        // verifications
        Map<String, Object> details = Map.of(
                "powerAction", powerAction,
                "toolNodeId", NODE_ID);
        assertThat(recordedEntries()).extracting(AuditEntry::getDetails).containsExactly(details);
    }

    @Test
    void recordMeshCommand_powerActionOnTwoDevices_isOneEventPerDeviceWithItsSession() {
        // setup
        ServerHttpRequest request = controlRequest();
        JsonNode command = json("""
                {"action":"poweraction","nodeids":["node//abc","node//def"],"actiontype":3}""");
        connectionsOf(request, ToolType.MESHCENTRAL, List.of(NODE_ID, "node//def"),
                connection("node//def", "machine-2"), connection(NODE_ID, "machine-1"));
        activeSessionsOf(Set.of("machine-1", "machine-2"), Map.of("machine-2", "session-2"));
        entriesAreRecorded(request);

        // execution
        gatewayAudit.recordMeshCommand(request, command).block();

        // verifications
        assertThat(recordedEntries())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getDeviceId,
                        AuditEntry::getRemoteSessionId)
                .containsExactly(tuple(REMOTE_POWER_CHANGE_REQUEST, SUCCESS, "machine-1", null),
                        tuple(REMOTE_POWER_CHANGE_REQUEST, SUCCESS, "machine-2", "session-2"));
    }

    @Test
    void recordMeshCommand_clipboardSet_keepsTheSizeOfTheTextInBytes() {
        // setup
        ServerHttpRequest request = controlRequest();
        JsonNode command = json("""
                {"action":"msg","type":"setclip","nodeid":"node//abc","data":"zażółć"}""");
        connectionsOf(request, ToolType.MESHCENTRAL, List.of(NODE_ID));
        entriesAreRecorded(request);

        // execution
        gatewayAudit.recordMeshCommand(request, command).block();

        // verifications
        assertThat(recordedDeviceEntry()).returns(REMOTE_CLIPBOARD_SET_REQUEST, AuditEntry::getAction)
                .returns(SUCCESS, AuditEntry::getOutcome).extracting(AuditEntry::getDetails, MAP)
                .containsEntry("byteCount", 10).doesNotContainValue("zażółć");
    }

    @Test
    void recordMeshCommand_clipboardRead_isRecordedForItsDevice() {
        // setup
        ServerHttpRequest request = controlRequest();
        JsonNode command = json("{\"action\":\"msg\",\"type\":\"getclip\",\"nodeid\":\"node//abc\"}");
        connectionsOf(request, ToolType.MESHCENTRAL, List.of(NODE_ID), connection(NODE_ID, "machine-1"));
        activeSessionsOf(Set.of("machine-1"), Map.of("machine-1", "session-1"));
        entriesAreRecorded(request);

        // execution
        gatewayAudit.recordMeshCommand(request, command).block();

        // verifications
        assertThat(recordedDeviceEntry()).returns(REMOTE_CLIPBOARD_VIEW_REQUEST, AuditEntry::getAction)
                .returns(SUCCESS, AuditEntry::getOutcome).returns("machine-1", AuditEntry::getDeviceId)
                .returns("session-1", AuditEntry::getRemoteSessionId);
    }

    @Test
    void recordMeshCommand_deviceIsFoundLater_passesTheCommandAtOnceAndIsStillRecorded() {
        // setup
        ServerHttpRequest request = controlRequest();
        JsonNode command = json("{\"action\":\"poweraction\",\"nodeids\":[\"node//abc\"],\"actiontype\":3}");
        Sinks.Many<ToolConnection> found = Sinks.many().unicast().onBackpressureBuffer();
        connectionsComeFrom(request, ToolType.MESHCENTRAL, List.of(NODE_ID), found.asFlux());
        entriesAreRecorded(request);

        // execution
        gatewayAudit.recordMeshCommand(request, command).block(Duration.ofSeconds(5));
        found.tryEmitNext(connection(NODE_ID, "machine-1"));
        found.tryEmitComplete();

        // verifications
        assertThat(recordedEntries()).extracting(AuditEntry::getDeviceId).containsExactly("machine-1");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"action\":\"ping\"}",
            "{\"action\":\"msg\",\"type\":\"tunnel\"}",
            "{\"action\":\"msg\"}"
    })
    void recordMeshCommand_commandWithoutAnEvent_isNotRecorded(String command) {
        // execution
        gatewayAudit.recordMeshCommand(controlRequest(), json(command)).block();

        // verifications
        verifyNoInteractions(auditRecorder);
    }

    @Test
    void recordMeshCommand_eventIsNotStored_neverReadsTheDevice() {
        // setup
        ServerHttpRequest request = controlRequest();
        JsonNode command = json("{\"action\":\"msg\",\"type\":\"getclip\",\"nodeid\":\"node//abc\"}");
        PublisherProbe<ToolConnection> deviceRead = PublisherProbe.empty();
        connectionsComeFrom(request, ToolType.MESHCENTRAL, List.of(NODE_ID), deviceRead.flux());
        entriesAreRecorded(request);

        // execution
        gatewayAudit.recordMeshCommand(request, command).block();

        // verifications
        deviceRead.assertWasNotSubscribed();
    }

    @Test
    void recordCommandRefused_commandNamingSeveralDevices_isOneEventPerDevice() {
        // setup
        ServerHttpRequest request = controlRequest();
        JsonNode command = json("""
                {"action":"runcommands","nodeid":"node//abc","nodeids":["node//abc","node//def"]}""");
        connectionsOf(request, ToolType.MESHCENTRAL, List.of(NODE_ID, "node//def"), connection(NODE_ID, "machine-1"));
        entriesAreRecordedOnce(request, "runcommands:node//abc,node//def");

        // execution
        gatewayAudit.recordCommandRefused(request, command).block();

        // verifications
        assertThat(recordedEntries())
                .extracting(AuditEntry::getDeviceId, refused -> refused.getDetails().get("toolNodeId"))
                .containsExactly(tuple("machine-1", null), tuple(null, "node//def"));
    }

    @Test
    void recordCommandRefused_repeatedCommand_neverReadsTheDevice() {
        // setup
        ServerHttpRequest request = controlRequest();
        PublisherProbe<ToolConnection> deviceRead = PublisherProbe.empty();
        connectionsComeFrom(request, ToolType.MESHCENTRAL, List.of(NODE_ID), deviceRead.flux());
        entriesAreRecordedOnce(request, "runcommands:node//abc");

        // execution
        gatewayAudit.recordCommandRefused(request, json("{\"action\":\"runcommands\",\"nodeid\":\"node//abc\"}"))
                .block();

        // verifications
        deviceRead.assertWasNotSubscribed();
    }

    @Test
    void recordCommandRefused_commandWithoutADevice_isStillRecorded() {
        // setup
        ServerHttpRequest request = controlRequest();
        entriesAreRecordedOnce(request, "serverconsole:");

        // execution
        gatewayAudit.recordCommandRefused(request, json("{\"action\":\"serverconsole\"}")).block();

        // verifications
        assertThat(entry.getValue()).returns(REMOTE_CONTROL_COMMAND_REFUSE, AuditEntry::getAction)
                .returns(REFUSED, AuditEntry::getOutcome);
        assertThat(recordedEntries()).singleElement()
                .returns(REMOTE_CONTROL_COMMAND_REFUSE, AuditEntry::getAction)
                .returns(REFUSED, AuditEntry::getOutcome)
                .returns("This remote control command is not allowed", AuditEntry::getReason)
                .extracting(AuditEntry::getDetails, MAP).containsEntry("command", "serverconsole");
    }

    private ResponseEntity<String> renamePolicy(Mono<ResponseEntity<String>> toolCall) {
        ServerHttpRequest request = MockServerHttpRequest.patch("/tools/fleetmdm-server" + POLICY_PATH).build();
        auditIsOn();
        entriesAreRecorded(request);
        return gatewayAudit.runToolProxyCall(FLEET, request, POLICY_PATH, "{\"name\":\"Firewall on\"}", read, toolCall)
                .block();
    }

    private Mono<ResponseEntity<String>> syncDevice(ServerHttpRequest request, Mono<ResponseEntity<String>> toolCall) {
        return gatewayAudit.runToolProxyCall(FLEET, request, SYNC_PATH, null, _ -> Mono.empty(), toolCall);
    }

    private void auditIsOn() {
        when(auditRecorder.isEnabled()).thenReturn(true);
    }

    private void entryIsRecorded(ServerHttpRequest request) {
        when(auditRecorder.record(entry.capture(), eq(request))).thenReturn(recorded.mono());
    }

    private void recordedOnceBy(ServerHttpRequest request, String repeatKey) {
        when(auditRecorder.recordOnce(entry.capture(), eq(request), eq(repeatKey))).thenReturn(recorded.mono());
    }

    private void entriesAreRecordedOnce(ServerHttpRequest request, String repeatKey) {
        when(auditRecorder.recordAllOnce(entry.capture(), eq(request), eq(repeatKey), entries.capture()))
                .thenReturn(recorded.mono());
    }

    private void recordedOnceFor(ServerHttpRequest request, AuditActor actor, String repeatKey) {
        when(auditRecorder.recordOnce(entry.capture(), eq(request), eq(actor), eq(repeatKey)))
                .thenReturn(recorded.mono());
    }

    private void entriesAreRecorded(ServerHttpRequest request) {
        when(auditRecorder.recordAll(entries.capture(), eq(request))).thenReturn(recorded.mono());
    }

    private Mono<Void> keepDomain(ContextView context) {
        domainOfTheRecord = context.get("sharedDomain");
        return Mono.empty();
    }

    private AuditEntry recordedEntry() {
        assertThat(recorded.wasSubscribed()).isTrue();
        return entry.getValue();
    }

    private List<AuditEntry> recordedEntries() {
        assertThat(recorded.wasSubscribed()).isTrue();
        return entries.getValue().block();
    }

    private AuditEntry recordedDeviceEntry() {
        List<AuditEntry> onlyEntry = recordedEntries();
        assertThat(onlyEntry).hasSize(1);
        return onlyEntry.getFirst();
    }

    private void connectionsOf(ServerHttpRequest request, ToolType toolType, List<String> agentToolIds,
                               ToolConnection... connections) {
        connectionsComeFrom(request, toolType, agentToolIds, Flux.fromArray(connections));
    }

    private void connectionsComeFrom(ServerHttpRequest request, ToolType toolType, List<String> agentToolIds,
                                     Flux<ToolConnection> connections) {
        when(auditRecorder.tenantIdOf(request)).thenReturn(TENANT_ID);
        when(toolConnectionRepository.findByTenantIdAndToolTypeAndAgentToolIdInOrderByConnectedAtDesc(TENANT_ID,
                toolType, agentToolIds)).thenReturn(connections);
    }

    private void activeSessionsOf(Set<String> machineIds, Map<String, String> sessionIdByMachineId) {
        when(remoteSessionLookup.getIfAvailable()).thenReturn(sessionLookup);
        when(sessionLookup.sessionIdByMachineId(TENANT_ID, machineIds)).thenReturn(Mono.just(sessionIdByMachineId));
    }

    private static ResponseEntity<String> policyNamed(String name) {
        return ResponseEntity.ok("{\"policy\":{\"name\":\"" + name + "\"}}");
    }

    private static Map<String, Object> endpointDetails(String method, String path) {
        return Map.of(
                "method", method,
                "path", path);
    }

    private static ToolConnection connection(String agentToolId, String machineId) {
        ToolConnection connection = new ToolConnection();
        connection.setAgentToolId(agentToolId);
        connection.setMachineId(machineId);
        return connection;
    }

    private static Machine device(String machineId, String hostname) {
        Machine device = new Machine();
        device.setMachineId(machineId);
        device.setHostname(hostname);
        return device;
    }

    private static ServerHttpRequest devicesRequest() {
        return MockServerHttpRequest.get("/api/v1/devices").header("X-Client-Ip", CLIENT_IP).build();
    }

    private static ServerHttpRequest syncRequest() {
        return MockServerHttpRequest.post("/tools/fleetmdm-server" + SYNC_PATH).build();
    }

    private static ServerHttpRequest loginRequest() {
        return MockServerHttpRequest.post("/tools/meshcentral-server/login").build();
    }

    private static ServerHttpRequest tunnelRequest() {
        return MockServerHttpRequest.get(RELAY_PATH + "?p=2&id=relay-1&nodeid=node//abc").build();
    }

    private static ServerHttpRequest controlRequest() {
        return MockServerHttpRequest.get("/ws/tools/meshcentral-server/control.ashx").build();
    }

    private static JsonNode json(String text) {
        return JSON.readTree(text);
    }
}
