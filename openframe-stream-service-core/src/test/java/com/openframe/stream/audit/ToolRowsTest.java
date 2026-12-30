package com.openframe.stream.audit;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ToolRowsTest {

    private final ObjectMapper objectMapper = new JsonMapper();

    @Test
    void parse_rowEncodedTwice_returnsTheRow() {
        // setup
        String json = """
                "{\\"etype\\":\\"relay\\",\\"msgid\\":15}"
                """;

        // execution
        JsonNode row = ToolRows.parse(objectMapper, json);

        // verifications
        assertThat(row).isEqualTo(objectMapper.createObjectNode().put("etype", "relay").put("msgid", 15));
    }

    @Test
    void text_emptyText_returnsNull() {
        // setup
        JsonNode row = objectMapper.createObjectNode().put("user_email", "");

        // execution
        String email = ToolRows.text(row, "user_email");

        // verifications
        assertThat(email).isNull();
    }

    @Test
    void plain_listOfObjects_becomesListOfTheirJson() {
        // setup
        JsonNode labels = objectMapper.readTree("""
                [{"id":31,"name":"Engineering"},{"id":32,"name":"Support"}]""");

        // execution
        Object plain = ToolRows.plain(labels);

        // verifications
        assertThat(plain).isEqualTo(List.of("""
                {"id":31,"name":"Engineering"}""", """
                {"id":32,"name":"Support"}"""));
    }

    @Test
    void plain_object_becomesItsJson() {
        // setup
        JsonNode configuration = objectMapper.readTree("""
                {"managedConfiguration":{"allowGuest":false}}""");

        // execution
        Object plain = ToolRows.plain(configuration);

        // verifications
        assertThat(plain).isEqualTo("""
                {"managedConfiguration":{"allowGuest":false}}""");
    }
}
