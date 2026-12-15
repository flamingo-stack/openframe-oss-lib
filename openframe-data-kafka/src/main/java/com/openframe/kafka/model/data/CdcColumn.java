package com.openframe.kafka.model.data;

import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

final class CdcColumn {

    private final JsonNode value;

    CdcColumn(JsonNode value) {
        this.value = value;
    }

    Optional<String> text() {
        return value.isString() ? Optional.of(value.asString()) : Optional.empty();
    }

    Optional<Boolean> flag() {
        if (value.isBoolean()) {
            return Optional.of(value.asBoolean());
        }
        return value.isIntegralNumber() ? Optional.of(value.asLong() != 0) : Optional.empty();
    }

    Optional<Integer> integer() {
        return value.isIntegralNumber() && value.canConvertToInt() ? Optional.of(value.asInt()) : Optional.empty();
    }

    Optional<Long> id() {
        return positive();
    }

    Optional<Instant> timestamp() {
        if (value.isString()) {
            return parsed(value.asString());
        }
        return positive().map(micros -> Instant.EPOCH.plus(micros, ChronoUnit.MICROS));
    }

    private Optional<Long> positive() {
        if (!value.isIntegralNumber() || !value.canConvertToLong()) {
            return Optional.empty();
        }
        long number = value.asLong();
        return number > 0 ? Optional.of(number) : Optional.empty();
    }

    private static Optional<Instant> parsed(String text) {
        try {
            return Optional.of(Instant.parse(text));
        } catch (DateTimeParseException notATimestamp) {
            return Optional.empty();
        }
    }
}
