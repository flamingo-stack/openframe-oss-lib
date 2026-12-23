package com.openframe.stream.handler.software.mirror;

import tools.jackson.databind.JsonNode;

/** Reads the columns of a Fleet MySQL row as Debezium serializes them. */
record FleetRow(JsonNode columns) {

    long id(String column) {
        Long id = number(column);
        if (id == null) {
            throw new MalformedFleetRowException("No " + column + " in the row");
        }
        return id;
    }

    Long number(String column) {
        JsonNode value = columns.get(column);
        return value == null || !value.isIntegralNumber() ? null : value.asLong();
    }

    Integer integer(String column) {
        Long value = number(column);
        return value == null ? null : value.intValue();
    }

    // Fleet writes an absent value as NULL in some columns and as an empty string in others
    String text(String column) {
        JsonNode value = columns.get(column);
        if (value == null || value.isNull()) {
            return null;
        }
        String text = value.asString();
        return text.isEmpty() ? null : text;
    }

    // Debezium sends TINYINT(1) as a number unless a converter is configured
    Boolean flag(String column) {
        JsonNode value = columns.get(column);
        if (value != null && value.isBoolean()) {
            return value.asBoolean();
        }
        Long number = number(column);
        return number == null ? null : number != 0;
    }
}
