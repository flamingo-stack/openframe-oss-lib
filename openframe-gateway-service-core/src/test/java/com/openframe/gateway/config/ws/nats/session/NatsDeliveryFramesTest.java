package com.openframe.gateway.config.ws.nats.session;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

class NatsDeliveryFramesTest {

    @Test
    void framesFragmentedAndCoalescedDeliveriesAndControlLines() {
        NatsDeliveryFrames assembler = new NatsDeliveryFrames(4096);
        String header = "NATS/1.0\r\nNats-Sequence: 4\r\n\r\n";
        String stream = "PING\r\nMSG ordinary 4 2\r\nok\r\n"
                + ("HMSG chat.dialog.admin-message 5 $JS.ACK.stream.consumer %d %d\r\n"
                        + "%sid\r\n+OK\r\n").formatted(header.length(), header.length() + 2, header);
        List<NatsDeliveryFrames.Frame> frames = new ArrayList<>();
        for (byte value : stream.getBytes(UTF_8)) {
            frames.addAll(assembler.feed(new byte[] {value}));
        }

        assertThat(frames).hasSize(4);
        assertThat(frames.getFirst().wireBytes()).isEqualTo("PING\r\n".getBytes(UTF_8));
        assertThat(frames.get(1).subject()).isEqualTo("ordinary");
        assertThat(frames.get(1).payload()).isEqualTo("ok".getBytes(UTF_8));
        assertThat(frames.get(2).subject()).isEqualTo("chat.dialog.admin-message");
        assertThat(frames.get(2).payload()).isEqualTo("id".getBytes(UTF_8));
        assertThat(frames.getLast().wireBytes()).isEqualTo("+OK\r\n".getBytes(UTF_8));

        byte[] replacement = "Révision".getBytes(UTF_8);
        assertThat(frames.get(2).replacePayload(replacement, 4096)).isEqualTo(
                ("HMSG chat.dialog.admin-message 5 $JS.ACK.stream.consumer %d %d\r\n"
                        + "%sRévision\r\n").formatted(header.length(), header.length() + replacement.length, header)
                        .getBytes(UTF_8));
    }

    @Test
    void preservesOrdinaryProtocolBytesAndRewritesMsgWithoutReply() {
        NatsDeliveryFrames assembler = new NatsDeliveryFrames(4096);
        byte[] incoming = "MSG chat.dialog.admin-message 8 0\r\n\r\n".getBytes(UTF_8);
        NatsDeliveryFrames.Frame delivery = assembler.feed(incoming).getFirst();

        assertThat(delivery.wireBytes()).isEqualTo(incoming);
        assertThat(delivery.replacePayload("reply".getBytes(UTF_8), 4096))
                .isEqualTo("MSG chat.dialog.admin-message 8 5\r\nreply\r\n".getBytes(UTF_8));
        assertThat(delivery.replacePayload("reply".getBytes(UTF_8), 1)).isEqualTo(incoming);
    }

    @Test
    void fallsBackToOpaqueRelayAfterPayloadWhoseSizeCannotBeSafelyFramed() {
        NatsDeliveryFrames assembler = new NatsDeliveryFrames(8);
        byte[] invalid = "HMSG chat.dialog.admin-message 8 0 42\r\nstart".getBytes(UTF_8);
        byte[] apparentDelivery = "MSG chat.dialog.admin-message 8 2\r\nid\r\n".getBytes(UTF_8);

        List<NatsDeliveryFrames.Frame> rejected = assembler.feed(invalid);
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        rejected.forEach(frame -> wire.writeBytes(frame.wireBytes()));
        assertThat(rejected).allMatch(frame -> frame.subject() == null);
        assertThat(wire.toByteArray()).isEqualTo(invalid);
        assertThat(assembler.feed(apparentDelivery)).singleElement().satisfies(frame -> {
            assertThat(frame.subject()).isNull();
            assertThat(frame.wireBytes()).isEqualTo(apparentDelivery);
        });
    }
}
