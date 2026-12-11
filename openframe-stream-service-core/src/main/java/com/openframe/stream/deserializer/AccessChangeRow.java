package com.openframe.stream.deserializer;

import lombok.RequiredArgsConstructor;
import tools.jackson.databind.JsonNode;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.apache.commons.lang3.StringUtils.isBlank;

@RequiredArgsConstructor
class AccessChangeRow {

    static final String FIELD_ACCESS_CHANGE_ID = "accessChangeId";
    static final String FIELD_TENANT_ID = "tenantId";
    static final String FIELD_ORGANIZATION_ID = "organizationId";
    static final String FIELD_ORGANIZATION_NAME = "organizationName";
    static final String FIELD_ACTION = "action";
    static final String FIELD_OCCURRED_AT = "occurredAt";
    static final String FIELD_TARGET_PERSON_NAME = "targetPersonName";
    static final String FIELD_SYSTEM = "system";
    static final String FIELD_EVIDENCE = "evidence";
    static final String FIELD_ACTOR_TYPE = "actorType";
    static final String FIELD_CHANGED_FIELDS = "fields";
    static final String FIELD_REASON = "reason";
    static final String FIELD_OTHER_PROFILE_NAME = "otherProfileName";
    static final String FIELD_FOLDED_NAME = "foldedName";

    private static final Map<String, String> SYSTEM_NAMES = Map.of(
            "MICROSOFT_365", "Microsoft 365",
            "GOOGLE_WORKSPACE", "Google Workspace");
    private static final String UNNAMED_SYSTEM = "a directory";
    private static final String FIELD_SEPARATOR = ",";
    private static final String FIELD_LABEL_SEPARATOR = ", ";
    private static final String NO_FIELDS_NOTE = "";
    private static final String FIELDS_NOTE = " (%s)";
    private static final Map<String, String> FIELD_LABELS = Map.of(
            "displayName", "name",
            "jobTitle", "title",
            "organizationIds", "customers");

    private final JsonNode after;

    String text(String field) {
        return after.path(field).asString(null);
    }

    String person() {
        return text(FIELD_TARGET_PERSON_NAME);
    }

    String otherPerson() {
        return text(FIELD_OTHER_PROFILE_NAME);
    }

    String foldedPerson() {
        return text(FIELD_FOLDED_NAME);
    }

    String evidence() {
        return text(FIELD_EVIDENCE);
    }

    String reason() {
        return text(FIELD_REASON);
    }

    String actorType() {
        return text(FIELD_ACTOR_TYPE);
    }

    String system() {
        String systemCode = text(FIELD_SYSTEM);
        if (systemCode == null) {
            return UNNAMED_SYSTEM;
        }
        return SYSTEM_NAMES.getOrDefault(systemCode, systemCode);
    }

    String changedFieldsNote() {
        String changedFields = text(FIELD_CHANGED_FIELDS);
        if (isBlank(changedFields)) {
            return NO_FIELDS_NOTE;
        }
        String[] fieldNames = changedFields.split(FIELD_SEPARATOR);
        List<String> labels = Arrays.stream(fieldNames)
                .map(String::trim)
                .map(AccessChangeRow::fieldLabel)
                .toList();
        String namedFields = String.join(FIELD_LABEL_SEPARATOR, labels);
        return FIELDS_NOTE.formatted(namedFields);
    }

    private static String fieldLabel(String field) {
        return FIELD_LABELS.getOrDefault(field, field);
    }
}
