package com.openframe.data.model.audit;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

class ToolAnswerTest {

    @Test
    void reason_toolRefusedOurOwnAccount_hidesTheTextOfTheTool() {
        // setup
        ToolAnswer answer = new ToolAnswer(401, "{\"message\":\"Authentication required\"}");

        // execution
        String reason = answer.reason();

        // verifications
        assertThat(reason).isEqualTo("Something went wrong");
    }

    @Test
    void reason_refusedWithSeveralErrors_joinsTheirReasons() {
        // setup
        String body = """
                {"message":"Validation Failed","errors":[
                  {"name":"query","reason":"query is empty"},
                  {"name":"name","reason":"name already exists"}]}""";
        ToolAnswer answer = new ToolAnswer(422, body);

        // execution
        String reason = answer.reason();

        // verifications
        assertThat(reason).isEqualTo("query is empty; name already exists");
    }

    @Test
    void reason_refusedBecauseTheNameIsUsed_hidesTheTextOfTheDatabase() {
        // setup
        String body = """
                {"message":"Validation Failed","errors":[{"name":"base",
                  "reason":"Error 1062 (23000): Duplicate entry '57-Users' for key 'queries.idx_team_id_name_unq'"}]}""";
        ToolAnswer answer = new ToolAnswer(409, body);

        // execution
        String reason = answer.reason();

        // verifications
        assertThat(reason).isEqualTo("This name is already in use");
    }

    @Test
    void reason_refusedBecauseATextIsTooLong_hidesTheTextOfTheDatabase() {
        // setup
        String body = """
                {"message":"Validation Failed","errors":[{"name":"base",
                  "reason":"Error 1406 (22001): Data too long for column 'name' at row 1"}]}""";
        ToolAnswer answer = new ToolAnswer(422, body);

        // execution
        String reason = answer.reason();

        // verifications
        assertThat(reason).isEqualTo("The name or another text is too long");
    }

    @Test
    void reason_refusedWithABodyThatIsNotJson_isEmpty() {
        // setup
        ToolAnswer answer = new ToolAnswer(404, "<html>Not found</html>");

        // execution
        String reason = answer.reason();

        // verifications
        assertThat(reason).isEmpty();
    }

    @Test
    void failureReason_refused_leavesOutTheTextOfTheTool() {
        // setup
        ToolAnswer answer = new ToolAnswer(422, "{\"errors\":[{\"name\":\"base\",\"reason\":\"No such label\"}]}");

        // execution
        String reason = answer.failureReason();

        // verifications
        assertThat(reason).isNull();
    }

    @Test
    void jsonOf_textAfterTheJson_isReadWithoutThatText() {
        // execution
        JsonNode json = ToolAnswer.jsonOf("{\"ids\":[12]} x");

        // verifications
        assertThat(json.path("ids").path(0).intValue()).isEqualTo(12);
    }
}
