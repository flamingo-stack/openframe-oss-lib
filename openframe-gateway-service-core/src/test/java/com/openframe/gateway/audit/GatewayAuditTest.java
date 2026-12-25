package com.openframe.gateway.audit;

import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.reactive.repository.tool.ReactiveIntegratedToolRepository;
import com.openframe.data.reactive.repository.tool.ReactiveToolConnectionRepository;
import com.openframe.gateway.audit.GatewayAudit.Tunnel;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GatewayAuditTest {

    private static final JsonMapper JSON = new JsonMapper();
    private static final String TENANT_ID = "tenant-1";
    private static final String CLIENT_IP = "203.0.113.24";
    private static final String DEVICES_ENDPOINT = "GET /api/v1/devices";
    private static final String POLICY_PATH = "/api/v1/fleet/policies/7";
    private static final String SYNC_PATH = "/api/v1/fleet/hosts/42/refetch";
    private static final String RELAY_PATH = "/ws/tools/meshcentral-server/meshrelay.ashx";
    private static final String NODE_ID = "node//abc";
    private static final IntegratedTool FLEET =
            IntegratedTool.builder().id("tool-1").key("fleetmdm-server").name("Fleet").build();
    private static final IntegratedTool MESH =
            IntegratedTool.builder().id("tool-2").key("meshcentral-server").name("MeshCentral").build();
    private static final ApiKey CI_KEY = ApiKey.builder().keyId("ak_1").name("CI key").tenantId("tenant-2")
            .userId("user-7").roles(List.of("ADMIN")).build();

    @Mock private ReactiveAuditRecorder auditRecorder;
    @Mock private ReactiveToolConnectionRepository toolConnectionRepository;
    @Mock private ReactiveIntegratedToolRepository toolRepository;
    @Mock private ObjectProvider<ActiveRemoteSessionLookup> remoteSessionLookup;
    @Mock private ActiveRemoteSessionLookup sessionLookup;
    @Mock private Function<String, Mono<ResponseEntity<String>>> read;
    @Mock private Supplier<ResponseEntity<String>> work;

    @Captor private ArgumentCaptor<AuditEntry> entry;
    @Captor private ArgumentCaptor<List<AuditEntry>> entries;

    @InjectMocks private GatewayAudit gatewayAudit;

    @Test
    void recordTokenRefused_tokenWithReadableClaims_namesTheClaimedUserAndDevice() {
        // setup
        ServerHttpRequest request = devicesRequest();
        JWTClaimsSet claims = new JWTClaimsSet.Builder().claim("userId", "user-1").claim("machine_id", "machine-1").build();

        // execution
        gatewayAudit.recordTokenRefused(request, new PlainJWT(claims).serialize());

        // verifications
        verify(auditRecorder).recordOnce(entry.capture(), eq(request), eq(AuditActor.system()), eq(CLIENT_IP));
        assertThat(entry.getValue()).returns(AUTH_TOKEN_FAIL, AuditEntry::getAction)
                .returns(REFUSED, AuditEntry::getOutcome).returns(DEVICES_ENDPOINT, AuditEntry::getTargetId)
                .returns("The access token is not valid", AuditEntry::getReason);
        assertThat(entry.getValue().getDetails()).containsEntry("claimedUserId", "user-1")
                .containsEntry("claimedMachineId", "machine-1");
    }

    @Test
    void recordTokenRefused_unreadableToken_isStillRecorded() {
        // setup
        ServerHttpRequest request = devicesRequest();

        // execution
        gatewayAudit.recordTokenRefused(request, "garbage");

        // verifications
        verify(auditRecorder).recordOnce(entry.capture(), eq(request), eq(AuditActor.system()), eq(CLIENT_IP));
        assertThat(entry.getValue().getDetails()).isEmpty();
    }

    @Test
    void recordAccessRefused_probeOfTheSharedGateway_namesThePathTheCallerAskedFor() {
        // setup
        ServerHttpRequest request = MockServerHttpRequest.get("/internal/authz/probe")
                .header("X-Probed-Path", "/ws/nats").build();

        // execution
        gatewayAudit.recordAccessRefused(request);

        // verifications
        verify(auditRecorder).recordOnce(entry.capture(), eq(request), eq("GET /ws/nats"));
        assertThat(entry.getValue()).returns(AUTH_ACCESS_REFUSE, AuditEntry::getAction)
                .returns(REFUSED, AuditEntry::getOutcome)
                .returns("The role does not allow this request", AuditEntry::getReason)
                .returns("GET /ws/nats", AuditEntry::getTargetName);
    }

    @Test
    void recordAccessRefused_callerSendsTheProbeHeaderItself_namesTheRealPath() {
        // setup
        ServerHttpRequest request = MockServerHttpRequest.get("/api/v1/devices")
                .header("X-Probed-Path", "/ws/nats").build();

        // execution
        gatewayAudit.recordAccessRefused(request);

        // verifications
        verify(auditRecorder).recordOnce(entry.capture(), eq(request), eq(DEVICES_ENDPOINT));
        assertThat(entry.getValue().getTargetId()).isEqualTo(DEVICES_ENDPOINT);
    }

    @Test
    void recordVerifiedTokenRefused_revokedToken_isRecordedForTheTokensOwnerWithTheReason() {
        // setup
        ServerHttpRequest request = devicesRequest();
        Jwt token = Jwt.withTokenValue("token").header("alg", "RS256").subject("anna@acme.com").build();
        RevokedTokenException refusal = new RevokedTokenException(token, "The device is deleted");

        // execution
        gatewayAudit.recordVerifiedTokenRefused(request, refusal);

        // verifications
        verify(auditRecorder).recordOnce(entry.capture(), eq(request), eq(token), eq("The device is deleted"));
        assertThat(entry.getValue()).returns(AUTH_TOKEN_FAIL, AuditEntry::getAction)
                .returns("The device is deleted", AuditEntry::getReason);
    }

    @Test
    void recordApiKeyRefused_keyOfAnotherTenant_isStoredInTheTenantOfTheKey() {
        // setup
        ServerHttpRequest request = devicesRequest();
        ApiKeyValidationResult result =
                ApiKeyValidationResult.refused("API key not found", "The API key belongs to another tenant", CI_KEY);

        // execution
        gatewayAudit.recordApiKeyRefused(request, result);

        // verifications
        verify(auditRecorder).recordOnce(entry.capture(), eq(request), eq(AuditActor.system()),
                eq("ak_1:The API key belongs to another tenant:203.0.113.24"));
        Map<String, Object> details = Map.of(
                "userId", "user-7",
                "method", "GET",
                "path", "/api/v1/devices");
        assertThat(entry.getValue()).returns(REFUSED, AuditEntry::getOutcome)
                .returns("The API key belongs to another tenant", AuditEntry::getReason)
                .returns("tenant-2", AuditEntry::getTenantId).returns("CI key", AuditEntry::getTargetName)
                .returns(details, AuditEntry::getDetails);
    }

    @Test
    void recordApiKeyRefused_unknownKey_isRecordedOncePerIpAddress() {
        // setup
        ServerHttpRequest request = devicesRequest();
        ApiKeyValidationResult result = ApiKeyValidationResult.invalid("API key not found", "ak_guess", null);

        // execution
        gatewayAudit.recordApiKeyRefused(request, result);

        // verifications
        verify(auditRecorder).recordOnce(entry.capture(), eq(request), eq(AuditActor.system()), eq(CLIENT_IP));
        assertThat(entry.getValue()).returns(API_KEY_AUTH_FAIL, AuditEntry::getAction)
                .returns("ak_guess", AuditEntry::getTargetId).returns(null, AuditEntry::getTenantId);
    }

    @Test
    void recordApiKeyRefused_checkItselfFailed_isAFailure() {
        // setup
        ServerHttpRequest request = devicesRequest();
        ApiKeyValidationResult result = ApiKeyValidationResult.invalid("Internal validation error", "ak_1", null);

        // execution
        gatewayAudit.recordApiKeyRefused(request, result);

        // verifications
        verify(auditRecorder).recordOnce(entry.capture(), eq(request), eq(AuditActor.system()), eq(CLIENT_IP));
        assertThat(entry.getValue()).returns(FAILURE, AuditEntry::getOutcome)
                .returns("Something went wrong", AuditEntry::getReason);
    }

    @Test
    void recordRateLimitExceeded_limitedKey_isRecordedForTheKeyAndItsOwner() {
        // setup
        ServerHttpRequest request = devicesRequest();

        // execution
        gatewayAudit.recordRateLimitExceeded(request, CI_KEY);

        // verifications
        AuditActor key = AuditActor.fromApiKey("ak_1", "CI key", List.of("ADMIN"), "tenant-2", "user-7");
        verify(auditRecorder).recordOnce(entry.capture(), eq(request), eq(key), eq("ak_1"));
        assertThat(entry.getValue()).returns(API_KEY_RATE_LIMIT_REFUSE, AuditEntry::getAction)
                .returns(FAILURE, AuditEntry::getOutcome).returns("Too many requests", AuditEntry::getReason)
                .returns("ak_1", AuditEntry::getTargetId)
                .returns(endpointDetails("GET", "/api/v1/devices"), AuditEntry::getDetails);
    }

    @Test
    void runToolProxyCall_policyUpdated_comparesItWithThePolicyReadBeforeTheCall() {
        // setup
        ServerHttpRequest request = MockServerHttpRequest.patch("/tools/fleetmdm-server" + POLICY_PATH).build();
        when(read.apply(POLICY_PATH)).thenReturn(Mono.just(policyNamed("Firewall")));
        when(work.get()).thenReturn(policyNamed("Firewall on"));
        auditIsOn();
        allEntriesAreRecorded(request);

        // execution
        ResponseEntity<String> answer = gatewayAudit.runToolProxyCall(FLEET, request, POLICY_PATH,
                "{\"name\":\"Firewall on\"}", read, Mono.fromSupplier(work)).block();

        // verifications
        assertThat(answer).isEqualTo(policyNamed("Firewall on"));
        Map<String, AuditChange> changes = Map.of("name", new AuditChange("Firewall", "Firewall on"));
        assertThat(entries.getValue()).extracting(AuditEntry::getAction, AuditEntry::getChanges)
                .containsExactly(tuple(FLEET_POLICY_UPDATE, changes));
        InOrder inOrder = inOrder(read, work);
        inOrder.verify(read).apply(POLICY_PATH);
        inOrder.verify(work).get();
    }

    @Test
    void runToolProxyCall_savedQueryRunOnALabel_readsBothBeforeTheCall() {
        // setup
        ServerHttpRequest request = MockServerHttpRequest.post("/tools/fleetmdm-server/api/v1/fleet/queries/run").build();
        when(read.apply("/api/v1/fleet/queries/5"))
                .thenReturn(Mono.just(ResponseEntity.ok("{\"query\":{\"query\":\"SELECT saved\"}}")));
        when(read.apply("/api/v1/fleet/labels/6"))
                .thenReturn(Mono.just(ResponseEntity.ok("{\"label\":{\"name\":\"All Hosts\"}}")));
        auditIsOn();
        allEntriesAreRecorded(request);

        // execution
        gatewayAudit.runToolProxyCall(FLEET, request, "/api/v1/fleet/queries/run",
                "{\"query_id\":5,\"selected\":{\"labels\":[6]}}", read, Mono.just(ResponseEntity.ok("{}"))).block();

        // verifications
        Map<String, Object> details = Map.of(
                "query", "SELECT saved",
                "label", List.of("All Hosts"));
        assertThat(entries.getValue()).extracting(AuditEntry::getDetails).containsExactly(details);
    }

    @Test
    void runToolProxyCall_policyCannotBeReadBefore_isStillRecordedAndAnswered() {
        // setup
        ServerHttpRequest request = MockServerHttpRequest.patch("/tools/fleetmdm-server" + POLICY_PATH).build();
        ResponseEntity<String> updated = policyNamed("Firewall on");
        when(read.apply(POLICY_PATH)).thenReturn(Mono.just(ResponseEntity.status(502).build()));
        auditIsOn();
        allEntriesAreRecorded(request);

        // execution
        ResponseEntity<String> answer = gatewayAudit.runToolProxyCall(FLEET, request, POLICY_PATH,
                "{\"name\":\"Firewall on\"}", read, Mono.just(updated)).block();

        // verifications
        assertThat(answer).isSameAs(updated);
        assertThat(entries.getValue()).extracting(AuditEntry::getOutcome, AuditEntry::getChanges)
                .containsExactly(tuple(SUCCESS, null));
    }

    @Test
    void runToolProxyCall_deviceReconnectedWithTheSameFleetId_namesTheLatestDevice() {
        // setup
        ServerHttpRequest request = syncRequest();
        auditIsOn();
        connectionsOf(request, ToolType.FLEET_MDM, List.of("42"),
                connection("42", "machine-new"), connection("42", "machine-old"));
        allEntriesAreRecorded(request);

        // execution
        syncDevice(request, Mono.just(ResponseEntity.ok("{}"))).block();

        // verifications
        assertThat(entries.getValue()).extracting(AuditEntry::getDeviceId).containsExactly("machine-new");
    }

    @Test
    void runToolProxyCall_callerLeavesBeforeTheToolAnswers_isStillRecorded() {
        // setup
        ServerHttpRequest request = syncRequest();
        Sinks.One<ResponseEntity<String>> toolAnswer = Sinks.one();
        auditIsOn();
        connectionsOf(request, ToolType.FLEET_MDM, List.of("42"), connection("42", "machine-1"));
        allEntriesAreRecorded(request);

        // execution
        syncDevice(request, toolAnswer.asMono()).subscribe().dispose();
        toolAnswer.tryEmitValue(ResponseEntity.ok("{}"));

        // verifications
        assertThat(entries.getValue()).extracting(AuditEntry::getDeviceId).containsExactly("machine-1");
    }

    @Test
    void runToolProxyCall_auditOff_onlyMakesTheCall() {
        // setup
        ServerHttpRequest request = syncRequest();
        Mono<ResponseEntity<String>> work = Mono.just(ResponseEntity.ok("{}"));
        when(auditRecorder.isEnabled()).thenReturn(false);

        // execution
        Mono<ResponseEntity<String>> call = syncDevice(request, work);

        // verifications
        assertThat(call).isSameAs(work);
    }

    @Test
    void runToolProxyCall_anotherToolRefusesTheCall_leavesOutTheTextOfTheTool() {
        // setup
        ServerHttpRequest request = loginRequest();
        ResponseEntity<String> refused = ResponseEntity.status(403).body("{\"message\":\"text of the tool\"}");
        auditIsOn();
        entriesAreRecorded(request);

        // execution
        gatewayAudit.runToolProxyCall(MESH, request, "/login", "{}", read, Mono.just(refused)).block();

        // verifications
        assertThat(entry.getValue()).returns(TOOL_PROXY_CALL_RUN, AuditEntry::getAction)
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
        entriesAreRecorded(request);

        // execution
        gatewayAudit.runToolProxyCall(MESH, request, "/login", "{}", read, Mono.just(failed)).block();

        // verifications
        assertThat(entry.getValue()).returns(FAILURE, AuditEntry::getOutcome)
                .returns("Something went wrong", AuditEntry::getReason);
    }

    @Test
    void runToolProxyCall_fleetCallWithoutAnActionOfItsOwn_isRecordedAsAPlainCall() {
        // setup
        ServerHttpRequest request = MockServerHttpRequest.post("/tools/fleetmdm-server/api/v1/fleet/trigger").build();
        Mono<ResponseEntity<String>> triggered = Mono.just(ResponseEntity.ok("{}"));
        auditIsOn();
        entriesAreRecorded(request);

        // execution
        gatewayAudit.runToolProxyCall(FLEET, request, "/api/v1/fleet/trigger", "{}", read, triggered).block();

        // verifications
        assertThat(entry.getValue()).returns(TOOL_PROXY_CALL_RUN, AuditEntry::getAction)
                .returns(SUCCESS, AuditEntry::getOutcome).returns("tool-1", AuditEntry::getTargetId)
                .returns(endpointDetails("POST", "/api/v1/fleet/trigger"), AuditEntry::getDetails);
    }

    @Test
    void recordToolEndpointRefused_blockedEndpoint_isRecordedOncePerEndpoint() {
        // setup
        ServerHttpRequest request = MockServerHttpRequest.delete("/tools/fleetmdm-server/api/v1/fleet/hosts/42").build();

        // execution
        gatewayAudit.recordToolEndpointRefused(FLEET, request, "/api/v1/fleet/hosts/42");

        // verifications
        verify(auditRecorder).recordOnce(entry.capture(), eq(request), eq("DELETE /api/v1/fleet/hosts/42"));
        assertThat(entry.getValue()).returns(TOOL_ENDPOINT_REFUSE, AuditEntry::getAction)
                .returns(REFUSED, AuditEntry::getOutcome)
                .returns("This endpoint of the tool is not allowed", AuditEntry::getReason)
                .returns("Fleet", AuditEntry::getTargetName)
                .returns(endpointDetails("DELETE", "/api/v1/fleet/hosts/42"), AuditEntry::getDetails);
    }

    @Test
    void recordToolSessionStart_registeredTool_namesTheTool() {
        // setup
        ServerHttpRequest request = MockServerHttpRequest.get("/ws/tools/meshcentral-server/devicefile.ashx").build();
        auditIsOn();
        when(auditRecorder.servedTenantId(request)).thenReturn(TENANT_ID);
        when(toolRepository.findByTenantIdAndKey(TENANT_ID, "meshcentral-server")).thenReturn(Mono.just(MESH));
        entriesAreRecorded(request);

        // execution
        gatewayAudit.recordToolSessionStart(request).block();

        // verifications
        assertThat(entry.getValue()).returns(TOOL_WS_SESSION_START, AuditEntry::getAction)
                .returns(SUCCESS, AuditEntry::getOutcome)
                .returns("tool-2", AuditEntry::getTargetId).returns("MeshCentral", AuditEntry::getTargetName)
                .returns(Map.of("path", "/ws/tools/meshcentral-server/devicefile.ashx"), AuditEntry::getDetails);
    }

    @ParameterizedTest
    @CsvSource({"1, terminal", "2, desktop", "5, files", "6, terminal", "8, terminal", "9, terminal", "7, relay", ", relay"})
    void recordStart_relayProtocol_namesTheKindOfTheTunnel(String protocol, String kind) {
        // setup
        ServerHttpRequest request = MockServerHttpRequest.get(RELAY_PATH).queryParam("p", protocol).build();
        auditIsOn();
        entriesAreRecorded(request);

        // execution
        gatewayAudit.openTunnel(request).recordStart().block();

        // verifications
        assertThat(entry.getValue().getDetails()).containsEntry("kind", kind);
    }

    @Test
    void recordStart_desktopOpenedToWatch_isAWatchTunnel() {
        // setup
        ServerHttpRequest request = MockServerHttpRequest.get(RELAY_PATH + "?p=2").header("x-openframe-viewer", "1").build();
        auditIsOn();
        entriesAreRecorded(request);

        // execution
        gatewayAudit.openTunnel(request).recordStart().block();

        // verifications
        assertThat(entry.getValue().getDetails()).containsEntry("kind", "desktop_watch");
    }

    @Test
    void recordStart_deviceUnknown_keepsTheNodeId() {
        // setup
        ServerHttpRequest request = tunnelRequest();
        auditIsOn();
        connectionsOf(request, ToolType.MESHCENTRAL, List.of(NODE_ID));
        entriesAreRecorded(request);

        // execution
        gatewayAudit.openTunnel(request).recordStart().block();

        // verifications
        assertThat(entry.getValue().getDeviceId()).isNull();
        assertThat(entry.getValue().getDetails()).containsEntry("toolNodeId", NODE_ID);
    }

    @Test
    void recordStart_noActiveRemoteSession_isStillRecordedForTheDevice() {
        // setup
        ServerHttpRequest request = tunnelRequest();
        auditIsOn();
        connectionsOf(request, ToolType.MESHCENTRAL, List.of(NODE_ID), connection(NODE_ID, "machine-1"));
        when(remoteSessionLookup.getIfAvailable()).thenReturn(sessionLookup);
        when(sessionLookup.findId(TENANT_ID, "machine-1")).thenReturn(Mono.empty());
        entriesAreRecorded(request);

        // execution
        gatewayAudit.openTunnel(request).recordStart().block();

        // verifications
        assertThat(entry.getValue()).returns(REMOTE_TUNNEL_REQUEST, AuditEntry::getAction)
                .returns(SUCCESS, AuditEntry::getOutcome).returns("machine-1", AuditEntry::getTargetId)
                .returns("machine-1", AuditEntry::getDeviceId).returns(null, AuditEntry::getRemoteSessionId);
    }

    @Test
    void recordStart_browserLeavesBeforeTheDeviceIsFound_isStillRecorded() {
        // setup
        ServerHttpRequest request = tunnelRequest();
        Sinks.Many<ToolConnection> found = Sinks.many().unicast().onBackpressureBuffer();
        auditIsOn();
        connectionsArriveLater(request, found);
        entriesAreRecorded(request);

        // execution
        gatewayAudit.openTunnel(request).recordStart().subscribe().dispose();
        found.tryEmitNext(connection(NODE_ID, "machine-1"));
        found.tryEmitComplete();

        // verifications
        assertThat(entry.getValue().getDeviceId()).isEqualTo("machine-1");
    }

    @Test
    void recordEnd_openedTunnel_addsTheDurationAndTheReasonToTheDetailsOfTheStart() {
        // setup
        ServerHttpRequest request = tunnelRequest();
        auditIsOn();
        connectionsOf(request, ToolType.MESHCENTRAL, List.of(NODE_ID), connection(NODE_ID, "machine-1"));
        entriesAreRecorded(request);

        // execution
        gatewayAudit.openTunnel(request).recordEnd(95, "Signed out").block();

        // verifications
        Map<String, Object> details = Map.of(
                "kind", "desktop",
                "relayId", "relay-1",
                "durationSeconds", 95L,
                "endReason", "Signed out");
        assertThat(entry.getValue()).returns(REMOTE_TUNNEL_BROWSER_END, AuditEntry::getAction)
                .returns(SUCCESS, AuditEntry::getOutcome).returns(details, AuditEntry::getDetails);
    }

    @Test
    void recordEnd_remoteSessionClosedMeanwhile_keepsTheSessionTheTunnelStartedIn() {
        // setup
        ServerHttpRequest request = tunnelRequest();
        auditIsOn();
        connectionsOf(request, ToolType.MESHCENTRAL, List.of(NODE_ID), connection(NODE_ID, "machine-1"));
        when(remoteSessionLookup.getIfAvailable()).thenReturn(sessionLookup);
        when(sessionLookup.findId(TENANT_ID, "machine-1")).thenReturn(Mono.just("session-1"), Mono.empty());
        entriesAreRecorded(request);
        Tunnel tunnel = gatewayAudit.openTunnel(request);
        tunnel.recordStart().block();

        // execution
        tunnel.recordEnd(95, "Signed out").block();

        // verifications
        assertThat(entry.getAllValues()).extracting(AuditEntry::getDeviceId, AuditEntry::getRemoteSessionId)
                .containsExactly(tuple("machine-1", "session-1"), tuple("machine-1", "session-1"));
    }

    @ParameterizedTest
    @CsvSource({"302, wake", "4, sleep", "3, reset", "2, powerOff", "10, 10"})
    void recordMeshCommand_powerAction_namesTheAction(int actionType, String consoleAction) {
        // setup
        ServerHttpRequest request = controlRequest();
        String command = "{\"action\":\"poweraction\",\"nodeids\":[\"node//abc\"],\"actiontype\":%d}".formatted(actionType);
        auditIsOn();
        connectionsOf(request, ToolType.MESHCENTRAL, List.of(NODE_ID));
        allEntriesAreRecorded(request);

        // execution
        gatewayAudit.recordMeshCommand(request, json(command)).block();

        // verifications
        Map<String, Object> details = Map.of(
                "consoleAction", consoleAction,
                "toolNodeId", NODE_ID);
        assertThat(entries.getValue()).extracting(AuditEntry::getDetails).containsExactly(details);
    }

    @Test
    void recordMeshCommand_powerActionOnTwoDevices_isOneEventPerDevice() {
        // setup
        ServerHttpRequest request = controlRequest();
        JsonNode command = json("""
                {"action":"poweraction","nodeids":["node//abc","node//def"],"actiontype":3}""");
        auditIsOn();
        connectionsOf(request, ToolType.MESHCENTRAL, List.of(NODE_ID, "node//def"),
                connection("node//def", "machine-2"), connection(NODE_ID, "machine-1"));
        allEntriesAreRecorded(request);

        // execution
        gatewayAudit.recordMeshCommand(request, command).block();

        // verifications
        assertThat(entries.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getDeviceId)
                .containsExactly(tuple(REMOTE_POWER_CHANGE_REQUEST, SUCCESS, "machine-1"),
                        tuple(REMOTE_POWER_CHANGE_REQUEST, SUCCESS, "machine-2"));
    }

    @Test
    void recordMeshCommand_clipboardSet_keepsTheSizeOfTheTextInBytes() {
        // setup
        ServerHttpRequest request = controlRequest();
        JsonNode command = json("{\"action\":\"msg\",\"type\":\"setclip\",\"data\":\"zażółć\"}");
        auditIsOn();
        entriesAreRecorded(request);

        // execution
        gatewayAudit.recordMeshCommand(request, command).block();

        // verifications
        assertThat(entry.getValue()).returns(REMOTE_CLIPBOARD_SET_REQUEST, AuditEntry::getAction)
                .returns(SUCCESS, AuditEntry::getOutcome);
        assertThat(entry.getValue().getDetails()).containsEntry("byteCount", 10).doesNotContainValue("zażółć");
    }

    @Test
    void recordMeshCommand_clipboardRead_isRecordedForItsDevice() {
        // setup
        ServerHttpRequest request = controlRequest();
        JsonNode command = json("{\"action\":\"msg\",\"type\":\"getclip\",\"nodeid\":\"node//abc\"}");
        auditIsOn();
        connectionsOf(request, ToolType.MESHCENTRAL, List.of(NODE_ID), connection(NODE_ID, "machine-1"));
        when(remoteSessionLookup.getIfAvailable()).thenReturn(sessionLookup);
        when(sessionLookup.findId(TENANT_ID, "machine-1")).thenReturn(Mono.just("session-1"));
        entriesAreRecorded(request);

        // execution
        gatewayAudit.recordMeshCommand(request, command).block();

        // verifications
        assertThat(entry.getValue()).returns(REMOTE_CLIPBOARD_VIEW_REQUEST, AuditEntry::getAction)
                .returns(SUCCESS, AuditEntry::getOutcome).returns("machine-1", AuditEntry::getDeviceId)
                .returns("session-1", AuditEntry::getRemoteSessionId);
    }

    @Test
    void recordMeshCommand_browserLeavesBeforeTheDeviceIsFound_isStillRecorded() {
        // setup
        ServerHttpRequest request = controlRequest();
        JsonNode command = json("{\"action\":\"poweraction\",\"nodeids\":[\"node//abc\"],\"actiontype\":3}");
        Sinks.Many<ToolConnection> found = Sinks.many().unicast().onBackpressureBuffer();
        auditIsOn();
        connectionsArriveLater(request, found);
        allEntriesAreRecorded(request);

        // execution
        gatewayAudit.recordMeshCommand(request, command).subscribe().dispose();
        found.tryEmitNext(connection(NODE_ID, "machine-1"));
        found.tryEmitComplete();

        // verifications
        assertThat(entries.getValue()).extracting(AuditEntry::getDeviceId).containsExactly("machine-1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"action\":\"ping\"}", "{\"action\":\"msg\",\"type\":\"tunnel\"}", "{\"action\":\"msg\"}"})
    void recordMeshCommand_commandWithoutAnEvent_isNotRecorded(String command) {
        // setup
        auditIsOn();

        // execution
        gatewayAudit.recordMeshCommand(controlRequest(), json(command)).block();

        // verifications
        verifyNoMoreInteractions(auditRecorder);
    }

    @Test
    void recordCommandRefused_commandNamingSeveralDevices_isOneEventPerDevice() {
        // setup
        ServerHttpRequest request = controlRequest();
        JsonNode command = json("""
                {"action":"runcommands","nodeid":"node//abc","nodeids":["node//abc","node//def"]}""");
        auditIsOn();
        connectionsOf(request, ToolType.MESHCENTRAL, List.of(NODE_ID, "node//def"), connection(NODE_ID, "machine-1"));
        when(auditRecorder.recordOnce(entry.capture(), eq(request), eq("runcommands:node//abc"))).thenReturn(Mono.empty());
        when(auditRecorder.recordOnce(entry.capture(), eq(request), eq("runcommands:node//def"))).thenReturn(Mono.empty());

        // execution
        gatewayAudit.recordCommandRefused(request, command).block();

        // verifications
        assertThat(entry.getAllValues()).extracting(AuditEntry::getDeviceId).containsExactly("machine-1", null);
    }

    @Test
    void recordCommandRefused_commandWithoutADevice_isStillRecorded() {
        // setup
        ServerHttpRequest request = controlRequest();
        auditIsOn();
        when(auditRecorder.recordOnce(entry.capture(), eq(request), eq("serverconsole:null"))).thenReturn(Mono.empty());

        // execution
        gatewayAudit.recordCommandRefused(request, json("{\"action\":\"serverconsole\"}")).block();

        // verifications
        assertThat(entry.getValue()).returns(REMOTE_CONTROL_COMMAND_REFUSE, AuditEntry::getAction)
                .returns(REFUSED, AuditEntry::getOutcome)
                .returns("This remote control command is not allowed", AuditEntry::getReason);
        assertThat(entry.getValue().getDetails()).containsEntry("command", "serverconsole");
    }

    private Mono<ResponseEntity<String>> syncDevice(ServerHttpRequest request, Mono<ResponseEntity<String>> work) {
        return gatewayAudit.runToolProxyCall(FLEET, request, SYNC_PATH, null, _ -> Mono.empty(), work);
    }

    private void auditIsOn() {
        when(auditRecorder.isEnabled()).thenReturn(true);
    }

    private void entriesAreRecorded(ServerHttpRequest request) {
        when(auditRecorder.record(entry.capture(), eq(request))).thenReturn(Mono.empty());
    }

    private void allEntriesAreRecorded(ServerHttpRequest request) {
        when(auditRecorder.recordAll(entries.capture(), eq(request))).thenReturn(Mono.empty());
    }

    private void connectionsOf(ServerHttpRequest request, ToolType toolType, List<String> agentToolIds,
                               ToolConnection... connections) {
        when(auditRecorder.servedTenantId(request)).thenReturn(TENANT_ID);
        when(toolConnectionRepository.findByTenantIdAndToolTypeAndAgentToolIdInOrderByConnectedAtDesc(TENANT_ID,
                toolType, agentToolIds)).thenReturn(Flux.fromArray(connections));
    }

    private void connectionsArriveLater(ServerHttpRequest request, Sinks.Many<ToolConnection> found) {
        when(auditRecorder.servedTenantId(request)).thenReturn(TENANT_ID);
        when(toolConnectionRepository.findByTenantIdAndToolTypeAndAgentToolIdInOrderByConnectedAtDesc(TENANT_ID,
                ToolType.MESHCENTRAL, List.of(NODE_ID))).thenReturn(found.asFlux());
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
