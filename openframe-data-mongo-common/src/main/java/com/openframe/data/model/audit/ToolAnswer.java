package com.openframe.data.model.audit;

import com.openframe.data.document.audit.AuditOutcome;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.MissingNode;

import java.util.stream.Collectors;

import static com.openframe.data.document.audit.AuditOutcome.FAILURE;
import static com.openframe.data.document.audit.AuditOutcome.REFUSED;
import static com.openframe.data.model.audit.AuditConstants.UNEXPECTED_FAILURE_REASON;

@Slf4j
@RequiredArgsConstructor
public class ToolAnswer {

    public static final ToolAnswer NONE = new ToolAnswer(500, null);

    private static final int UNAUTHORIZED = 401;
    private static final String MYSQL_DUPLICATE = "Duplicate entry";
    private static final String NAME_IN_USE_REASON = "This name is already in use";
    private static final String MYSQL_TOO_LONG = "Data too long";
    private static final String TOO_LONG_REASON = "The name or another text is too long";
    private static final JsonMapper JSON = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private final int status;
    private final String body;
    @Getter(value = AccessLevel.PACKAGE, lazy = true)
    private final JsonNode json = jsonOf(body);

    public AuditOutcome outcome() {
        return status == UNAUTHORIZED ? FAILURE : AuditOutcome.ofStatus(status);
    }

    public String reason() {
        return outcome() == REFUSED ? refusalReason() : failureReason();
    }

    private String refusalReason() {
        return getJson().path("errors").valueStream()
                .map(error -> error.path("reason").asString())
                .map(ToolAnswer::replaceDatabaseText)
                .collect(Collectors.joining("; "));
    }

    private static String replaceDatabaseText(String reason) {
        if (reason.contains(MYSQL_DUPLICATE)) {
            return NAME_IN_USE_REASON;
        }
        return reason.contains(MYSQL_TOO_LONG) ? TOO_LONG_REASON : reason;
    }

    public String failureReason() {
        return outcome() == FAILURE ? UNEXPECTED_FAILURE_REASON : null;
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
