package com.openframe.data.document.audit;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;

@Getter
@RequiredArgsConstructor
public enum AuditActorType {
    USER("User"),
    END_USER("End user"),
    MINGO("Mingo"),
    FAE("Fae"),
    API_KEY("API key"),
    DEVICE("Device"),
    SYSTEM("System"),
    STAFF("OpenFrame staff"),
    TOOL_ACCOUNT("Tool account");

    private static final Map<String, String> LABELS = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(AuditActorType::name, AuditActorType::getLabel));

    private final String label;

    public static String labelOf(String name) {
        return LABELS.getOrDefault(name, name);
    }
}
