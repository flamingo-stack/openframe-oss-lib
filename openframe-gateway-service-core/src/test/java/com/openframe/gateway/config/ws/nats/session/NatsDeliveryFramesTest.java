package com.openframe.gateway.config.ws.nats.session;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

import static com.openframe.gateway.config.ws.nats.session.NatsDeliveryProtocol.MAX_CONTROL_LINE_BYTES;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

class NatsDeliveryFramesTest {

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void feed_deliveriesAndControlLines_preservesFrameBoundaries(boolean coalesced) {
        // setup
        NatsDeliveryFrames assembler = new NatsDeliveryFrames(4096);
        String header = "NATS/1.0\r\nNats-Sequence: 4\r\n\r\n";
        String stream = "PING\r\nMSG ordinary 4 2\r\nok\r\n"
                + ("HMSG chat.dialog.admin-message 5 $JS.ACK.stream.consumer %d %d\r\n"
                        + "%sid\r\n+OK\r\n").formatted(header.length(), header.length() + 2, header);
        byte[] wire = stream.getBytes(UTF_8);
        byte[] replacement = "Révision".getBytes(UTF_8);

        // execution
        List<NatsDeliveryFrames.Frame> frames = coalesced ? assembler.feed(wire) : feedByteByByte(assembler, wire);

        // verifications
        assertThat(frames).hasSize(4);
        assertThat(frames.getFirst().wireBytes()).isEqualTo("PING\r\n".getBytes(UTF_8));
        assertThat(frames.get(1).subject()).isEqualTo("ordinary");
        assertThat(frames.get(1).payload()).isEqualTo("ok".getBytes(UTF_8));
        assertThat(frames.get(2).subject()).isEqualTo("chat.dialog.admin-message");
        assertThat(frames.get(2).payload()).isEqualTo("id".getBytes(UTF_8));
        assertThat(frames.getLast().wireBytes()).isEqualTo("+OK\r\n".getBytes(UTF_8));

        assertThat(frames.get(2).replacePayload(replacement, 4096)).isEqualTo(
                ("HMSG chat.dialog.admin-message 5 $JS.ACK.stream.consumer %d %d\r\n"
                        + "%sRévision\r\n").formatted(header.length(), header.length() + replacement.length, header)
                        .getBytes(UTF_8));
    }

    @ParameterizedTest
    @ValueSource(strings = {"M", "MSG ordinary 4 2\r\no"})
    void feed_completeCommandThenPartialDelivery_preservesBothFrames(String deliveryPrefix) {
        // setup
        String ping = "PING\r\n";
        String delivery = "MSG ordinary 4 2\r\nok\r\n";
        NatsDeliveryFrames assembler = new NatsDeliveryFrames(4096);

        // execution
        List<NatsDeliveryFrames.Frame> first = assembler.feed((ping + deliveryPrefix).getBytes(UTF_8));
        List<NatsDeliveryFrames.Frame> second = assembler.feed(delivery.substring(deliveryPrefix.length()).getBytes(UTF_8));

        // verifications
        assertThat(first).singleElement().returns(ping.getBytes(UTF_8), NatsDeliveryFrames.Frame::wireBytes);
        assertThat(second).singleElement()
                .returns("ordinary", NatsDeliveryFrames.Frame::subject)
                .returns("ok".getBytes(UTF_8), NatsDeliveryFrames.Frame::payload)
                .returns(delivery.getBytes(UTF_8), NatsDeliveryFrames.Frame::wireBytes);
    }

    @Test
    void feed_unterminatedControlLineReachesLimit_switchesToByteForByteRelay() {
        // setup
        NatsDeliveryFrames assembler = new NatsDeliveryFrames(4096);
        String line = "x".repeat(MAX_CONTROL_LINE_BYTES);
        String later = "MSG ordinary 4 2\r\nok\r\n";

        // execution
        List<NatsDeliveryFrames.Frame> buffered = assembler.feed(line.substring(1).getBytes(UTF_8));
        List<NatsDeliveryFrames.Frame> atLimit = assembler.feed(line.substring(0, 1).getBytes(UTF_8));
        List<NatsDeliveryFrames.Frame> afterLimit = assembler.feed(later.getBytes(UTF_8));

        // verifications
        assertThat(buffered).isEmpty();
        assertThat(atLimit).singleElement().returns(line.getBytes(UTF_8), NatsDeliveryFrames.Frame::wireBytes);
        assertThat(afterLimit).singleElement()
                .returns(null, NatsDeliveryFrames.Frame::subject)
                .returns(later.getBytes(UTF_8), NatsDeliveryFrames.Frame::wireBytes);
    }

    @Test
    void replacePayload_messageWithoutReply_rewritesLengthAndPreservesOriginalFrame() {
        // setup
        NatsDeliveryFrames assembler = new NatsDeliveryFrames(4096);
        byte[] incoming = "MSG chat.dialog.admin-message 8 0\r\n\r\n".getBytes(UTF_8);
        NatsDeliveryFrames.Frame delivery = assembler.feed(incoming).getFirst();
        byte[] payload = "reply".getBytes(UTF_8);

        // execution
        byte[] replaced = delivery.replacePayload(payload, 4096);
        byte[] oversized = delivery.replacePayload(payload, 1);

        // verifications
        assertThat(delivery.wireBytes()).isEqualTo(incoming);
        assertThat(replaced)
                .isEqualTo("MSG chat.dialog.admin-message 8 5\r\nreply\r\n".getBytes(UTF_8));
        assertThat(oversized).isEqualTo(incoming);
    }

    @Test
    void feed_oversizedDelivery_relaysOriginalBytesWithoutTransformingLaterFrames() {
        // setup
        NatsDeliveryFrames assembler = new NatsDeliveryFrames(8);
        byte[] invalid = "HMSG chat.dialog.admin-message 8 0 42\r\nstart".getBytes(UTF_8);
        byte[] apparentDelivery = "MSG chat.dialog.admin-message 8 2\r\nid\r\n".getBytes(UTF_8);
        ByteArrayOutputStream wire = new ByteArrayOutputStream();

        // execution
        List<NatsDeliveryFrames.Frame> rejected = assembler.feed(invalid);
        List<NatsDeliveryFrames.Frame> later = assembler.feed(apparentDelivery);
        rejected.forEach(frame -> wire.writeBytes(frame.wireBytes()));

        // verifications
        assertThat(rejected).allMatch(frame -> frame.subject() == null);
        assertThat(wire.toByteArray()).isEqualTo(invalid);
        assertThat(later).singleElement().satisfies(frame -> {
            assertThat(frame.subject()).isNull();
            assertThat(frame.wireBytes()).isEqualTo(apparentDelivery);
        });
    }

    private List<NatsDeliveryFrames.Frame> feedByteByByte(NatsDeliveryFrames assembler, byte[] wire) {
        List<NatsDeliveryFrames.Frame> frames = new ArrayList<>();
        for (byte value : wire) {
            frames.addAll(assembler.feed(new byte[]{value}));
        }
        return frames;
    }
}
