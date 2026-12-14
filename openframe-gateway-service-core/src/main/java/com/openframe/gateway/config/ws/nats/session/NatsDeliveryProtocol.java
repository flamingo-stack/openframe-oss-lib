package com.openframe.gateway.config.ws.nats.session;

/** Defines incoming NATS command tokens and framing limits. */
final class NatsDeliveryProtocol {

    static final int MAX_CONTROL_LINE_BYTES = 32 * 1024;
    static final String MESSAGE_PREFIX = "MSG ";
    static final String HEADER_MESSAGE_PREFIX = "HMSG ";
    static final int MESSAGE_TOKENS = 4;
    static final int HEADER_MESSAGE_TOKENS = 5;
    static final int OPTIONAL_REPLY_TOKENS = 1;
    static final String TOKEN_SEPARATOR = " ";
    static final int SUBJECT_TOKEN_INDEX = 1;
    static final int TOTAL_LENGTH_TOKEN_FROM_END = 1;
    static final int HEADER_LENGTH_TOKEN_FROM_END = 2;
    static final byte CARRIAGE_RETURN = '\r';
    static final byte LINE_FEED = '\n';
    static final int TRAILER_BYTES = 2;
    static final String INVALID_DELIVERY_LINE = "Invalid NATS delivery line";
    static final String INVALID_DELIVERY_LENGTH = "Invalid NATS delivery length";

    private NatsDeliveryProtocol() {
    }
}
