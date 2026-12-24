package com.openframe.gateway.audit;

import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.JWTParser;
import com.openframe.core.fleet.FleetEndpointMatcher;
import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.model.audit.FleetCallResult;
import com.openframe.data.model.audit.FleetProxyCall;
import com.openframe.data.model.audit.ToolAnswer;
import com.openframe.data.reactive.repository.tool.ReactiveIntegratedToolRepository;
import com.openframe.data.reactive.repository.tool.ReactiveToolConnectionRepository;
import com.openframe.gateway.config.ws.WebSocketServiceSecurityDecorator;
import com.openframe.gateway.security.VerifiedTokenRefusal;
import com.openframe.gateway.service.ApiKeyValidationService.ApiKeyValidationResult;
import com.openframe.gateway.service.ReactiveAuditRecorder;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.openframe.data.document.audit.AuditAction.API_KEY_AUTH_FAIL;
import static com.openframe.data.document.audit.AuditAction.API_KEY_RATE_LIMIT_REFUSE;
import static com.openframe.data.document.audit.AuditAction.AUTH_ACCESS_REFUSE;
import static com.openframe.data.document.audit.AuditAction.AUTH_TOKEN_FAIL;
import static com.openframe.data.document.audit.AuditAction.REMOTE_CLIPBOARD_SET;
import static com.openframe.data.document.audit.AuditAction.REMOTE_CLIPBOARD_VIEW;
import static com.openframe.data.document.audit.AuditAction.REMOTE_CONTROL_COMMAND_REFUSE;
import static com.openframe.data.document.audit.AuditAction.REMOTE_POWER_CHANGE;
import static com.openframe.data.document.audit.AuditAction.REMOTE_TUNNEL_END;
import static com.openframe.data.document.audit.AuditAction.REMOTE_TUNNEL_START;
import static com.openframe.data.document.audit.AuditAction.TOOL_ENDPOINT_REFUSE;
import static com.openframe.data.document.audit.AuditAction.TOOL_PROXY_CALL_RUN;
import static com.openframe.data.document.audit.AuditAction.TOOL_WS_SESSION_START;
import static com.openframe.data.document.audit.AuditDetailKey.BYTE_COUNT;
import static com.openframe.data.document.audit.AuditDetailKey.CLAIMED_MACHINE_ID;
import static com.openframe.data.document.audit.AuditDetailKey.CLAIMED_USER_ID;
import static com.openframe.data.document.audit.AuditDetailKey.COMMAND;
import static com.openframe.data.document.audit.AuditDetailKey.CONSOLE_ACTION;
import static com.openframe.data.document.audit.AuditDetailKey.DURATION_SECONDS;
import static com.openframe.data.document.audit.AuditDetailKey.END_REASON;
import static com.openframe.data.document.audit.AuditDetailKey.KIND;
import static com.openframe.data.document.audit.AuditDetailKey.METHOD;
import static com.openframe.data.document.audit.AuditDetailKey.PATH;
import static com.openframe.data.document.audit.AuditDetailKey.RELAY_ID;
import static com.openframe.data.document.audit.AuditDetailKey.TOOL_NODE_ID;
import static com.openframe.data.document.audit.AuditDetailKey.USER_ID;
import static com.openframe.data.document.audit.AuditOutcome.FAILURE;
import static com.openframe.data.document.audit.AuditOutcome.REFUSED;
import static com.openframe.data.document.audit.AuditOutcome.SUCCESS;
import static com.openframe.data.model.audit.AuditConstants.CLIENT_IP_HEADER;
import static com.openframe.data.model.audit.AuditConstants.PROBED_PATH_HEADER;
import static com.openframe.data.model.audit.AuditConstants.TOO_MANY_REQUESTS_REASON;
import static com.openframe.data.model.audit.AuditConstants.UNEXPECTED_FAILURE_REASON;
import static com.openframe.data.reactive.service.ReactiveAuditEventWriter.outsideRequest;
import static com.openframe.data.reactive.service.ReactiveAuditEventWriter.tryFind;
import static com.openframe.gateway.security.filter.AddAuthorizationHeaderFilter.INTERNAL_AUTH_PROBE;

@Slf4j
@Component
@RequiredArgsConstructor
public class GatewayAudit {

    static final String INVALID_TOKEN = "The access token is not valid";
    static final String ROLE_NOT_ALLOWED = "The role does not allow this request";
    static final String ENDPOINT_NOT_ALLOWED = "This endpoint of the tool is not allowed";
    static final String COMMAND_NOT_ALLOWED = "This remote control command is not allowed";

    private static final String USER_ID_CLAIM = "userId";
    private static final String MACHINE_ID_CLAIM = "machine_id";
    private static final String NODE_ID = "nodeid";
    private static final String NODE_IDS = "nodeids";
    private static final String ACTION = "action";
    private static final String VIEWER_HEADER = "x-openframe-viewer";
    private static final RemoteDevice NO_DEVICE = new RemoteDevice(null, null, null);

    private final ReactiveAuditRecorder auditRecorder;
    private final ReactiveToolConnectionRepository toolConnectionRepository;
    private final ReactiveIntegratedToolRepository toolRepository;
    private final ObjectProvider<ActiveRemoteSessionLookup> remoteSessionLookup;

    public Mono<Void> recordTokenRefused(ServerHttpRequest request, String rawToken) {
        AuditEntry entry = refusedRequest(AUTH_TOKEN_FAIL, INVALID_TOKEN, request)
                .details(claimedIdsOf(rawToken))
                .build();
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

    private static AuditEntry.AuditEntryBuilder refusedRequest(AuditAction action, String reason,
                                                               ServerHttpRequest request) {
        String endpoint = endpointOf(request);
        return AuditEntry.builder()
                .action(action)
                .outcome(REFUSED)
                .reason(reason)
                .targetId(endpoint)
                .targetName(endpoint);
    }

    private static String endpointOf(ServerHttpRequest request) {
        return request.getMethod().name() + " " + requestedPathOf(request);
    }

    private static String requestedPathOf(ServerHttpRequest request) {
        String path = pathOf(request);
        String probedPath = INTERNAL_AUTH_PROBE.equals(path) ? request.getHeaders().getFirst(PROBED_PATH_HEADER) : null;
        return Objects.requireNonNullElse(probedPath, path);
    }

    private static String pathOf(ServerHttpRequest request) {
        return request.getPath().value();
    }

    private static String clientIpOf(ServerHttpRequest request) {
        return request.getHeaders().getFirst(CLIENT_IP_HEADER);
    }

    public Mono<Void> recordVerifiedTokenRefused(ServerHttpRequest request, VerifiedTokenRefusal refusal) {
        String reason = refusal.getRefusalReason();
        AuditEntry entry = refusedRequest(AUTH_TOKEN_FAIL, reason, request).build();
        return auditRecorder.recordOnce(entry, request, refusal.getToken(), reason);
    }

    public Mono<Void> recordAccessRefused(ServerHttpRequest request) {
        AuditEntry entry = refusedRequest(AUTH_ACCESS_REFUSE, ROLE_NOT_ALLOWED, request).build();
        return auditRecorder.recordOnce(entry, request, entry.getTargetId());
    }

    public Mono<Void> recordApiKeyRefused(ServerHttpRequest request, ApiKeyValidationResult result) {
        boolean internalError = result.isInternalError();
        String keyId = result.getKeyId();
        Optional<ApiKey> apiKey = Optional.ofNullable(result.getApiKey());
        Map<String, Object> details = new HashMap<>(endpointDetails(request, pathOf(request)));
        details.put(USER_ID.getKey(), apiKey.map(ApiKey::getUserId).orElse(null));
        AuditEntry entry = AuditEntry.builder()
                .action(API_KEY_AUTH_FAIL)
                .outcome(internalError ? FAILURE : REFUSED)
                .reason(internalError ? UNEXPECTED_FAILURE_REASON : result.getRefusalReason())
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

    public Mono<Void> recordRateLimitExceeded(ServerHttpRequest request, ApiKey apiKey) {
        String keyId = apiKey.getKeyId();
        AuditEntry entry = AuditEntry.builder()
                .action(API_KEY_RATE_LIMIT_REFUSE)
                .outcome(FAILURE)
                .reason(TOO_MANY_REQUESTS_REASON)
                .targetId(keyId)
                .targetName(apiKey.getName())
                .details(endpointDetails(request, pathOf(request)))
                .build();
        AuditActor actor = AuditActor.fromApiKey(keyId, apiKey.getName(), apiKey.getRoles(), apiKey.getTenantId(),
                apiKey.getUserId());
        return auditRecorder.recordOnce(entry, request, actor, keyId);
    }

    public Mono<ResponseEntity<String>> runToolProxyCall(IntegratedTool tool, ServerHttpRequest request,
                                                         String toolPath, String body,
                                                         Function<String, Mono<ResponseEntity<String>>> read,
                                                         Mono<ResponseEntity<String>> work) {
        if (!auditRecorder.isEnabled()) {
            return work;
        }
        Optional<FleetProxyCall> fleetCall = FleetEndpointMatcher.FLEET_TOOL_ID.equals(tool.getKey())
                ? FleetProxyCall.of(request.getMethod().name(), toolPath, body)
                : Optional.empty();
        Mono<ResponseEntity<String>> recordedCall = fleetCall
                .map(call -> runFleetCall(call, request, read, work))
                .orElseGet(() -> runPlainCall(tool, request, toolPath, work));
        return outsideRequest(recordedCall);
    }

    private Mono<ResponseEntity<String>> runFleetCall(FleetProxyCall call, ServerHttpRequest request,
                                                      Function<String, Mono<ResponseEntity<String>>> read,
                                                      Mono<ResponseEntity<String>> work) {
        return bodiesBefore(call, read)
                .flatMap(bodyBeforeByPath -> runFleetCall(call, request, bodyBeforeByPath, work));
    }

    private static Mono<Map<String, String>> bodiesBefore(FleetProxyCall call,
                                                          Function<String, Mono<ResponseEntity<String>>> read) {
        return Flux.fromIterable(call.pathsToReadBefore())
                .concatMap(path -> bodyBefore(path, read))
                .collectMap(Map.Entry::getKey, Map.Entry::getValue);
    }

    private static Mono<Map.Entry<String, String>> bodyBefore(String path,
                                                              Function<String, Mono<ResponseEntity<String>>> read) {
        return read.apply(path)
                .filter(response -> isReadBefore(path, response))
                .map(response -> Map.entry(path, response.getBody()));
    }

    private static boolean isReadBefore(String path, ResponseEntity<String> response) {
        boolean read = response.getStatusCode().is2xxSuccessful() && response.hasBody();
        if (!read) {
            log.warn("Fleet answered {} to {}, the audit event is stored without the state before the call",
                    response.getStatusCode().value(), path);
        }
        return read;
    }

    private Mono<ResponseEntity<String>> runFleetCall(FleetProxyCall call, ServerHttpRequest request,
                                                      Map<String, String> bodyBeforeByPath,
                                                      Mono<ResponseEntity<String>> work) {
        return work.flatMap(response -> recordFleetCall(call, request, response, bodyBeforeByPath)
                .thenReturn(response));
    }

    private Mono<Void> recordFleetCall(FleetProxyCall call, ServerHttpRequest request,
                                       ResponseEntity<String> response, Map<String, String> bodyBeforeByPath) {
        ToolAnswer answer = answerOf(response);
        return Mono.defer(() -> recordFleetResult(call, request, answer, bodyBeforeByPath))
                .onErrorResume(GatewayAudit::notRecorded);
    }

    private Mono<Void> recordFleetResult(FleetProxyCall call, ServerHttpRequest request, ToolAnswer answer,
                                         Map<String, String> bodyBeforeByPath) {
        FleetCallResult result = call.finished(answer, bodyBeforeByPath);
        return machineIdByToolId(ToolType.FLEET_MDM, result.hostIds(), request)
                .flatMap(machineIdByHostId -> auditRecorder.recordAll(result.entries(machineIdByHostId), request));
    }

    private static Mono<Void> notRecorded(Throwable failure) {
        log.error("Audit event of the gateway not recorded", failure);
        return Mono.empty();
    }

    private static ToolAnswer answerOf(ResponseEntity<String> response) {
        return new ToolAnswer(response.getStatusCode().value(), response.getBody());
    }

    private Mono<Map<String, String>> machineIdByToolId(ToolType toolType, List<String> agentToolIds,
                                                        ServerHttpRequest request) {
        if (agentToolIds.isEmpty()) {
            return Mono.just(Map.of());
        }
        String tenantId = auditRecorder.servedTenantId(request);
        Mono<List<ToolConnection>> connections = toolConnectionRepository
                .findByTenantIdAndToolTypeAndAgentToolIdInOrderByConnectedAtDesc(tenantId, toolType, agentToolIds)
                .collectList();
        return tryFind("devices of the tool", connections)
                .map(GatewayAudit::machineIdByToolId)
                .defaultIfEmpty(Map.of());
    }

    private static Map<String, String> machineIdByToolId(List<ToolConnection> connections) {
        return connections.stream()
                .collect(Collectors.toMap(ToolConnection::getAgentToolId, ToolConnection::getMachineId,
                        (first, _) -> first));
    }

    private Mono<ResponseEntity<String>> runPlainCall(IntegratedTool tool, ServerHttpRequest request,
                                                      String toolPath, Mono<ResponseEntity<String>> work) {
        return work.flatMap(response -> recordToolCall(tool, request, toolPath, response).thenReturn(response));
    }

    private Mono<Void> recordToolCall(IntegratedTool tool, ServerHttpRequest request, String toolPath,
                                      ResponseEntity<String> response) {
        ToolAnswer answer = answerOf(response);
        AuditOutcome outcome = answer.outcome();
        AuditEntry entry = toolEntry(TOOL_PROXY_CALL_RUN, tool, request, toolPath)
                .outcome(outcome)
                .reason(outcome == REFUSED ? null : answer.reason())
                .build();
        return auditRecorder.record(entry, request);
    }

    private static AuditEntry.AuditEntryBuilder toolEntry(AuditAction action, IntegratedTool tool,
                                                          ServerHttpRequest request, String toolPath) {
        return AuditEntry.builder()
                .action(action)
                .targetId(tool.getId())
                .targetName(tool.getName())
                .details(endpointDetails(request, toolPath));
    }

    public Mono<Void> recordToolEndpointRefused(IntegratedTool tool, ServerHttpRequest request, String toolPath) {
        AuditEntry entry = toolEntry(TOOL_ENDPOINT_REFUSE, tool, request, toolPath)
                .outcome(REFUSED)
                .reason(ENDPOINT_NOT_ALLOWED)
                .build();
        return auditRecorder.recordOnce(entry, request, request.getMethod().name() + " " + toolPath);
    }

    public Mono<Void> recordToolSessionStart(ServerHttpRequest request) {
        if (!auditRecorder.isEnabled()) {
            return Mono.empty();
        }
        String path = pathOf(request);
        String toolKey = WebSocketServiceSecurityDecorator.toolFromPath(path);
        Mono<IntegratedTool> tool = toolRepository.findByTenantIdAndKey(auditRecorder.servedTenantId(request), toolKey);
        Mono<Void> recorded = tryFind("tool", tool)
                .map(found -> toolSessionEntry(found.getId(), found.getName(), path))
                .defaultIfEmpty(toolSessionEntry(toolKey, toolKey, path))
                .flatMap(entry -> auditRecorder.record(entry, request));
        return recordOutsideRequest(recorded);
    }

    private static Mono<Void> recordOutsideRequest(Mono<Void> recorded) {
        return outsideRequest(recorded.onErrorResume(GatewayAudit::notRecorded));
    }

    private static AuditEntry toolSessionEntry(String toolId, String toolName, String path) {
        return AuditEntry.builder()
                .action(TOOL_WS_SESSION_START)
                .outcome(SUCCESS)
                .targetId(toolId)
                .targetName(toolName)
                .details(Map.of(PATH.getKey(), path))
                .build();
    }

    public Tunnel openTunnel(ServerHttpRequest request) {
        String nodeId = queryValue(request, NODE_ID);
        Mono<AuditEntry> start = remoteDevice(request, nodeId)
                .map(device -> tunnelStartEntry(request, device))
                .cache();
        return new Tunnel(request, start);
    }

    private static String queryValue(ServerHttpRequest request, String name) {
        return request.getQueryParams().getFirst(name);
    }

    private Mono<RemoteDevice> remoteDevice(ServerHttpRequest request, String nodeId) {
        if (!auditRecorder.isEnabled()) {
            return Mono.empty();
        }
        return nodeId == null ? Mono.just(NO_DEVICE) : remoteDevices(request, List.of(nodeId)).next();
    }

    private Flux<RemoteDevice> remoteDevices(ServerHttpRequest request, List<String> nodeIds) {
        return machineIdByToolId(ToolType.MESHCENTRAL, nodeIds, request)
                .flatMapMany(machineIdByNodeId -> remoteDevices(request, nodeIds, machineIdByNodeId));
    }

    private Flux<RemoteDevice> remoteDevices(ServerHttpRequest request, List<String> nodeIds,
                                             Map<String, String> machineIdByNodeId) {
        return Flux.fromIterable(nodeIds)
                .concatMap(nodeId -> remoteDevice(request, nodeId, machineIdByNodeId.get(nodeId)));
    }

    private Mono<RemoteDevice> remoteDevice(ServerHttpRequest request, String nodeId, String machineId) {
        RemoteDevice withoutSession = new RemoteDevice(nodeId, machineId, null);
        ActiveRemoteSessionLookup lookup = remoteSessionLookup.getIfAvailable();
        if (machineId == null || lookup == null) {
            return Mono.just(withoutSession);
        }
        String tenantId = auditRecorder.servedTenantId(request);
        return tryFind("remote session", lookup.findId(tenantId, machineId))
                .map(sessionId -> new RemoteDevice(nodeId, machineId, sessionId))
                .defaultIfEmpty(withoutSession);
    }

    private record RemoteDevice(String nodeId, String machineId, String remoteSessionId) {
    }

    private static AuditEntry tunnelStartEntry(ServerHttpRequest request, RemoteDevice device) {
        Map<String, Object> details = new HashMap<>();
        details.put(KIND.getKey(), tunnelKind(request));
        details.put(RELAY_ID.getKey(), queryValue(request, "id"));
        return deviceEntry(REMOTE_TUNNEL_START, device, details).outcome(SUCCESS).build();
    }

    private static String tunnelKind(ServerHttpRequest request) {
        if (request.getHeaders().containsHeader(VIEWER_HEADER)) {
            return "desktop_watch";
        }
        return switch (queryValue(request, "p")) {
            case "1", "6", "8", "9" -> "terminal";
            case "2" -> "desktop";
            case "5" -> "files";
            case null, default -> "relay";
        };
    }

    private static AuditEntry.AuditEntryBuilder deviceEntry(AuditAction action, RemoteDevice device,
                                                            Map<String, Object> details) {
        Map<String, Object> deviceDetails = new HashMap<>(details);
        if (device.machineId() == null) {
            deviceDetails.put(TOOL_NODE_ID.getKey(), device.nodeId());
        }
        return AuditEntry.builder()
                .action(action)
                .targetId(device.machineId())
                .deviceId(device.machineId())
                .remoteSessionId(device.remoteSessionId())
                .details(deviceDetails);
    }

    @RequiredArgsConstructor(access = AccessLevel.PRIVATE)
    public class Tunnel {

        private final ServerHttpRequest request;
        private final Mono<AuditEntry> start;

        public Mono<Void> recordStart() {
            return recordOutsideRequest(start.flatMap(entry -> auditRecorder.record(entry, request)));
        }

        public Mono<Void> recordEnd(Duration duration, String endReason) {
            Mono<Void> recorded = start
                    .map(entry -> endEntry(entry, duration, endReason))
                    .flatMap(entry -> auditRecorder.record(entry, request));
            return recordOutsideRequest(recorded);
        }

        private static AuditEntry endEntry(AuditEntry start, Duration duration, String endReason) {
            Map<String, Object> details = new HashMap<>(start.getDetails());
            details.put(DURATION_SECONDS.getKey(), duration.toSeconds());
            details.put(END_REASON.getKey(), endReason);
            return start.toBuilder().action(REMOTE_TUNNEL_END).details(details).build();
        }
    }

    public Mono<Void> recordMeshCommand(ServerHttpRequest request, JsonNode command) {
        if (!auditRecorder.isEnabled()) {
            return Mono.empty();
        }
        return switch (textOf(command, ACTION)) {
            case "poweraction" -> recordPowerChange(request, command);
            case "msg" -> recordClipboard(request, command);
            case null, default -> Mono.empty();
        };
    }

    private static String textOf(JsonNode command, String field) {
        JsonNode value = command.path(field);
        return value.isString() ? value.stringValue() : null;
    }

    private Mono<Void> recordPowerChange(ServerHttpRequest request, JsonNode command) {
        Map<String, Object> details = new HashMap<>();
        details.put(CONSOLE_ACTION.getKey(), powerActionOf(command));
        List<String> nodeIds = nodeIdsOf(command).toList();
        Mono<Void> recorded = remoteDevices(request, nodeIds)
                .map(device -> deviceEntry(REMOTE_POWER_CHANGE, device, details).outcome(SUCCESS).build())
                .collectList()
                .flatMap(entries -> auditRecorder.recordAll(entries, request));
        return recordOutsideRequest(recorded);
    }

    private static String powerActionOf(JsonNode command) {
        String actionType = command.path("actiontype").asString(null);
        return switch (actionType) {
            case "302" -> "wake";
            case "4" -> "sleep";
            case "3" -> "reset";
            case "2" -> "powerOff";
            case null, default -> actionType;
        };
    }

    private static Stream<String> nodeIdsOf(JsonNode command) {
        return command.path(NODE_IDS).valueStream()
                .filter(JsonNode::isString)
                .map(JsonNode::stringValue);
    }

    private Mono<Void> recordClipboard(ServerHttpRequest request, JsonNode command) {
        return switch (textOf(command, "type")) {
            case "getclip" -> recordClipboard(request, command, REMOTE_CLIPBOARD_VIEW, Map.of());
            case "setclip" -> {
                int byteCount = byteCountOf(textOf(command, "data"));
                yield recordClipboard(request, command, REMOTE_CLIPBOARD_SET, Map.of(BYTE_COUNT.getKey(), byteCount));
            }
            case null, default -> Mono.empty();
        };
    }

    private static int byteCountOf(String text) {
        return text == null ? 0 : text.getBytes(StandardCharsets.UTF_8).length;
    }

    private Mono<Void> recordClipboard(ServerHttpRequest request, JsonNode command, AuditAction action,
                                       Map<String, Object> details) {
        Mono<Void> recorded = remoteDevice(request, textOf(command, NODE_ID))
                .map(device -> deviceEntry(action, device, details).outcome(SUCCESS).build())
                .flatMap(entry -> auditRecorder.record(entry, request));
        return recordOutsideRequest(recorded);
    }

    public Mono<Void> recordCommandRefused(ServerHttpRequest request, JsonNode command) {
        if (!auditRecorder.isEnabled()) {
            return Mono.empty();
        }
        String commandName = textOf(command, ACTION);
        Stream<String> singleNodeId = Stream.ofNullable(textOf(command, NODE_ID));
        List<String> nodeIds = Stream.concat(singleNodeId, nodeIdsOf(command))
                .distinct()
                .toList();
        Flux<RemoteDevice> devices = nodeIds.isEmpty() ? Flux.just(NO_DEVICE) : remoteDevices(request, nodeIds);
        Mono<Void> recorded = devices
                .concatMap(device -> recordCommandRefused(request, device, commandName))
                .then();
        return recordOutsideRequest(recorded);
    }

    private Mono<Void> recordCommandRefused(ServerHttpRequest request, RemoteDevice device, String commandName) {
        AuditEntry entry = refusedCommandEntry(device, commandName);
        return auditRecorder.recordOnce(entry, request, commandName + ":" + device.nodeId());
    }

    private static AuditEntry refusedCommandEntry(RemoteDevice device, String commandName) {
        Map<String, Object> details = new HashMap<>();
        details.put(COMMAND.getKey(), commandName);
        return deviceEntry(REMOTE_CONTROL_COMMAND_REFUSE, device, details)
                .outcome(REFUSED)
                .reason(COMMAND_NOT_ALLOWED)
                .build();
    }
}
