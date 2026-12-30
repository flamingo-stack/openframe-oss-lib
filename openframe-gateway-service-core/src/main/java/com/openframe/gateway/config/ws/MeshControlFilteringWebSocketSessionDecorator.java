package com.openframe.gateway.config.ws;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.openframe.gateway.audit.GatewayAudit;
import lombok.extern.slf4j.Slf4j;
import org.reactivestreams.Publisher;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferFactory;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.reactive.socket.CloseStatus;
import org.springframework.web.reactive.socket.HandshakeInfo;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.WebSocketMessage.Type;
import org.springframework.web.reactive.socket.WebSocketSession;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.util.context.ContextView;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/**
 * Drops MeshCentral control-channel commands that are not on the allowlist.
 * <p>
 * Applied to the client-side session, so {@link #receive()} is the browser &rarr; MeshCentral
 * direction — the only one a user controls. Responses ({@link #send}) are relayed untouched.
 * <p>
 * A dropped frame is simply not forwarded; MeshCentral never sees it and therefore never answers,
 * which is how it already behaves for a command a user lacks rights for. The buffer of a dropped
 * frame must not be released here: reactor-netty releases every received frame itself, and a second
 * release ends the session.
 *
 * @see MeshControlCommandProperties
 */
@Slf4j
public class MeshControlFilteringWebSocketSessionDecorator implements WebSocketSession {

    private final WebSocketSession webSocketSession;
    private final String path;
    private final String tenant;
    private final MeshControlCommandProperties props;
    private final ObjectMapper objectMapper;
    private final ServerHttpRequest request;
    private final GatewayAudit gatewayAudit;
    private final ContextView context;
    /** A frame that is not a JSON command is almost always a tunnel this filter should not have been
     *  wrapped around, and a tunnel carries thousands of frames: log it once, not once per frame. */
    private final AtomicBoolean nonJsonLogged = new AtomicBoolean(false);

    public MeshControlFilteringWebSocketSessionDecorator(WebSocketSession webSocketSession, String path, String tenant,
                                                         MeshControlCommandProperties props, ObjectMapper objectMapper,
                                                         ServerHttpRequest request, GatewayAudit gatewayAudit,
                                                         ContextView context) {
        this.webSocketSession = webSocketSession;
        this.path = path;
        this.tenant = tenant == null ? "-" : tenant;
        this.props = props;
        this.objectMapper = objectMapper;
        this.request = request;
        this.gatewayAudit = gatewayAudit;
        this.context = context;
    }

    @Override
    public Flux<WebSocketMessage> receive() {
        return webSocketSession.receive().filter(this::relay);
    }

    @Override
    public Mono<Void> send(Publisher<WebSocketMessage> messages) {
        return webSocketSession.send(messages);
    }

    /**
     * @return true to relay the frame, false to drop it.
     */
    private boolean relay(WebSocketMessage message) {
        // Re-read the switch per frame rather than trusting the decision made when the session was
        // wrapped: this is the rollback control, and flipping it off must take effect on sessions
        // that are already open, not only on new ones. It also means the filter is inert if it is
        // ever constructed from somewhere that did not check.
        if (!props.isEnabled()) {
            return true;
        }
        // BINARY is inspected as well as TEXT. MeshCentral does not look at the frame type: the
        // control handler runs JSON.parse(msg.toString('utf8')) on whatever arrives (meshuser.js),
        // so a command sent as a Blob from the browser console would otherwise walk straight past
        // this filter. PING/PONG are keepalive and carry no command.
        if (message.getType() != Type.TEXT && message.getType() != Type.BINARY) {
            return true;
        }
        boolean blockingEnabled = props.isEnforce();
        JsonNode command;
        try {
            // getPayloadAsText() neither advances the reader index nor releases the buffer, so the
            // relayed message stays intact.
            command = objectMapper.readTree(message.getPayloadAsText());
        } catch (Exception e) {
            // Not JSON, or unparseable. Fail closed when enforcing: everything the frontend sends on
            // this channel is JSON with an action, so anything else is not a command we know how to
            // vet. Worth looking at: it means either a probe or an endpoint that belongs in
            // tunnelSuffixes, and in the second case enforcing would break that feature.
            if (nonJsonLogged.compareAndSet(false, true)) {
                String outcome = blockingEnabled ? "dropping" : "relaying";
                log.warn("Mesh control frame is not a JSON command, {} (logged once per session) path={} tenant={} : {}",
                        outcome, path, tenant, e.toString());
            }
            return !blockingEnabled;
        }
        String action = command.path("action").stringValue(null);
        boolean allowed = props.isAllowedAction(action);
        boolean relayed = allowed || !blockingEnabled;
        if (!allowed) {
            String outcome = relayed ? "relayed (enforce=false)" : "dropped";
            log.warn("Mesh control command not allowed, {} action={} path={} tenant={}", outcome, action, path, tenant);
        }
        Mono<Void> recorded = relayed
                ? gatewayAudit.recordMeshCommand(request, command)
                : gatewayAudit.recordCommandRefused(request, command);
        recorded.contextWrite(context).subscribe();
        return relayed;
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
