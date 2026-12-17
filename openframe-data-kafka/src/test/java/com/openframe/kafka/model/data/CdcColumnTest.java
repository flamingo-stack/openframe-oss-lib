package com.openframe.kafka.model.data;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class CdcColumnTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void flag_mysqlTinyIntOrJsonBoolean_isReadAsBoolean() {
        assertThat(column("1").flag()).contains(true);
        assertThat(column("0").flag()).contains(false);
        assertThat(column("true").flag()).contains(true);
        assertThat(column("null").flag()).isEmpty();
        assertThat(column("\"1\"").flag()).isEmpty();
    }

    @Test
    void timestamp_zonedTimestampOrMicros_isReadAsInstant() {
        assertThat(column("\"2026-12-15T10:00:00.000250Z\"").timestamp())
                .contains(Instant.parse("2026-12-15T10:00:00.000250Z"));
        assertThat(column("1797328800000250").timestamp())
                .contains(Instant.parse("2026-12-15T10:00:00.000250Z"));
        assertThat(column("\"yesterday\"").timestamp()).isEmpty();
        assertThat(column("0").timestamp()).isEmpty();
        assertThat(column("null").timestamp()).isEmpty();
    }

    @Test
    void id_onlyPositiveIntegers_areIds() {
        assertThat(column("12").id()).contains(12L);
        assertThat(column("0").id()).isEmpty();
        assertThat(column("-3").id()).isEmpty();
        assertThat(column("\"12\"").id()).isEmpty();
    }

    @Test
    void textAndInteger_wrongType_areEmpty() {
        assertThat(column("\"Fleet\"").text()).contains("Fleet");
        assertThat(column("5").text()).isEmpty();
        assertThat(column("2").integer()).contains(2);
        assertThat(column("\"2\"").integer()).isEmpty();
        assertThat(column("4294967296").integer()).isEmpty();
    }

    private static CdcColumn column(String json) {
        JsonNode value = MAPPER.readTree("{\"value\":" + json + "}").path("value");
        return new CdcColumn(value);
    }
}
