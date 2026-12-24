package com.openframe.data.model.audit;

import com.openframe.data.document.audit.AuditOutcome;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.MissingNode;

import java.util.Objects;
import java.util.stream.Collectors;

import static com.openframe.data.document.audit.AuditOutcome.FAILURE;
import static com.openframe.data.model.audit.AuditConstants.TOO_MANY_REQUESTS_REASON;
import static com.openframe.data.model.audit.AuditConstants.UNEXPECTED_FAILURE_REASON;

@Slf4j
public record ToolAnswer(int status, String body) {

    public static final ToolAnswer NONE = new ToolAnswer(500, null);

    private static final int UNAUTHORIZED = 401;
    private static final int TOO_MANY_REQUESTS = 429;
    private static final JsonMapper JSON = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    public AuditOutcome outcome() {
        return status == UNAUTHORIZED ? FAILURE : AuditOutcome.ofStatus(status);
    }

    public String reason() {
        return switch (outcome()) {
            case SUCCESS -> null;
            case FAILURE -> status == TOO_MANY_REQUESTS ? TOO_MANY_REQUESTS_REASON : UNEXPECTED_FAILURE_REASON;
            case REFUSED -> refusalReason();
        };
    }

    private String refusalReason() {
        JsonNode answer = json();
        String reasons = answer.path("errors").valueStream()
                .map(error -> textOf(error, "reason"))
                .filter(Objects::nonNull)
                .collect(Collectors.joining("; "));
        return reasons.isEmpty() ? textOf(answer, "message") : reasons;
    }

    static String textOf(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.stringValue() : null;
    }

    JsonNode json() {
        return jsonOf(body);
    }

    static JsonNode jsonOf(String text) {
        if (!StringUtils.hasText(text)) {
            return MissingNode.getInstance();
        }
        try {
            return JSON.readTree(text);
        } catch (JacksonException e) {
            log.warn("The body is not JSON, the audit event is stored without its details: {}", e.getOriginalMessage());
            return MissingNode.getInstance();
        }
    }
}
