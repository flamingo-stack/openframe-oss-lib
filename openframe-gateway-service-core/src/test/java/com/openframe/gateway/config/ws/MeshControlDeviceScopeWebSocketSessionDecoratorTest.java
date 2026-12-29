package com.openframe.gateway.config.ws;

import com.openframe.gateway.security.access.MeshCentralDeviceGuard;
import com.openframe.gateway.security.access.MeshCentralDeviceScope;
import com.openframe.security.access.AccessMode;
import com.openframe.security.access.CustomerScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.WebSocketSession;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** A limited person's MeshCentral control channel, kept to the devices of their customers (CU-17tkuw6jdu2). */
@ExtendWith(OutputCaptureExtension.class)
class MeshControlDeviceScopeWebSocketSessionDecoratorTest {

    private static final DefaultDataBufferFactory BUFFERS = new DefaultDataBufferFactory();
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String PATH = "/ws/tools/meshcentral-server/control.ashx";
    private static final String MINE = "node//mine0000";
    private static final String THEIRS = "node//theirs00";
    private static final CustomerScope ORG_A = CustomerScope.of(Set.of("org-a"));

    private final MeshCentralDeviceScope devices = mock(MeshCentralDeviceScope.class);

    MeshControlDeviceScopeWebSocketSessionDecoratorTest() {
        when(devices.includes(eq(ORG_A), any(), eq(MINE))).thenReturn(Mono.just(true));
        when(devices.includes(eq(ORG_A), any(), eq(THEIRS))).thenReturn(Mono.just(false));
    }

    @Test
    void enforce_aTunnelToTheirDevice_isRelayed() {
        String tunnel = tunnel(MINE);

        assertThat(enforce(tunnel)).containsExactly(tunnel);
    }

    @Test
    void enforce_aTunnelToAnotherCustomersDevice_isDropped(CapturedOutput output) {
        assertThat(enforce(tunnel(THEIRS))).isEmpty();

        assertThat(output).contains("outside the caller's customers, dropped action=msg").contains(THEIRS);
    }

    /** Clipboard, power and wake commands name their devices too. */
    @Test
    void enforce_everyDeviceCommand_isKeptToTheirDevices() {
        String getclipMine = "{\"action\":\"msg\",\"type\":\"getclip\",\"nodeid\":\"" + MINE + "\",\"responseid\":\"1\"}";
        String getclipTheirs = "{\"action\":\"msg\",\"type\":\"getclip\",\"nodeid\":\"" + THEIRS + "\"}";
        String powerMine = "{\"action\":\"poweraction\",\"nodeids\":[\"" + MINE + "\"],\"actiontype\":3}";
        String powerMixed = "{\"action\":\"poweraction\",\"nodeids\":[\"" + MINE + "\",\"" + THEIRS + "\"],\"actiontype\":3}";
        String wakeTheirs = "{\"action\":\"wake\",\"nodeids\":[\"" + THEIRS + "\"]}";

        assertThat(enforce(getclipMine, getclipTheirs, powerMine, powerMixed, wakeTheirs))
                .containsExactly(getclipMine, powerMine);
    }

    @Test
    void enforce_commandsThatNameNoDevice_areRelayedWithoutALookup() {
        String ping = "{\"action\":\"ping\"}";
        String authcookie = "{\"action\":\"authcookie\"}";

        assertThat(enforce(ping, authcookie)).containsExactly(ping, authcookie);
        verifyNoInteractions(devices);
    }

    /** Anything MeshCentral might read another device from, or a command that should name one and does not. */
    @ParameterizedTest
    @ValueSource(strings = {"{\"action\":\"msg\",\"type\":\"tunnel\",\"value\":\"*/meshrelay.ashx?id=1\"}",
            "{\"action\":\"poweraction\",\"nodeids\":[],\"actiontype\":3}",
            "{\"action\":\"msg\",\"nodeid\":[\"" + MINE + "\"]}",
            "{\"action\":\"msg\",\"nodeid\":42}",
            "{\"action\":\"poweraction\",\"nodeids\":\"" + MINE + "\"}",
            "{\"action\":\"poweraction\",\"nodeids\":[\"" + MINE + "\",7]}",
            "{\"action\":\"msg\",\"nodeid\":\"" + MINE + "\",\"nodeid\":\"" + THEIRS + "\"}",
            "{\"nodeid\":\"" + MINE + "\"}",
            "not json", "[\"msg\"]", "{\"action\":\"something-new\"}"})
    void enforce_framesWithoutASingleReadableDevice_areDropped(String frame) {
        assertThat(enforce(frame)).isEmpty();
    }

    /** A short id MeshCentral would complete itself is not looked up as-is: the lookup answers outside. */
    @Test
    void enforce_aShortNodeId_isLookedUpAndRefused() {
        when(devices.includes(eq(ORG_A), any(), eq("mine0000"))).thenReturn(Mono.just(false));

        assertThat(enforce(tunnel("mine0000"))).isEmpty();
    }

    @Test
    void enforce_aFailingLookup_drops(CapturedOutput output) {
        when(devices.includes(eq(ORG_A), any(), eq("node//broken00"))).thenReturn(Mono.error(new IllegalStateException("down")));

        assertThat(enforce(tunnel("node//broken00"))).isEmpty();

        assertThat(output).contains("could not read the customer of devices [node//broken00]");
    }

    @Test
    void enforce_aHangingLookup_dropsAfterTheTimeout() {
        when(devices.includes(eq(ORG_A), any(), eq("node//hanging0"))).thenReturn(Mono.never());
        MeshControlDeviceScopeWebSocketSessionDecorator decorator = decorator(AccessMode.ENFORCE, tunnel("node//hanging0"));

        StepVerifier.withVirtualTime(() -> decorator.receive().map(WebSocketMessage::getPayloadAsText))
                .expectSubscription()
                .thenAwait(MeshControlDeviceScopeWebSocketSessionDecorator.LOOKUP_TIMEOUT)
                .expectComplete()
                .verify(Duration.ofSeconds(5));
    }

    @Test
    void enforce_eachDevice_isLookedUpOncePerSocket() {
        assertThat(enforce(tunnel(MINE), tunnel(MINE), tunnel(THEIRS), tunnel(THEIRS))).containsExactly(tunnel(MINE), tunnel(MINE));

        verify(devices, times(1)).includes(eq(ORG_A), any(), eq(MINE));
        verify(devices, times(1)).includes(eq(ORG_A), any(), eq(THEIRS));
    }

    /** Frames keep their order while one waits for its lookup. */
    @Test
    void enforce_framesKeepTheirOrder() {
        when(devices.includes(eq(ORG_A), any(), eq("node//slow0000")))
                .thenReturn(Mono.just(true).delayElement(Duration.ofMillis(50)));
        String slow = tunnel("node//slow0000");
        String ping = "{\"action\":\"ping\"}";

        assertThat(enforce(slow, ping, tunnel(MINE))).containsExactly(slow, ping, tunnel(MINE));
    }

    /** MeshCentral parses a binary frame as it does a text one. */
    @Test
    void enforce_binaryFrames_areCheckedToo() {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.receive()).thenReturn(Flux.just(binary(tunnel(THEIRS)), binary(tunnel(MINE))));
        MeshControlDeviceScopeWebSocketSessionDecorator decorator = new MeshControlDeviceScopeWebSocketSessionDecorator(
                session, PATH, guard(AccessMode.ENFORCE), devices, MAPPER);

        List<WebSocketMessage> relayed = decorator.receive().collectList().block();

        assertThat(relayed).hasSize(1);
        assertThat(relayed.getFirst().getType()).isEqualTo(WebSocketMessage.Type.BINARY);
        assertThat(relayed.getFirst().getPayloadAsText()).isEqualTo(tunnel(MINE));
    }

    /** The relayed frame is a copy, so it outlives the received buffer the server releases. */
    @Test
    void enforce_aRelayedFrame_isACopyOfTheReceivedOne() {
        WebSocketMessage received = text(tunnel(MINE));
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.receive()).thenReturn(Flux.just(received));
        MeshControlDeviceScopeWebSocketSessionDecorator decorator = new MeshControlDeviceScopeWebSocketSessionDecorator(
                session, PATH, guard(AccessMode.ENFORCE), devices, MAPPER);

        WebSocketMessage relayed = decorator.receive().blockFirst();

        assertThat(relayed.getPayload()).isNotSameAs(received.getPayload());
        assertThat(relayed.getPayloadAsText()).isEqualTo(tunnel(MINE));
    }

    @Test
    void shadow_relaysEverythingAndLogsWhatEnforceWouldDrop(CapturedOutput output) {
        List<String> relayed = relay(AccessMode.SHADOW, tunnel(THEIRS), "not json", tunnel(MINE));

        assertThat(relayed).containsExactly(tunnel(THEIRS), "not json", tunnel(MINE));
        assertThat(output).containsOnlyOnce("Access shadow: would drop MeshCentral control command to a device outside")
                .containsOnlyOnce("Access shadow: would drop MeshCentral control command: not a JSON command");
    }

    @Test
    void responses_areRelayedUntouched() {
        WebSocketSession session = mock(WebSocketSession.class);
        Flux<WebSocketMessage> responses = Flux.just(text("{\"action\":\"nodes\"}"));
        when(session.send(responses)).thenReturn(Mono.empty());
        MeshControlDeviceScopeWebSocketSessionDecorator decorator = new MeshControlDeviceScopeWebSocketSessionDecorator(
                session, PATH, guard(AccessMode.ENFORCE), devices, MAPPER);

        decorator.send(responses).block();

        verify(session).send(responses);
        verifyNoInteractions(devices);
    }

    private List<String> enforce(String... frames) {
        return relay(AccessMode.ENFORCE, frames);
    }

    private List<String> relay(AccessMode mode, String... frames) {
        return decorator(mode, frames).receive().map(WebSocketMessage::getPayloadAsText).collectList().block();
    }

    private MeshControlDeviceScopeWebSocketSessionDecorator decorator(AccessMode mode, String... frames) {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.receive()).thenReturn(Flux.fromArray(frames).map(MeshControlDeviceScopeWebSocketSessionDecoratorTest::text));
        return new MeshControlDeviceScopeWebSocketSessionDecorator(session, PATH, guard(mode), devices, MAPPER);
    }

    private static MeshCentralDeviceGuard guard(AccessMode mode) {
        return new MeshCentralDeviceGuard(mode, ORG_A, "person-1", "tenant-1");
    }

    /** As the remote window announces a desktop tunnel. */
    private static String tunnel(String nodeId) {
        return "{\"action\":\"msg\",\"type\":\"tunnel\",\"nodeid\":\"" + nodeId
                + "\",\"value\":\"*/meshrelay.ashx?p=2&nodeid=" + nodeId + "&id=relay-1&rauth=x\",\"usage\":2}";
    }

    private static WebSocketMessage text(String payload) {
        return new WebSocketMessage(WebSocketMessage.Type.TEXT, buffer(payload));
    }

    private static WebSocketMessage binary(String payload) {
        return new WebSocketMessage(WebSocketMessage.Type.BINARY, buffer(payload));
    }

    private static DataBuffer buffer(String payload) {
        return BUFFERS.wrap(payload.getBytes(StandardCharsets.UTF_8));
    }
}
