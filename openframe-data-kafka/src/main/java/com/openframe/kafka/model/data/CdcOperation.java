package com.openframe.kafka.model.data;

import com.openframe.kafka.model.debezium.DebeziumMessage.Payload;
import tools.jackson.databind.JsonNode;

import java.util.Arrays;
import java.util.Optional;

enum CdcOperation {
    CREATE("c"),
    UPDATE("u"),
    SNAPSHOT("r"),
    DELETE("d");

    private final String code;

    CdcOperation(String code) {
        this.code = code;
    }

    static Optional<CdcOperation> of(String code) {
        return Arrays.stream(values())
                .filter(operation -> operation.code.equals(code))
                .findFirst();
    }

    boolean deletes() {
        return this == DELETE;
    }

    Optional<JsonNode> rowOf(Payload<JsonNode> payload) {
        JsonNode row = deletes() ? payload.getBefore() : payload.getAfter();
        return Optional.ofNullable(row).filter(JsonNode::isObject);
    }
}
