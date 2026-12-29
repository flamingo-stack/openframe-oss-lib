package com.openframe.gateway.config.ws;

import com.openframe.gateway.security.access.MeshCentralDeviceGuard;
import com.openframe.gateway.security.access.MeshCentralDeviceScope;
import lombok.extern.slf4j.Slf4j;
import org.reactivestreams.Publisher;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferFactory;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.web.reactive.socket.CloseStatus;
import org.springframework.web.reactive.socket.HandshakeInfo;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.WebSocketMessage.Type;
import org.springframework.web.reactive.socket.WebSocketSession;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Keeps a person limited to some customers to their own devices on MeshCentral's control channel
 * ({@code control.ashx}, CU-17tkuw6jdu2). The gateway holds a MeshCentral site-admin session there, so MeshCentral
 * itself checks no device: this is where the remote window picks a device, by the {@code msg}/{@code tunnel} command
 * that tells the device's agent to join a relay, and where power actions and clipboard reads name theirs.
 * <p>
 * Every browser frame is read as MeshCentral reads it (a JSON command, text or binary). A command whose
 * {@code nodeid} or {@code nodeids} name a device outside the person's customers, a command not known to name no
 * device ({@link #NO_DEVICE_ACTIONS}) that names none, and a frame that is no such command (no JSON object, no
 * {@code action}, a key given twice) are refused: dropped with
 * {@link MeshCentralDeviceGuard#enforcing() enforce}, logged and relayed in shadow. A lookup that fails or takes longer
 * than {@link #LOOKUP_TIMEOUT} refuses too. Each device is looked up once per socket. Responses ({@link #send}) are
 * relayed untouched.
 * <p>
 * Enforcing, the frame waits for the lookup, so it is copied first: Reactor Netty releases the received buffer once
 * the frame is handed on, before the proxy downstream retains it. Control commands are small, so the copy is cheap,
 * and frames keep their order. Observing, frames are relayed at once and the lookup only logs.
 * <p>
 * Wrapped only around a limited person's control socket; people with every customer never meet it.
 */
@Slf4j
public class MeshControlDeviceScopeWebSocketSessionDecorator implements WebSocketSession {

    /** How long a command waits for its device lookup before it is refused. */
    static final Duration LOOKUP_TIMEOUT = Duration.ofSeconds(5);

    /** Commands that name no device: keepalive, the relay cookies and MeshCentral's echo of the URL arguments. */
    static final Set<String> NO_DEVICE_ACTIONS = Set.of("ping", "pong", "authcookie", "urlargs");

    private static final String NONE = "-";

    private final WebSocketSession webSocketSession;
    private final String path;
    private final MeshCentralDeviceGuard guard;
    private final MeshCentralDeviceScope devices;
    /** Duplicate keys refused: Jackson and MeshCentral's {@code JSON.parse} must never read different devices. */
    private final ObjectReader commandReader;
    /** Each device's answer, for this socket's lifetime. */
    private final Map<String, Boolean> inScopeByNodeId = new ConcurrentHashMap<>();

    public MeshControlDeviceScopeWebSocketSessionDecorator(WebSocketSession webSocketSession, String path,
                                                           MeshCentralDeviceGuard guard, MeshCentralDeviceScope devices,
                                                           ObjectMapper objectMapper) {
        this.webSocketSession = webSocketSession;
        this.path = path;
        this.guard = guard;
        this.devices = devices;
        this.commandReader = objectMapper.reader().with(StreamReadFeature.STRICT_DUPLICATE_DETECTION);
    }

    @Override
    public Flux<WebSocketMessage> receive() {
        if (guard.enforcing()) {
            return webSocketSession.receive().map(MeshControlDeviceScopeWebSocketSessionDecorator::detached)
                    .concatMap(this::checked);
        }
        return webSocketSession.receive().doOnNext(this::observe);
    }

    @Override
    public Mono<Void> send(Publisher<WebSocketMessage> messages) {
        return webSocketSession.send(messages);
    }

    /** The frame relayed when every device it names is inside the scope, else nothing. */
    private Mono<WebSocketMessage> checked(WebSocketMessage message) {
        if (!isCommandFrame(message)) {
            return Mono.just(message);
        }
        Command command = commandOf(message.getPayloadAsText());
        if (command.problem() != null) {
            log.warn("Mesh control command refused, dropped: {} action={} caller={} path={} tenant={}",
                    command.problem(), command.actionOrNone(), guard.caller(), path, tenantOrNone());
            return Mono.empty();
        }
        return inScope(command)
                .flatMap(inside -> inside ? Mono.just(message) : dropOutside(command));
    }

    /** Shadow: relays the frame as it is and logs what enforce would drop, without waiting for the lookup. */
    private void observe(WebSocketMessage message) {
        if (!isCommandFrame(message)) {
            return;
        }
        Command command = commandOf(message.getPayloadAsText());
        if (command.problem() != null) {
            log.warn("Access shadow: would drop MeshCentral control command: {} action={} caller={} path={} tenant={}",
                    command.problem(), command.actionOrNone(), guard.caller(), path, tenantOrNone());
            return;
        }
        inScope(command)
                .filter(inside -> !inside)
                .subscribe(outside -> log.warn("Access shadow: would drop MeshCentral control command to a device "
                                + "outside the caller's customers action={} nodeids={} caller={} path={} tenant={}",
                        command.actionOrNone(), command.nodeIds(), guard.caller(), path, tenantOrNone()));
    }

    private Mono<WebSocketMessage> dropOutside(Command command) {
        log.warn("Mesh control command to a device outside the caller's customers, dropped action={} nodeids={} "
                + "caller={} path={} tenant={}", command.actionOrNone(), command.nodeIds(), guard.caller(), path,
                tenantOrNone());
        return Mono.empty();
    }

    /** Whether every device the command names is inside the scope; false when a lookup fails or hangs. */
    private Mono<Boolean> inScope(Command command) {
        return Flux.fromIterable(command.nodeIds())
                .concatMap(this::inScope)
                .all(Boolean::booleanValue)
                .timeout(LOOKUP_TIMEOUT)
                .onErrorResume(failure -> {
                    log.error("Mesh control command refused: could not read the customer of devices {} action={} "
                            + "caller={} path={} tenant={}", command.nodeIds(), command.actionOrNone(), guard.caller(),
                            path, tenantOrNone(), failure);
                    return Mono.just(false);
                });
    }

    private Mono<Boolean> inScope(String nodeId) {
        Boolean known = inScopeByNodeId.get(nodeId);
        if (known != null) {
            return Mono.just(known);
        }
        return devices.includes(guard.scope(), guard.tenantId(), nodeId)
                .doOnNext(inside -> inScopeByNodeId.put(nodeId, inside));
    }

    /**
     * What the command is and which devices it names, as MeshCentral reads them: {@code nodeid} for {@code msg} and
     * the device commands, {@code nodeids} for power actions and wake. A JSON {@code null} names nothing, as in
     * MeshCentral; any other non-string id is a problem.
     */
    Command commandOf(String payload) {
        JsonNode node;
        try {
            node = commandReader.readTree(payload);
        } catch (Exception e) {
            return Command.problem(null, "not a JSON command");
        }
        if (node == null || !node.isObject()) {
            return Command.problem(null, "not a JSON object");
        }
        JsonNode actionNode = node.get("action");
        String action = actionNode != null && actionNode.isString() ? actionNode.asString() : null;
        if (action == null) {
            return Command.problem(null, "the frame carries no action");
        }
        Set<String> nodeIds = new LinkedHashSet<>();
        JsonNode nodeId = node.get("nodeid");
        if (nodeId != null && !nodeId.isNull()) {
            if (!nodeId.isString()) {
                return Command.problem(action, "nodeid is not a string");
            }
            nodeIds.add(nodeId.asString());
        }
        JsonNode many = node.get("nodeids");
        if (many != null && !many.isNull()) {
            if (!many.isArray()) {
                return Command.problem(action, "nodeids is not an array");
            }
            for (JsonNode element : many) {
                if (!element.isString()) {
                    return Command.problem(action, "nodeids holds a non-string");
                }
                nodeIds.add(element.asString());
            }
        }
        if (nodeIds.isEmpty() && !NO_DEVICE_ACTIONS.contains(action)) {
            return Command.problem(action, "the command names no device");
        }
        return new Command(action, new ArrayList<>(nodeIds), null);
    }

    /** MeshCentral parses text and binary frames alike; ping and pong carry no command. */
    private static boolean isCommandFrame(WebSocketMessage message) {
        return message.getType() == Type.TEXT || message.getType() == Type.BINARY;
    }

    /** A copy of the frame on a heap buffer, so it outlives the received one Reactor Netty releases. */
    private static WebSocketMessage detached(WebSocketMessage message) {
        DataBuffer payload = message.getPayload();
        byte[] bytes = new byte[payload.readableByteCount()];
        payload.read(bytes);
        return new WebSocketMessage(message.getType(), DefaultDataBufferFactory.sharedInstance.wrap(bytes));
    }

    private String tenantOrNone() {
        return guard.tenantId() == null ? NONE : guard.tenantId();
    }

    /**
     * A command read from a frame.
     *
     * @param action  its {@code action}, null when it has none
     * @param nodeIds the devices it names, each once
     * @param problem why it is refused without a lookup; null when it is not
     */
    record Command(String action, List<String> nodeIds, String problem) {

        static Command problem(String action, String problem) {
            return new Command(action, List.of(), problem);
        }

        String actionOrNone() {
            return action == null ? NONE : action;
        }
    }

    @Override
    public String getId() {
        return webSocketSession.getId();
    }

    @Override
    public HandshakeInfo getHandshakeInfo() {
        return webSocketSession.getHandshakeInfo();
    }

    @Override
    public DataBufferFactory bufferFactory() {
        return webSocketSession.bufferFactory();
    }

    @Override
    public Map<String, Object> getAttributes() {
        return webSocketSession.getAttributes();
    }

    @Override
    public boolean isOpen() {
        return webSocketSession.isOpen();
    }

    @Override
    public Mono<Void> close() {
        return webSocketSession.close();
    }

    @Override
    public Mono<Void> close(CloseStatus status) {
        return webSocketSession.close(status);
    }

    @Override
    public Mono<CloseStatus> closeStatus() {
        return webSocketSession.closeStatus();
    }

    @Override
    public WebSocketMessage textMessage(String payload) {
        return webSocketSession.textMessage(payload);
    }

    @Override
    public WebSocketMessage binaryMessage(Function<DataBufferFactory, DataBuffer> payloadFactory) {
        return webSocketSession.binaryMessage(payloadFactory);
    }

    @Override
    public WebSocketMessage pingMessage(Function<DataBufferFactory, DataBuffer> payloadFactory) {
        return webSocketSession.pingMessage(payloadFactory);
    }

    @Override
    public WebSocketMessage pongMessage(Function<DataBufferFactory, DataBuffer> payloadFactory) {
        return webSocketSession.pongMessage(payloadFactory);
    }
}
