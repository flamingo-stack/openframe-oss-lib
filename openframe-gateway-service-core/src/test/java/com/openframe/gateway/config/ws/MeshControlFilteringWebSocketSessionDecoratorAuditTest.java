package com.openframe.gateway.config.ws;

import com.openframe.gateway.audit.GatewayAudit;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.buffer.UnpooledByteBufAllocator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.core.io.buffer.NettyDataBufferFactory;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.WebSocketSession;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.test.publisher.PublisherProbe;
import reactor.util.context.Context;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MeshControlFilteringWebSocketSessionDecoratorAuditTest {

    private static final String CONTROL_PATH = "/ws/tools/meshcentral-server/control.ashx";
    private static final ServerHttpRequest REQUEST = MockServerHttpRequest.get(CONTROL_PATH).build();
    private static final JsonMapper JSON = new JsonMapper();
    private static final String POWER_ACTION = "{\"action\":\"poweraction\"}";
    private static final String PING = "{\"action\":\"ping\"}";
    private static final String NOT_ALLOWED = "{\"action\":\"serverconsole\"}";

    @Mock private WebSocketSession session;
    @Mock private GatewayAudit gatewayAudit;

    @Test
    void receive_serverReleasesTheFrameWhileItIsRecorded_stillRelaysTheCommand() {
        // setup
        ByteBuf frame = bufferOf(POWER_ACTION);
        Sinks.Empty<Void> recording = Sinks.empty();
        when(session.bufferFactory()).thenReturn(new DefaultDataBufferFactory());
        when(gatewayAudit.recordMeshCommand(REQUEST, JSON.readTree(POWER_ACTION))).thenReturn(recording.asMono());
        List<String> relayed = relayedFrom(frame);

        // execution
        frame.release();
        recording.tryEmitEmpty();

        // verifications
        assertThat(relayed).containsExactly(POWER_ACTION);
    }

    @Test
    void receive_firstCommandIsRecordedSlowly_keepsTheOrderOfTheCommands() {
        // setup
        Sinks.Empty<Void> recording = Sinks.empty();
        when(session.bufferFactory()).thenReturn(new DefaultDataBufferFactory());
        when(gatewayAudit.recordMeshCommand(REQUEST, JSON.readTree(POWER_ACTION))).thenReturn(recording.asMono());
        when(gatewayAudit.recordMeshCommand(REQUEST, JSON.readTree(PING))).thenReturn(Mono.empty());
        List<String> relayed = relayedFrom(bufferOf(POWER_ACTION), bufferOf(PING));

        // execution
        recording.tryEmitEmpty();

        // verifications
        assertThat(relayed).containsExactly(POWER_ACTION, PING);
    }

    @Test
    void receive_commandNotAllowed_isRecordedAndLeavesTheFrameForTheServerToRelease() {
        // setup
        ByteBuf frame = bufferOf(NOT_ALLOWED);
        PublisherProbe<Void> refused = PublisherProbe.empty();
        when(gatewayAudit.recordCommandRefused(REQUEST, JSON.readTree(NOT_ALLOWED))).thenReturn(refused.mono());

        // execution
        List<String> relayed = relayedFrom(frame);

        // verifications
        assertThat(relayed).isEmpty();
        assertThat(refused.wasSubscribed()).isTrue();
        assertThat(frame.refCnt()).isEqualTo(1);
    }

    @Test
    void receive_command_isRecordedInTheContextOfTheRequest() {
        // setup
        List<String> domains = new ArrayList<>();
        when(session.bufferFactory()).thenReturn(new DefaultDataBufferFactory());
        when(gatewayAudit.recordMeshCommand(REQUEST, JSON.readTree(POWER_ACTION))).thenReturn(Mono.deferContextual(
                context -> Mono.fromRunnable(() -> domains.add(context.get("sharedDomain")))));

        // execution
        relayedFrom(bufferOf(POWER_ACTION));

        // verifications
        assertThat(domains).containsExactly("qa");
    }

    private List<String> relayedFrom(ByteBuf... frames) {
        NettyDataBufferFactory netty = new NettyDataBufferFactory(UnpooledByteBufAllocator.DEFAULT);
        when(session.receive()).thenReturn(Flux.fromArray(frames)
                .map(frame -> new WebSocketMessage(WebSocketMessage.Type.TEXT, netty.wrap(frame))));
        MeshControlCommandProperties properties = new MeshControlCommandProperties();
        properties.setEnabled(true);
        properties.setEnforce(true);
        MeshControlFilteringWebSocketSessionDecorator decorator = new MeshControlFilteringWebSocketSessionDecorator(
                session, CONTROL_PATH, "tenant-1", properties, JSON, REQUEST, gatewayAudit, Context.of("sharedDomain", "qa"));
        List<String> relayed = new ArrayList<>();
        decorator.receive().map(WebSocketMessage::getPayloadAsText).subscribe(relayed::add);
        return relayed;
    }

    private static ByteBuf bufferOf(String text) {
        return Unpooled.copiedBuffer(text, StandardCharsets.UTF_8);
    }
}
