package com.openframe.data.document.audit;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;

@Getter
@RequiredArgsConstructor
public enum AuditOutcome {
    SUCCESS("Success"),
    FAILURE("Failure"),
    REFUSED("Refused");

    private static final int REQUEST_TIMEOUT = 408;
    private static final int TOO_MANY_REQUESTS = 429;
    private static final Map<String, String> LABELS = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(AuditOutcome::name, AuditOutcome::getLabel));

    private final String label;

    public static String labelOf(String name) {
        return LABELS.getOrDefault(name, name);
    }

    public static AuditOutcome ofStatus(Integer status) {
        if (status == null || status == REQUEST_TIMEOUT || status == TOO_MANY_REQUESTS) {
            return FAILURE;
        }
        if (status >= 200 && status < 400) {
            return SUCCESS;
        }
        return status >= 400 && status < 500 ? REFUSED : FAILURE;
    }
}
