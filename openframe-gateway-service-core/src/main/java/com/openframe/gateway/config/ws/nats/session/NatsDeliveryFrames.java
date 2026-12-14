package com.openframe.gateway.config.ws.nats.session;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.openframe.gateway.config.ws.nats.session.NatsDeliveryProtocol.CARRIAGE_RETURN;
import static com.openframe.gateway.config.ws.nats.session.NatsDeliveryProtocol.HEADER_LENGTH_TOKEN_FROM_END;
import static com.openframe.gateway.config.ws.nats.session.NatsDeliveryProtocol.HEADER_MESSAGE_PREFIX;
import static com.openframe.gateway.config.ws.nats.session.NatsDeliveryProtocol.HEADER_MESSAGE_TOKENS;
import static com.openframe.gateway.config.ws.nats.session.NatsDeliveryProtocol.INVALID_DELIVERY_LENGTH;
import static com.openframe.gateway.config.ws.nats.session.NatsDeliveryProtocol.INVALID_DELIVERY_LINE;
import static com.openframe.gateway.config.ws.nats.session.NatsDeliveryProtocol.LINE_FEED;
import static com.openframe.gateway.config.ws.nats.session.NatsDeliveryProtocol.MAX_CONTROL_LINE_BYTES;
import static com.openframe.gateway.config.ws.nats.session.NatsDeliveryProtocol.MESSAGE_PREFIX;
import static com.openframe.gateway.config.ws.nats.session.NatsDeliveryProtocol.MESSAGE_TOKENS;
import static com.openframe.gateway.config.ws.nats.session.NatsDeliveryProtocol.OPTIONAL_REPLY_TOKENS;
import static com.openframe.gateway.config.ws.nats.session.NatsDeliveryProtocol.SUBJECT_TOKEN_INDEX;
import static com.openframe.gateway.config.ws.nats.session.NatsDeliveryProtocol.TOKEN_SEPARATOR;
import static com.openframe.gateway.config.ws.nats.session.NatsDeliveryProtocol.TOTAL_LENGTH_TOKEN_FROM_END;
import static com.openframe.gateway.config.ws.nats.session.NatsDeliveryProtocol.TRAILER_BYTES;
import static java.nio.charset.StandardCharsets.US_ASCII;

/** Assembles bounded NATS server commands across WebSocket frames. */
final class NatsDeliveryFrames {

    private static final byte[] EMPTY = new byte[0];
    private static final byte[] SEPARATOR = {CARRIAGE_RETURN, LINE_FEED};

    private final long maxPayloadBytes;
    private ByteArrayOutputStream pending;
    private DeliveryLine delivery;
    private int remaining;
    private boolean opaque;

    NatsDeliveryFrames(long maxPayloadBytes) {
        this.maxPayloadBytes = maxPayloadBytes;
        this.pending = new ByteArrayOutputStream();
    }

    List<Frame> feed(byte[] bytes) {
        List<Frame> frames = new ArrayList<>();
        int position = 0;
        while (position < bytes.length) {
            position = readNext(bytes, position, frames);
        }
        return frames;
    }

    private int readNext(byte[] bytes, int position, List<Frame> frames) {
        if (opaque) {
            frames.add(Frame.control(Arrays.copyOfRange(bytes, position, bytes.length)));
            return bytes.length;
        }
        return delivery == null
                ? readControlLine(bytes, position, frames)
                : readDelivery(bytes, position, frames);
    }

    private int readControlLine(byte[] bytes, int position, List<Frame> frames) {
        int limit = Math.min(bytes.length, position + MAX_CONTROL_LINE_BYTES - pending.size());
        int lineEnd = findLineEnd(bytes, position, limit);
        if (lineEnd >= 0) {
            pending.write(bytes, position, lineEnd + 1 - position);
            acceptControlLine(takePending(), frames);
            return lineEnd + 1;
        }
        pending.write(bytes, position, limit - position);
        if (pending.size() >= MAX_CONTROL_LINE_BYTES) {
            opaque = true;
            frames.add(Frame.control(takePending()));
        }
        return limit;
    }

    private static int findLineEnd(byte[] bytes, int from, int limit) {
        int position = from;
        while (position < limit && bytes[position] != LINE_FEED) {
            position++;
        }
        return position < limit ? position : -1;
    }

    private void acceptControlLine(byte[] line, List<Frame> frames) {
        String syntax = new String(line, US_ASCII).stripTrailing();
        boolean headers = syntax.startsWith(HEADER_MESSAGE_PREFIX);
        boolean deliveryCommand = headers || syntax.startsWith(MESSAGE_PREFIX);
        if (!deliveryCommand) {
            frames.add(Frame.control(line));
            return;
        }
        try {
            delivery = parseDeliveryLine(line, syntax, headers);
            remaining = Math.addExact(delivery.bodyBytes(), TRAILER_BYTES);
        } catch (IllegalArgumentException | ArithmeticException e) {
            opaque = true;
            frames.add(Frame.control(line));
        }
    }

    private DeliveryLine parseDeliveryLine(byte[] line, String syntax, boolean headers) {
        String[] parts = syntax.split(TOKEN_SEPARATOR);
        int minimumParts = headers ? HEADER_MESSAGE_TOKENS : MESSAGE_TOKENS;
        boolean validTokenCount = parts.length >= minimumParts && parts.length <= minimumParts + OPTIONAL_REPLY_TOKENS;
        if (!validTokenCount) {
            throw new IllegalArgumentException(INVALID_DELIVERY_LINE);
        }
        int bodyBytes = Integer.parseInt(parts[parts.length - TOTAL_LENGTH_TOKEN_FROM_END]);
        int headerBytes = headers ? Integer.parseInt(parts[parts.length - HEADER_LENGTH_TOKEN_FROM_END]) : 0;
        boolean hasValidBodyLength = bodyBytes >= 0 && bodyBytes <= maxPayloadBytes;
        boolean hasValidHeaderLength = headerBytes >= 0 && headerBytes <= bodyBytes;
        boolean validDeliveryLength = hasValidBodyLength && hasValidHeaderLength;
        if (!validDeliveryLength) {
            throw new IllegalArgumentException(INVALID_DELIVERY_LENGTH);
        }
        int sizeOffset = syntax.lastIndexOf(TOKEN_SEPARATOR) + TOKEN_SEPARATOR.length();
        return new DeliveryLine(line, sizeOffset, parts[SUBJECT_TOKEN_INDEX], headerBytes, bodyBytes);
    }

    private int readDelivery(byte[] bytes, int position, List<Frame> frames) {
        int consumed = Math.min(remaining, bytes.length - position);
        pending.write(bytes, position, consumed);
        remaining -= consumed;
        if (remaining == 0) {
            acceptDelivery(takePending(), frames);
        }
        return position + consumed;
    }

    private void acceptDelivery(byte[] body, List<Frame> frames) {
        int length = body.length;
        boolean validTrailer = body[length - TRAILER_BYTES] == CARRIAGE_RETURN && body[length - 1] == LINE_FEED;
        if (!validTrailer) {
            opaque = true;
            frames.add(Frame.control(join(delivery.line(), body)));
        } else {
            frames.add(new Frame(delivery, body, null));
        }
        delivery = null;
    }

    private byte[] takePending() {
        byte[] bytes = pending.toByteArray();
        if (bytes.length > MAX_CONTROL_LINE_BYTES) {
            pending = new ByteArrayOutputStream();
        } else {
            pending.reset();
        }
        return bytes;
    }

    private static byte[] join(byte[] first, byte[] second) {
        byte[] bytes = Arrays.copyOf(first, first.length + second.length);
        System.arraycopy(second, 0, bytes, first.length, second.length);
        return bytes;
    }

    /** A validated delivery header, including the offset of its total byte count. */
    private record DeliveryLine(byte[] line, int sizeOffset, String subject, int headerBytes, int bodyBytes) {
    }

    /** One complete control command or delivery, retaining the original bytes for transparent relay. */
    record Frame(DeliveryLine line, byte[] body, byte[] controlBytes) {

        private static Frame control(byte[] bytes) {
            return new Frame(null, EMPTY, bytes);
        }

        String subject() {
            return line == null ? null : line.subject();
        }

        byte[] payload() {
            return line == null ? EMPTY : Arrays.copyOfRange(body, line.headerBytes(), line.bodyBytes());
        }

        byte[] wireBytes() {
            return line == null ? controlBytes : join(line.line(), body);
        }

        byte[] replacePayload(byte[] replacement, long maxPayloadBytes) {
            long total = (long) line.headerBytes() + replacement.length;
            if (total > maxPayloadBytes) {
                return wireBytes();
            }
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            output.write(line.line(), 0, line.sizeOffset());
            output.writeBytes(Long.toString(total).getBytes(US_ASCII));
            output.writeBytes(SEPARATOR);
            output.write(body, 0, line.headerBytes());
            output.writeBytes(replacement);
            output.writeBytes(SEPARATOR);
            return output.toByteArray();
        }
    }
}
