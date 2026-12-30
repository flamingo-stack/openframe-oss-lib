package com.openframe.gateway.audit;

import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.JWTParser;
import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditOriginTool;
import com.openframe.data.document.audit.RemoteTunnelKind;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.model.audit.FleetAuditData;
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
import static com.openframe.data.document.audit.RemoteTunnelKind.DESKTOP;
import static com.openframe.data.document.audit.RemoteTunnelKind.DESKTOP_WATCH;
import static com.openframe.data.document.audit.RemoteTunnelKind.FILES;
import static com.openframe.data.document.audit.RemoteTunnelKind.RELAY;
import static com.openframe.data.document.audit.RemoteTunnelKind.TCP_FORWARD;
import static com.openframe.data.document.audit.RemoteTunnelKind.TERMINAL;
import static com.openframe.data.document.audit.RemoteTunnelKind.UDP_FORWARD;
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
    private static final Pattern INSTALLER_LINK_TOKEN = Pattern.compile("^(/api/installer/file/)[^/]+");
    private static final Pattern VALUE_FROM_TOKEN = Pattern.compile("^(Invalid issuer|Unsupported algorithm) .*");
    private static final RemoteDevice NO_DEVICE = new RemoteDevice(null, null, null);

    private final ReactiveAuditRecorder auditRecorder;
    private final ReactiveToolConnectionRepository toolConnectionRepository;
    private final ReactiveMachineRepository machineRepository;
    private final ObjectProvider<ActiveRemoteSessionLookup> remoteSessionLookup;

    public Mono<Void> recordInvalidTokenRefused(ServerHttpRequest request, String rawToken, String failedCheck) {
        Map<String, Object> details = claimedIdsOf(rawToken);
        details.put(REASON.getKey(), VALUE_FROM_TOKEN.matcher(failedCheck).replaceFirst("$1"));
        AuditEntry entry = refusedRequestEvent(AUTH_TOKEN_FAIL, INVALID_TOKEN, request)
                .details(details)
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

    public static AuditEntry.AuditEntryBuilder refusedRequestEvent(AuditAction action, String reason, ServerHttpRequest request) {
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
        String nodeId = queryParamOf(request, MESH_NODE_ID);
        AuditEntry entry = refusedRequestEvent(AUTH_ACCESS_REFUSE, ROLE_NOT_ALLOWED, request)
                .details(Collections.singletonMap(TOOL_NODE_ID.getKey(), nodeId))
                .build();
        return auditRecorder.recordOnce(entry, request, entry.getTargetId() + ":" + nodeId);
    }

    private static String queryParamOf(ServerHttpRequest request, String name) {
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
        ExceededLimit exceeded = exceededLimitOf(status);
        String path = pathOf(request);
        Map<String, Object> details = new HashMap<>(endpointDetails(request, path));
        details.put(METRIC.getKey(), exceeded.metric());
        details.put(LIMIT.getKey(), exceeded.limit());
        AuditEntry entry = AuditEntry.builder()
                .action(API_KEY_RATE_LIMIT_REFUSE)
                .outcome(FAILURE)
                .reason(TOO_MANY_REQUESTS_REASON)
                .targetId(apiKey.getKeyId())
                .targetName(apiKey.getName())
                .details(details)
                .build();
        return auditRecorder.recordOnce(entry, request, AuditActor.fromApiKey(apiKey), exceeded.metric());
    }

    private static ExceededLimit exceededLimitOf(RateLimitStatus status) {
        if (status.isDayExceeded()) {
            return new ExceededLimit("requestsPerDay", status.dayLimit());
        }
        return status.isHourExceeded()
                ? new ExceededLimit("requestsPerHour", status.hourLimit())
                : new ExceededLimit("requestsPerMinute", status.minuteLimit());
    }

    private record ExceededLimit(String metric, int limit) {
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

    /**
     * @param read a function that gets one record from Fleet by its address
     */
    public Mono<ResponseEntity<String>> runToolProxyCall(IntegratedTool tool, ServerHttpRequest request,
                                                         String toolPath, String body,
                                                         Function<String, Mono<ResponseEntity<String>>> read,
                                                         Mono<ResponseEntity<String>> work) {
        if (!auditRecorder.isEnabled()) {
            return work;
        }
        String method = request.getMethod().name();
        Optional<FleetProxyCall> fleetCall = FleetProxyCall.of(tool, method, toolPath, body);
        Mono<ResponseEntity<String>> recordedCall;
        if (fleetCall.isPresent()) {
            recordedCall = runFleetCall(fleetCall.get(), request, read, work);
        } else {
            recordedCall = work.delayUntil(response -> recordToolCall(tool, request, toolPath, response));
        }
        return runOutsideRequest(recordedCall);
    }

    private Mono<ResponseEntity<String>> runFleetCall(FleetProxyCall call, ServerHttpRequest request,
                                                      Function<String, Mono<ResponseEntity<String>>> read,
                                                      Mono<ResponseEntity<String>> work) {
        return readFleetRecordsBeforeCall(call, read)
                .flatMap(fleetBodiesBeforeChange -> work.delayUntil(
                        response -> recordFleetCall(call, request, response, fleetBodiesBeforeChange)));
    }

    private static Mono<Map<String, String>> readFleetRecordsBeforeCall(
            FleetProxyCall call, Function<String, Mono<ResponseEntity<String>>> read) {
        return Flux.fromIterable(call.pathsToRead())
                .concatMap(path -> readFleetBeforeCall(path, read))
                .collectMap(Map.Entry::getKey, Map.Entry::getValue);
    }

    private static Mono<Map.Entry<String, String>> readFleetBeforeCall(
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

    private Mono<Void> recordFleetCall(FleetProxyCall call, ServerHttpRequest request,
                                       ResponseEntity<String> response, Map<String, String> fleetBodiesBeforeChange) {
        Mono<List<AuditEntry>> entries = Mono.defer(() -> fleetEvents(call, request, response, fleetBodiesBeforeChange));
        return auditRecorder.recordAll(entries, request);
    }

    private Mono<List<AuditEntry>> fleetEvents(FleetProxyCall call, ServerHttpRequest request,
                                               ResponseEntity<String> response,
                                               Map<String, String> fleetBodiesBeforeChange) {
        FleetAuditData auditData = call.toAuditData(toToolAnswer(response), fleetBodiesBeforeChange);
        String tenantId = auditRecorder.tenantIdOf(request);
        return findMachineIdByAgentToolId(tenantId, ToolType.FLEET_MDM, auditData.hostIds())
                .zipWhen(machineIdByHostId -> findChangedDevices(tenantId, auditData, machineIdByHostId.values()),
                        auditData::events);
    }

    private static ToolAnswer toToolAnswer(ResponseEntity<String> response) {
        return new ToolAnswer(response.getStatusCode().value(), response.getBody());
    }

    private Mono<Map<String, String>> findMachineIdByAgentToolId(String tenantId, ToolType toolType, List<String> agentToolIds) {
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

    private Mono<List<Machine>> findChangedDevices(String tenantId, FleetAuditData auditData, Collection<String> machineIds) {
        if (!auditData.hasSeveralChangedDevices()) {
            return Mono.just(List.of());
        }
        Mono<List<Machine>> devices =
                machineRepository.findByTenantIdAndMachineIdIn(tenantId, machineIds).collectList();
        return tryFind("changed devices", devices).defaultIfEmpty(List.of());
    }

    private Mono<Void> recordToolCall(IntegratedTool tool, ServerHttpRequest request, String toolPath,
                                      ResponseEntity<String> response) {
        ToolAnswer answer = toToolAnswer(response);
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
        AuditEntry entry = toolEvent(TOOL_WS_SESSION_START, tool, details)
                .outcome(SUCCESS)
                .build();
        return auditRecorder.record(entry, request);
    }

    public TunnelAudit newTunnelAudit(ServerHttpRequest request) {
        String nodeId = queryParamOf(request, MESH_NODE_ID);
        Mono<AuditEntry> start = findRemoteDevice(request, nodeId)
                .map(device -> tunnelStartEvent(request, device))
                .cache();
        return new TunnelAudit(request, start);
    }

    private Mono<RemoteDevice> findRemoteDevice(ServerHttpRequest request, String nodeId) {
        return nodeId == null ? Mono.just(NO_DEVICE) : findRemoteDevices(request, List.of(nodeId)).next();
    }

    private Flux<RemoteDevice> findRemoteDevices(ServerHttpRequest request, List<String> nodeIds) {
        String tenantId = auditRecorder.tenantIdOf(request);
        return findMachineIdByAgentToolId(tenantId, ToolType.MESHCENTRAL, nodeIds)
                .zipWhen(machineIdByNodeId -> findSessionIdByMachineId(tenantId, machineIdByNodeId.values()),
                        (machineIdByNodeId, sessionIdByMachineId) ->
                                newRemoteDevices(nodeIds, machineIdByNodeId, sessionIdByMachineId))
                .flatMapIterable(Function.identity());
    }

    private Mono<Map<String, String>> findSessionIdByMachineId(String tenantId, Collection<String> machineIds) {
        ActiveRemoteSessionLookup lookup = remoteSessionLookup.getIfAvailable();
        if (machineIds.isEmpty() || lookup == null) {
            return Mono.just(Map.of());
        }
        return tryFind("remote sessions", lookup.sessionIdByMachineId(tenantId, Set.copyOf(machineIds)))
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
        String tcpAddress = forwardingAddressOf(request, "tcp");
        String udpAddress = forwardingAddressOf(request, "udp");
        Map<String, Object> details = new HashMap<>();
        details.put(KIND.getKey(), tunnelKind(request, tcpAddress, udpAddress).getValue());
        details.put(RELAY_ID.getKey(), queryParamOf(request, "id"));
        details.put(TO.getKey(), ObjectUtils.firstNonNull(tcpAddress, udpAddress));
        return deviceEvent(REMOTE_TUNNEL_REQUEST, device, details)
                .outcome(SUCCESS)
                .build();
    }

    private static String forwardingAddressOf(ServerHttpRequest request, String protocol) {
        String port = queryParamOf(request, protocol + "port");
        String host = Objects.requireNonNullElse(queryParamOf(request, protocol + "addr"), "127.0.0.1");
        return port == null ? null : host + ":" + port;
    }

    private static RemoteTunnelKind tunnelKind(ServerHttpRequest request, String tcpAddress, String udpAddress) {
        if (request.getHeaders().containsHeader(VIEWER_HEADER)) {
            return DESKTOP_WATCH;
        }
        if (tcpAddress != null) {
            return TCP_FORWARD;
        }
        if (udpAddress != null) {
            return UDP_FORWARD;
        }
        String protocol = queryParamOf(request, "p");
        return switch (protocol) {
            case "1", "6", "8", "9" -> TERMINAL;
            case "2" -> DESKTOP;
            case "5" -> FILES;
            case null -> RELAY;
            default -> unknownTunnelKind(protocol);
        };
    }

    private static RemoteTunnelKind unknownTunnelKind(String protocol) {
        log.error("Unknown MeshCentral connection type {}, the audit event is stored with the kind {}", protocol, RELAY);
        return RELAY;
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
    public class TunnelAudit {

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
            return start.toBuilder()
                    .action(REMOTE_TUNNEL_BROWSER_END)
                    .details(details)
                    .build();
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
        return recordCommandRelayed(request, command, REMOTE_POWER_CHANGE_REQUEST, details);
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

    private Mono<Void> recordCommandRelayed(ServerHttpRequest request, JsonNode command, AuditAction action,
                                            Map<String, Object> details) {
        Mono<List<AuditEntry>> entries = findRemoteDevices(request, nodeIdsOf(command))
                .map(device -> relayedCommandEvent(action, device, details))
                .collectList();
        return auditRecorder.recordAll(entries, request);
    }

    private static List<String> nodeIdsOf(JsonNode command) {
        return Stream.concat(Stream.of(command.path(MESH_NODE_ID)), command.path(MESH_NODE_IDS).valueStream())
                .filter(JsonNode::isString)
                .map(JsonNode::stringValue)
                .distinct()
                .toList();
    }

    private static AuditEntry relayedCommandEvent(AuditAction action, RemoteDevice device,
                                                  Map<String, Object> details) {
        return deviceEvent(action, device, details)
                .outcome(SUCCESS)
                .build();
    }

    private Mono<Void> recordClipboard(ServerHttpRequest request, JsonNode command) {
        return switch (command.path("type").stringValue(null)) {
            case "getclip" -> recordCommandRelayed(request, command, REMOTE_CLIPBOARD_VIEW_REQUEST, Map.of());
            case "setclip" ->
                    recordCommandRelayed(request, command, REMOTE_CLIPBOARD_SET_REQUEST, clipboardSize(command));
            case null, default -> Mono.empty();
        };
    }

    private static Map<String, Object> clipboardSize(JsonNode command) {
        String text = command.path("data").stringValue("");
        int byteCount = ByteBufUtil.utf8Bytes(text);
        return Map.of(BYTE_COUNT.getKey(), byteCount);
    }

    public Mono<Void> recordCommandRefused(ServerHttpRequest request, JsonNode command) {
        String commandName = command.path(MESH_ACTION).stringValue(null);
        List<String> nodeIds = nodeIdsOf(command);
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
