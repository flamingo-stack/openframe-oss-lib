package com.openframe.stream.model.fleet;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;

@Getter
@AllArgsConstructor
public enum FleetRowOperation {

    CREATE("c"),
    UPDATE("u"),
    DELETE("d"),
    SNAPSHOT_READ("r");

    private final String code;

    public static FleetRowOperation ofCode(String code) {
        return Arrays.stream(values())
                .filter(operation -> operation.code.equals(code))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown Debezium operation: " + code));
    }
}
