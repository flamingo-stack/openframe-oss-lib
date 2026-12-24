package com.openframe.gateway.config.ws.nats;

import org.junit.jupiter.params.provider.Arguments;

import java.util.stream.Stream;

public final class ClientConsumerCreateRequests {

    public static final String STREAM = "CHAT_CHUNKS";
    public static final String FILTER_SUBJECT = "chat.d-1.message";

    private static final String CREATE_PREFIX = "$JS.API.CONSUMER.CREATE.CHAT_CHUNKS.";
    private static final String NATS_WS_1_30_3_NEW_NAME = "VNYJ4T296M2VDUU8IBQ5VD_1";
    private static final String NATS_WS_1_30_3_NEW = """
            {"config":{"name":"VNYJ4T296M2VDUU8IBQ5VD_1","deliver_policy":"new","ack_policy":"none",\
            "inactive_threshold":300000000000,"num_replicas":1,"filter_subject":"chat.d-1.message","max_deliver":1,\
            "mem_storage":true},"stream_name":"CHAT_CHUNKS","action":"create"}""";
    private static final String NATS_WS_1_30_3_FROM_SEQUENCE_NAME = "VNYJ4T296M2VDUU8IBQ6YE_1";
    private static final String NATS_WS_1_30_3_FROM_SEQUENCE = """
            {"config":{"name":"VNYJ4T296M2VDUU8IBQ6YE_1","deliver_policy":"by_start_sequence","opt_start_seq":41,\
            "ack_policy":"none","inactive_threshold":300000000000,"num_replicas":1,\
            "filter_subject":"chat.d-1.message","max_deliver":1,"mem_storage":true},"stream_name":"CHAT_CHUNKS",\
            "action":"create"}""";
    private static final String ASYNC_NATS_0_53_1_NAME = "chat-0f8fad5bd9cb469fa16570867728950e";
    private static final String ASYNC_NATS_0_53_1 = """
            {"action":"","config":{"ack_policy":"none","deliver_policy":"by_start_sequence",\
            "filter_subject":"chat.d-1.message","inactive_threshold":30000000000,"max_deliver":1,"mem_storage":true,\
            "name":"chat-0f8fad5bd9cb469fa16570867728950e","num_replicas":1,"opt_start_seq":42,\
            "replay_policy":"instant"},"stream_name":"CHAT_CHUNKS"}""";

    private ClientConsumerCreateRequests() {
    }

    public static Stream<Arguments> all() {
        return Stream.of(
                request(NATS_WS_1_30_3_NEW_NAME, NATS_WS_1_30_3_NEW),
                request(NATS_WS_1_30_3_FROM_SEQUENCE_NAME, NATS_WS_1_30_3_FROM_SEQUENCE),
                request(ASYNC_NATS_0_53_1_NAME, ASYNC_NATS_0_53_1));
    }

    private static Arguments request(String consumerName, String body) {
        String subject = CREATE_PREFIX + consumerName + "." + FILTER_SUBJECT;
        return Arguments.of(consumerName, subject, body);
    }
}
