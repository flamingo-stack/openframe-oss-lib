package com.openframe.gateway.config.ws;

import com.openframe.gateway.audit.GatewayAudit;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.buffer.UnpooledByteBufAllocator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.io.buffer.NettyDataBufferFactory;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.WebSocketSession;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.publisher.PublisherProbe;
import reactor.util.context.Context;
import reactor.util.context.ContextView;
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
    private static final String NOT_ALLOWED = "{\"action\":\"serverconsole\"}";

    @Mock private WebSocketSession session;
    @Mock private GatewayAudit gatewayAudit;

    private String domainOfTheRecord;

    @Test
    @Timeout(5)
    void receive_commandIsStillBeingRecorded_isRelayedAtOnce() {
        // setup
        powerActionIsRecordedBy(Mono.never());

        // execution
        List<String> relayed = relayedFrom(bufferOf(POWER_ACTION));

        // verifications
        assertThat(relayed).containsExactly(POWER_ACTION);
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
        powerActionIsRecordedBy(Mono.deferContextual(this::keepDomain));

        // execution
        relayedFrom(bufferOf(POWER_ACTION));

        // verifications
        assertThat(domainOfTheRecord).isEqualTo("qa");
    }

    private void powerActionIsRecordedBy(Mono<Void> recording) {
        when(gatewayAudit.recordMeshCommand(REQUEST, JSON.readTree(POWER_ACTION))).thenReturn(recording);
    }

    private Mono<Void> keepDomain(ContextView context) {
        domainOfTheRecord = context.get("sharedDomain");
        return Mono.empty();
    }

    private List<String> relayedFrom(ByteBuf frame) {
        NettyDataBufferFactory netty = new NettyDataBufferFactory(UnpooledByteBufAllocator.DEFAULT);
        WebSocketMessage message = new WebSocketMessage(WebSocketMessage.Type.TEXT, netty.wrap(frame));
        when(session.receive()).thenReturn(Flux.just(message));
        MeshControlCommandProperties properties = new MeshControlCommandProperties();
        properties.setEnabled(true);
        properties.setEnforce(true);
        MeshControlFilteringWebSocketSessionDecorator decorator = new MeshControlFilteringWebSocketSessionDecorator(
                session, CONTROL_PATH, "tenant-1", properties, JSON, REQUEST, gatewayAudit,
                Context.of("sharedDomain", "qa"));
        List<String> relayed = new ArrayList<>();
        decorator.receive().map(WebSocketMessage::getPayloadAsText).subscribe(relayed::add);
        return relayed;
    }

    private static ByteBuf bufferOf(String text) {
        return Unpooled.copiedBuffer(text, StandardCharsets.UTF_8);
    }
}
