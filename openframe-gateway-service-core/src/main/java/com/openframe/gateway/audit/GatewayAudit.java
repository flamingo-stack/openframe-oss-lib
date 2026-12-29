package com.openframe.gateway.audit;

import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.JWTParser;
import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditOriginTool;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.model.audit.FleetCallResult;
import com.openframe.data.model.audit.FleetProxyCall;
import com.openframe.data.model.audit.ToolAnswer;
import com.openframe.data.reactive.repository.device.ReactiveMachineRepository;
import com.openframe.data.reactive.repository.tool.ReactiveToolConnectionRepository;
import com.openframe.gateway.model.RateLimitStatus;
import com.openframe.gateway.security.VerifiedTokenRefusal;
import com.openframe.gateway.service.ApiKeyValidationService.ApiKeyValidationResult;
import com.openframe.gateway.service.ReactiveAuditRecorder;
import io.netty.buffer.ByteBufUtil;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.ObjectUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.openframe.audit.reactive.ReactiveAuditEventWriter.tryFind;
import static com.openframe.data.document.audit.AuditAction.API_KEY_AUTH_FAIL;
import static com.openframe.data.document.audit.AuditAction.API_KEY_RATE_LIMIT_REFUSE;
import static com.openframe.data.document.audit.AuditAction.AUTH_ACCESS_REFUSE;
import static com.openframe.data.document.audit.AuditAction.AUTH_TOKEN_FAIL;
import static com.openframe.data.document.audit.AuditAction.REMOTE_CLIPBOARD_SET_REQUEST;
import static com.openframe.data.document.audit.AuditAction.REMOTE_CLIPBOARD_VIEW_REQUEST;
import static com.openframe.data.document.audit.AuditAction.REMOTE_CONTROL_COMMAND_REFUSE;
import static com.openframe.data.document.audit.AuditAction.REMOTE_POWER_CHANGE_REQUEST;
import static com.openframe.data.document.audit.AuditAction.REMOTE_TUNNEL_BROWSER_END;
import static com.openframe.data.document.audit.AuditAction.REMOTE_TUNNEL_REQUEST;
import static com.openframe.data.document.audit.AuditAction.TOOL_ENDPOINT_REFUSE;
import static com.openframe.data.document.audit.AuditAction.TOOL_PROXY_CALL_RUN;
import static com.openframe.data.document.audit.AuditAction.TOOL_WS_SESSION_START;
import static com.openframe.data.document.audit.AuditDetailKey.BYTE_COUNT;
import static com.openframe.data.document.audit.AuditDetailKey.CLAIMED_MACHINE_ID;
import static com.openframe.data.document.audit.AuditDetailKey.CLAIMED_USER_ID;
import static com.openframe.data.document.audit.AuditDetailKey.CLOSE_REASON;
import static com.openframe.data.document.audit.AuditDetailKey.COMMAND;
import static com.openframe.data.document.audit.AuditDetailKey.DURATION_SECONDS;
import static com.openframe.data.document.audit.AuditDetailKey.KIND;
import static com.openframe.data.document.audit.AuditDetailKey.LIMIT;
import static com.openframe.data.document.audit.AuditDetailKey.METHOD;
import static com.openframe.data.document.audit.AuditDetailKey.METRIC;
import static com.openframe.data.document.audit.AuditDetailKey.PATH;
import static com.openframe.data.document.audit.AuditDetailKey.POWER_ACTION;
import static com.openframe.data.document.audit.AuditDetailKey.REASON;
import static com.openframe.data.document.audit.AuditDetailKey.RELAY_ID;
import static com.openframe.data.document.audit.AuditDetailKey.TO;
import static com.openframe.data.document.audit.AuditDetailKey.TOOL_NODE_ID;
import static com.openframe.data.document.audit.AuditDetailKey.USER_ID;
import static com.openframe.data.document.audit.AuditOutcome.FAILURE;
import static com.openframe.data.document.audit.AuditOutcome.REFUSED;
import static com.openframe.data.document.audit.AuditOutcome.SUCCESS;
import static com.openframe.data.model.audit.AuditConstants.CLIENT_IP_HEADER;
import static com.openframe.data.model.audit.AuditConstants.PROBED_PATH_HEADER;
import static com.openframe.data.model.audit.AuditConstants.TOO_MANY_REQUESTS_REASON;

@Slf4j
@Component
@RequiredArgsConstructor
public class GatewayAudit {

    private static final String INVALID_TOKEN = "The access token is not valid";
    private static final String ROLE_NOT_ALLOWED = "The role does not allow this request";
    private static final String ENDPOINT_NOT_ALLOWED = "This endpoint of the tool is not allowed";
    private static final String COMMAND_NOT_ALLOWED = "This remote control command is not allowed";

    private static final String USER_ID_CLAIM = "userId";
    private static final String MACHINE_ID_CLAIM = "machine_id";
    private static final String MESH_NODE_ID = "nodeid";
    private static final String MESH_NODE_IDS = "nodeids";
    private static final String MESH_ACTION = "action";
    private static final String VIEWER_HEADER = "x-openframe-viewer";
    private static final String UNNAMED_TUNNEL = "relay";
    private static final Pattern INSTALLER_LINK_TOKEN = Pattern.compile("^(/api/installer/file/)[^/]+");
    private static final Pattern VALUE_FROM_TOKEN = Pattern.compile("^(Invalid issuer|Unsupported algorithm) .*");
    private static final RemoteDevice NO_DEVICE = new RemoteDevice(null, null, null);

    private final ReactiveAuditRecorder auditRecorder;
    private final ReactiveToolConnectionRepository toolConnectionRepository;
    private final ReactiveMachineRepository machineRepository;
    private final ObjectProvider<ActiveRemoteSessionLookup> remoteSessionLookup;

    public Mono<Void> recordTokenRefused(ServerHttpRequest request, String rawToken, String failedCheck) {
        Map<String, Object> details = claimedIdsOf(rawToken);
        details.put(REASON.getKey(), VALUE_FROM_TOKEN.matcher(failedCheck).replaceFirst("$1"));
        AuditEntry entry = refusedRequestEvent(AUTH_TOKEN_FAIL, INVALID_TOKEN, request).details(details).build();
        return auditRecorder.recordOnce(entry, request, AuditActor.system(), clientIpOf(request));
    }

    private static Map<String, Object> claimedIdsOf(String rawToken) {
        Map<String, Object> claimedIds = new HashMap<>();
        try {
            JWTClaimsSet claims = JWTParser.parse(rawToken).getJWTClaimsSet();
            claimedIds.put(CLAIMED_USER_ID.getKey(), claims.getStringClaim(USER_ID_CLAIM));
            claimedIds.put(CLAIMED_MACHINE_ID.getKey(), claims.getStringClaim(MACHINE_ID_CLAIM));
        } catch (Exception e) {
            log.debug("The refused token names nobody, its claims are not readable: {}", e.getMessage());
        }
        return claimedIds;
    }

    public static AuditEntry.AuditEntryBuilder refusedRequestEvent(AuditAction action, String reason,
                                                                   ServerHttpRequest request) {
        String pathWithoutToken = INSTALLER_LINK_TOKEN.matcher(requestedPathOf(request)).replaceFirst("$1***");
        String endpoint = request.getMethod().name() + " " + pathWithoutToken;
        return AuditEntry.builder()
                .action(action)
                .outcome(REFUSED)
                .reason(reason)
                .targetId(endpoint)
                .targetName(endpoint);
    }

    private static String requestedPathOf(ServerHttpRequest request) {
        String probedPath = request.getHeaders().getFirst(PROBED_PATH_HEADER);
        return Objects.requireNonNullElse(probedPath, pathOf(request));
    }

    private static String pathOf(ServerHttpRequest request) {
        return request.getPath().value();
    }

    private static String clientIpOf(ServerHttpRequest request) {
        return request.getHeaders().getFirst(CLIENT_IP_HEADER);
    }

    public Mono<Void> recordVerifiedTokenRefused(ServerHttpRequest request, VerifiedTokenRefusal refusal) {
        String reason = refusal.getRefusalReason();
        AuditEntry entry = refusedRequestEvent(AUTH_TOKEN_FAIL, reason, request).build();
        return auditRecorder.recordOnce(entry, request, refusal.getToken(), reason);
    }

    public Mono<Void> recordAccessRefused(ServerHttpRequest request) {
        String nodeId = queryValue(request, MESH_NODE_ID);
        AuditEntry entry = refusedRequestEvent(AUTH_ACCESS_REFUSE, ROLE_NOT_ALLOWED, request)
                .details(Collections.singletonMap(TOOL_NODE_ID.getKey(), nodeId))
                .build();
        return auditRecorder.recordOnce(entry, request, entry.getTargetId() + ":" + nodeId);
    }

    private static String queryValue(ServerHttpRequest request, String name) {
        return request.getQueryParams().getFirst(name);
    }

    public Mono<Void> recordApiKeyRefused(ServerHttpRequest request, ApiKeyValidationResult result) {
        String keyId = result.getKeyId();
        Optional<ApiKey> apiKey = Optional.ofNullable(result.getApiKey());
        String path = pathOf(request);
        Map<String, Object> details = new HashMap<>(endpointDetails(request, path));
        details.put(USER_ID.getKey(), apiKey.map(ApiKey::getUserId).orElse(null));
        AuditEntry entry = AuditEntry.builder()
                .action(API_KEY_AUTH_FAIL)
                .outcome(REFUSED)
                .reason(result.getRefusalReason())
                .tenantId(apiKey.map(ApiKey::getTenantId).orElse(null))
                .targetId(keyId)
                .targetName(apiKey.map(ApiKey::getName).orElse(null))
                .details(details)
                .build();
        String clientIp = clientIpOf(request);
        String repeatKey = apiKey.isPresent() ? String.join(":", keyId, entry.getReason(), clientIp) : clientIp;
        return auditRecorder.recordOnce(entry, request, AuditActor.system(), repeatKey);
    }

    private static Map<String, Object> endpointDetails(ServerHttpRequest request, String path) {
        return Map.of(
                METHOD.getKey(), request.getMethod().name(),
                PATH.getKey(), path);
    }

    public Mono<Void> recordRateLimitExceeded(ServerHttpRequest request, ApiKey apiKey, RateLimitStatus status) {
        String keyId = apiKey.getKeyId();
        String path = pathOf(request);
        Map<String, Object> details = new HashMap<>(endpointDetails(request, path));
        details.putAll(exceededLimitOf(status));
        AuditEntry entry = AuditEntry.builder()
                .action(API_KEY_RATE_LIMIT_REFUSE)
                .outcome(FAILURE)
                .reason(TOO_MANY_REQUESTS_REASON)
                .targetId(keyId)
                .targetName(apiKey.getName())
                .details(details)
                .build();
        String metric = (String) details.get(METRIC.getKey());
        return auditRecorder.recordOnce(entry, request, AuditActor.fromApiKey(apiKey), metric);
    }

    private static Map<String, Object> exceededLimitOf(RateLimitStatus status) {
        if (status.isDayExceeded()) {
            return limitDetails("requestsPerDay", status.dayLimit());
        }
        return status.isHourExceeded()
                ? limitDetails("requestsPerHour", status.hourLimit())
                : limitDetails("requestsPerMinute", status.minuteLimit());
    }

    private static Map<String, Object> limitDetails(String metric, int limit) {
        return Map.of(
                METRIC.getKey(), metric,
                LIMIT.getKey(), limit);
    }

    public Mono<Void> recordToolEndpointRefused(IntegratedTool tool, ServerHttpRequest request, String toolPath) {
        boolean sentWithoutSignIn = HttpMethod.OPTIONS.equals(request.getMethod());
        if (sentWithoutSignIn) {
            return Mono.empty();
        }
        AuditEntry entry = toolEvent(TOOL_ENDPOINT_REFUSE, tool, endpointDetails(request, toolPath))
                .outcome(REFUSED)
                .reason(ENDPOINT_NOT_ALLOWED)
                .build();
        return auditRecorder.recordOnce(entry, request, request.getMethod().name() + " " + toolPath);
    }

    private static AuditEntry.AuditEntryBuilder toolEvent(AuditAction action, IntegratedTool tool,
                                                          Map<String, Object> details) {
        return AuditEntry.builder()
                .action(action)
                .targetId(tool.getId())
                .targetName(tool.getName())
                .details(details);
    }

    public Mono<ResponseEntity<String>> runToolProxyCall(IntegratedTool tool, ServerHttpRequest request,
                                                         String toolPath, String body,
                                                         Function<String, Mono<ResponseEntity<String>>> read,
                                                         Mono<ResponseEntity<String>> work) {
        if (!auditRecorder.isEnabled()) {
            return work;
        }
        String method = request.getMethod().name();
        Mono<ResponseEntity<String>> recordedCall = FleetProxyCall.of(tool, method, toolPath, body)
                .map(call -> runFleetCall(call, request, read, work))
                .orElseGet(() -> runPlainCall(tool, request, toolPath, work));
        return runOutsideRequest(recordedCall);
    }

    private Mono<ResponseEntity<String>> runFleetCall(FleetProxyCall call, ServerHttpRequest request,
                                                      Function<String, Mono<ResponseEntity<String>>> read,
                                                      Mono<ResponseEntity<String>> work) {
        return readBodiesBeforeCall(call, read)
                .flatMap(bodyBeforeByPath -> runAndRecordFleetCall(call, request, bodyBeforeByPath, work));
    }

    private static Mono<Map<String, String>> readBodiesBeforeCall(
            FleetProxyCall call, Function<String, Mono<ResponseEntity<String>>> read) {
        return Flux.fromIterable(call.pathsToReadBefore())
                .concatMap(path -> readBodyBeforeCall(path, read))
                .collectMap(Map.Entry::getKey, Map.Entry::getValue);
    }

    private static Mono<Map.Entry<String, String>> readBodyBeforeCall(
            String path, Function<String, Mono<ResponseEntity<String>>> read) {
        return read.apply(path)
                .filter(response -> isSuccessfulRead(path, response))
                .mapNotNull(ResponseEntity::getBody)
                .map(body -> Map.entry(path, body));
    }

    private static boolean isSuccessfulRead(String path, ResponseEntity<String> response) {
        boolean successful = response.getStatusCode().is2xxSuccessful();
        if (!successful) {
            log.warn("Fleet answered {} to {}, the audit event is stored without the state before the call",
                    response.getStatusCode().value(), path);
        }
        return successful;
    }

    private Mono<ResponseEntity<String>> runAndRecordFleetCall(FleetProxyCall call, ServerHttpRequest request,
                                                               Map<String, String> bodyBeforeByPath,
                                                               Mono<ResponseEntity<String>> work) {
        return work.flatMap(response ->
                recordFleetCall(call, request, response, bodyBeforeByPath).thenReturn(response));
    }

    private Mono<Void> recordFleetCall(FleetProxyCall call, ServerHttpRequest request,
                                       ResponseEntity<String> response, Map<String, String> bodyBeforeByPath) {
        Mono<List<AuditEntry>> entries = Mono.defer(() -> fleetEvents(call, request, response, bodyBeforeByPath));
        return auditRecorder.recordAll(entries, request);
    }

    private Mono<List<AuditEntry>> fleetEvents(FleetProxyCall call, ServerHttpRequest request,
                                               ResponseEntity<String> response,
                                               Map<String, String> bodyBeforeByPath) {
        FleetCallResult result = call.resultOf(answerOf(response), bodyBeforeByPath);
        String tenantId = auditRecorder.servedTenantId(request);
        return findMachineIdByAgentToolId(tenantId, ToolType.FLEET_MDM, result.hostIds())
                .flatMap(machineIdByHostId -> fleetEventsWithDevices(tenantId, result, machineIdByHostId));
    }

    private static ToolAnswer answerOf(ResponseEntity<String> response) {
        return new ToolAnswer(response.getStatusCode().value(), response.getBody());
    }

    private Mono<Map<String, String>> findMachineIdByAgentToolId(String tenantId, ToolType toolType,
                                                                 List<String> agentToolIds) {
        if (agentToolIds.isEmpty()) {
            return Mono.just(Map.of());
        }
        Mono<List<ToolConnection>> connections = toolConnectionRepository
                .findByTenantIdAndToolTypeAndAgentToolIdInOrderByConnectedAtDesc(tenantId, toolType, agentToolIds)
                .collectList();
        return tryFind("devices of the tool", connections)
                .map(ToolConnection::machineIdByAgentToolId)
                .defaultIfEmpty(Map.of());
    }

    private Mono<List<AuditEntry>> fleetEventsWithDevices(String tenantId, FleetCallResult result,
                                                          Map<String, String> machineIdByHostId) {
        return findChangedDevices(tenantId, result, machineIdByHostId.values())
                .map(changedDevices -> result.events(machineIdByHostId, changedDevices));
    }

    private Mono<List<Machine>> findChangedDevices(String tenantId, FleetCallResult result,
                                                   Collection<String> machineIds) {
        if (!result.changesSeveralDevices()) {
            return Mono.just(List.of());
        }
        Mono<List<Machine>> devices =
                machineRepository.findByTenantIdAndMachineIdIn(tenantId, machineIds).collectList();
        return tryFind("changed devices", devices).defaultIfEmpty(List.of());
    }

    private Mono<ResponseEntity<String>> runPlainCall(IntegratedTool tool, ServerHttpRequest request,
                                                      String toolPath, Mono<ResponseEntity<String>> work) {
        return work.flatMap(response -> recordToolCall(tool, request, toolPath, response).thenReturn(response));
    }

    private Mono<Void> recordToolCall(IntegratedTool tool, ServerHttpRequest request, String toolPath,
                                      ResponseEntity<String> response) {
        ToolAnswer answer = answerOf(response);
        AuditEntry entry = toolEvent(TOOL_PROXY_CALL_RUN, tool, endpointDetails(request, toolPath))
                .outcome(answer.outcome())
                .reason(answer.failureReason())
                .build();
        return auditRecorder.record(entry, request);
    }

    private static Mono<ResponseEntity<String>> runOutsideRequest(Mono<ResponseEntity<String>> call) {
        return Mono.deferContextual(requestContext ->
                Mono.fromFuture(call.contextWrite(requestContext).toFuture(), true));
    }

    public Mono<Void> recordToolSessionStart(IntegratedTool tool, ServerHttpRequest request) {
        Map<String, Object> details = Map.of(PATH.getKey(), pathOf(request));
        AuditEntry entry = toolEvent(TOOL_WS_SESSION_START, tool, details).outcome(SUCCESS).build();
        return auditRecorder.record(entry, request);
    }

    public Tunnel newTunnel(ServerHttpRequest request) {
        String nodeId = queryValue(request, MESH_NODE_ID);
        Mono<AuditEntry> start = findRemoteDevice(request, nodeId)
                .map(device -> tunnelStartEvent(request, device))
                .cache();
        return new Tunnel(request, start);
    }

    private Mono<RemoteDevice> findRemoteDevice(ServerHttpRequest request, String nodeId) {
        return nodeId == null ? Mono.just(NO_DEVICE) : findRemoteDevices(request, List.of(nodeId)).next();
    }

    private Flux<RemoteDevice> findRemoteDevices(ServerHttpRequest request, List<String> nodeIds) {
        String tenantId = auditRecorder.servedTenantId(request);
        return findMachineIdByAgentToolId(tenantId, ToolType.MESHCENTRAL, nodeIds)
                .flatMapMany(machineIdByNodeId -> findRemoteDevicesWithSessions(tenantId, nodeIds, machineIdByNodeId));
    }

    private Flux<RemoteDevice> findRemoteDevicesWithSessions(String tenantId, List<String> nodeIds,
                                                             Map<String, String> machineIdByNodeId) {
        Set<String> machineIds = Set.copyOf(machineIdByNodeId.values());
        return findSessionIdByMachineId(tenantId, machineIds)
                .flatMapIterable(sessionIdByMachineId ->
                        newRemoteDevices(nodeIds, machineIdByNodeId, sessionIdByMachineId));
    }

    private Mono<Map<String, String>> findSessionIdByMachineId(String tenantId, Set<String> machineIds) {
        ActiveRemoteSessionLookup lookup = remoteSessionLookup.getIfAvailable();
        if (machineIds.isEmpty() || lookup == null) {
            return Mono.just(Map.of());
        }
        return tryFind("remote sessions", lookup.sessionIdByMachineId(tenantId, machineIds))
                .defaultIfEmpty(Map.of());
    }

    private static List<RemoteDevice> newRemoteDevices(List<String> nodeIds, Map<String, String> machineIdByNodeId,
                                                       Map<String, String> sessionIdByMachineId) {
        return nodeIds.stream()
                .map(nodeId -> newRemoteDevice(nodeId, machineIdByNodeId.get(nodeId), sessionIdByMachineId))
                .toList();
    }

    private static RemoteDevice newRemoteDevice(String nodeId, String machineId,
                                                Map<String, String> sessionIdByMachineId) {
        String sessionId = machineId == null ? null : sessionIdByMachineId.get(machineId);
        return new RemoteDevice(nodeId, machineId, sessionId);
    }

    private record RemoteDevice(String nodeId, String machineId, String remoteSessionId) {
    }

    private static AuditEntry tunnelStartEvent(ServerHttpRequest request, RemoteDevice device) {
        String tcpTarget = forwardTargetOf(request, "tcp");
        String udpTarget = forwardTargetOf(request, "udp");
        Map<String, Object> details = new HashMap<>();
        details.put(KIND.getKey(), tunnelKind(request, tcpTarget, udpTarget));
        details.put(RELAY_ID.getKey(), queryValue(request, "id"));
        details.put(TO.getKey(), ObjectUtils.firstNonNull(tcpTarget, udpTarget));
        return deviceEvent(REMOTE_TUNNEL_REQUEST, device, details).outcome(SUCCESS).build();
    }

    private static String forwardTargetOf(ServerHttpRequest request, String protocol) {
        String port = queryValue(request, protocol + "port");
        String address = Objects.requireNonNullElse(queryValue(request, protocol + "addr"), "127.0.0.1");
        return port == null ? null : address + ":" + port;
    }

    private static String tunnelKind(ServerHttpRequest request, String tcpTarget, String udpTarget) {
        if (request.getHeaders().containsHeader(VIEWER_HEADER)) {
            return "desktop_watch";
        }
        if (tcpTarget != null) {
            return "tcp_forward";
        }
        if (udpTarget != null) {
            return "udp_forward";
        }
        String protocol = queryValue(request, "p");
        return switch (protocol) {
            case "1", "6", "8", "9" -> "terminal";
            case "2" -> "desktop";
            case "5" -> "files";
            case null -> UNNAMED_TUNNEL;
            default -> unknownTunnelKind(protocol);
        };
    }

    private static String unknownTunnelKind(String protocol) {
        log.error("Unknown MeshCentral connection type {}, the audit event is stored with the kind {}", protocol,
                UNNAMED_TUNNEL);
        return UNNAMED_TUNNEL;
    }

    private static AuditEntry.AuditEntryBuilder deviceEvent(AuditAction action, RemoteDevice device,
                                                            Map<String, Object> details) {
        Map<String, Object> deviceDetails = new HashMap<>(details);
        if (device.machineId() == null) {
            deviceDetails.put(TOOL_NODE_ID.getKey(), device.nodeId());
        }
        return AuditEntry.builder()
                .action(action)
                .targetId(device.machineId())
                .deviceId(device.machineId())
                .originTool(AuditOriginTool.MESHCENTRAL)
                .remoteSessionId(device.remoteSessionId())
                .details(deviceDetails);
    }

    @RequiredArgsConstructor(access = AccessLevel.PRIVATE)
    public class Tunnel {

        private final ServerHttpRequest request;
        private final Mono<AuditEntry> start;

        public Mono<Void> recordStart() {
            return auditRecorder.recordAll(start.map(List::of), request);
        }

        public Mono<Void> recordEnd(long durationSeconds, String closeReason) {
            Mono<AuditEntry> end = start.map(entry -> endEvent(entry, durationSeconds, closeReason));
            return auditRecorder.recordAll(end.map(List::of), request);
        }

        private static AuditEntry endEvent(AuditEntry start, long durationSeconds, String closeReason) {
            Map<String, Object> details = new HashMap<>(start.getDetails());
            details.put(DURATION_SECONDS.getKey(), durationSeconds);
            details.put(CLOSE_REASON.getKey(), closeReason);
            return start.toBuilder().action(REMOTE_TUNNEL_BROWSER_END).details(details).build();
        }
    }

    public Mono<Void> recordMeshCommand(ServerHttpRequest request, JsonNode command) {
        return switch (command.path(MESH_ACTION).stringValue(null)) {
            case "poweraction" -> recordPowerChange(request, command);
            case "msg" -> recordClipboard(request, command);
            case null, default -> Mono.empty();
        };
    }

    private Mono<Void> recordPowerChange(ServerHttpRequest request, JsonNode command) {
        Map<String, Object> details = Collections.singletonMap(POWER_ACTION.getKey(), powerActionOf(command));
        List<String> nodeIds = nodeIdsOf(command).toList();
        Mono<List<AuditEntry>> entries = findRemoteDevices(request, nodeIds)
                .map(device -> deviceEvent(REMOTE_POWER_CHANGE_REQUEST, device, details).outcome(SUCCESS).build())
                .collectList();
        return auditRecorder.recordAll(entries, request);
    }

    private static String powerActionOf(JsonNode command) {
        String actionType = command.path("actiontype").asString(null);
        return switch (actionType) {
            case "302" -> "wake";
            case "4" -> "sleep";
            case "3" -> "restart";
            case "2" -> "shutdown";
            case null -> null;
            default -> unknownPowerAction(actionType);
        };
    }

    private static String unknownPowerAction(String actionType) {
        log.error("Unknown MeshCentral power action {}, the audit event is stored with this code", actionType);
        return actionType;
    }

    private static Stream<String> nodeIdsOf(JsonNode command) {
        return command.path(MESH_NODE_IDS).valueStream()
                .filter(JsonNode::isString)
                .map(JsonNode::stringValue);
    }

    private Mono<Void> recordClipboard(ServerHttpRequest request, JsonNode command) {
        return switch (command.path("type").stringValue(null)) {
            case "getclip" -> recordClipboardRequest(request, command, REMOTE_CLIPBOARD_VIEW_REQUEST, Map.of());
            case "setclip" ->
                    recordClipboardRequest(request, command, REMOTE_CLIPBOARD_SET_REQUEST, clipboardSize(command));
            case null, default -> Mono.empty();
        };
    }

    private Mono<Void> recordClipboardRequest(ServerHttpRequest request, JsonNode command, AuditAction action,
                                              Map<String, Object> details) {
        Mono<AuditEntry> entry = findRemoteDevice(request, command.path(MESH_NODE_ID).stringValue(null))
                .map(device -> deviceEvent(action, device, details).outcome(SUCCESS).build());
        return auditRecorder.recordAll(entry.map(List::of), request);
    }

    private static Map<String, Object> clipboardSize(JsonNode command) {
        String text = command.path("data").stringValue("");
        int byteCount = ByteBufUtil.utf8Bytes(text);
        return Map.of(BYTE_COUNT.getKey(), byteCount);
    }

    public Mono<Void> recordCommandRefused(ServerHttpRequest request, JsonNode command) {
        String commandName = command.path(MESH_ACTION).stringValue(null);
        Stream<String> singleNodeId = Stream.ofNullable(command.path(MESH_NODE_ID).stringValue(null));
        List<String> nodeIds = Stream.concat(singleNodeId, nodeIdsOf(command))
                .distinct()
                .toList();
        AuditEntry entryWithoutDevice = refusedCommandEvent(NO_DEVICE, commandName);
        Mono<List<AuditEntry>> entries = findRemoteDevices(request, nodeIds)
                .map(device -> refusedCommandEvent(device, commandName))
                .defaultIfEmpty(entryWithoutDevice)
                .collectList();
        String repeatKey = commandName + ":" + String.join(",", nodeIds);
        return auditRecorder.recordAllOnce(entryWithoutDevice, request, repeatKey, entries);
    }

    private static AuditEntry refusedCommandEvent(RemoteDevice device, String commandName) {
        Map<String, Object> details = Collections.singletonMap(COMMAND.getKey(), commandName);
        return deviceEvent(REMOTE_CONTROL_COMMAND_REFUSE, device, details)
                .outcome(REFUSED)
                .reason(COMMAND_NOT_ALLOWED)
                .build();
    }
}
