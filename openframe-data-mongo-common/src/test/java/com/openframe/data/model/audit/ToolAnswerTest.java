package com.openframe.data.model.audit;

import org.junit.jupiter.api.Test;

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
    void reason_tooManyRequests_saysSo() {
        // setup
        ToolAnswer answer = new ToolAnswer(429, "{\"message\":\"limit exceeded\"}");

        // execution
        String reason = answer.reason();

        // verifications
        assertThat(reason).isEqualTo("Too many requests");
    }

    @Test
    void reason_refusedWithSeveralErrors_joinsTheirReasons() {
        // setup
        String body = """
                {"message":"Validation Failed","errors":[
                  {"name":"query","reason":"query is empty"},
                  {"name":"platform"},
                  {"name":"name","reason":"name already exists"}]}""";
        ToolAnswer answer = new ToolAnswer(422, body);

        // execution
        String reason = answer.reason();

        // verifications
        assertThat(reason).isEqualTo("query is empty; name already exists");
    }

    @Test
    void reason_refusedWithoutErrors_isTheMessage() {
        // setup
        ToolAnswer answer = new ToolAnswer(422, "{\"message\":\"No such label\"}");

        // execution
        String reason = answer.reason();

        // verifications
        assertThat(reason).isEqualTo("No such label");
    }

    @Test
    void reason_refusedWithABodyThatIsNotJson_isNull() {
        // setup
        ToolAnswer answer = new ToolAnswer(403, "<html>Forbidden</html>");

        // execution
        String reason = answer.reason();

        // verifications
        assertThat(reason).isNull();
    }
}
