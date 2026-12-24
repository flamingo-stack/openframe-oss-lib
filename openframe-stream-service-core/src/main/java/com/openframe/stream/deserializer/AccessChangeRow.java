package com.openframe.stream.deserializer;

import lombok.RequiredArgsConstructor;
import tools.jackson.databind.JsonNode;

import java.util.List;

@RequiredArgsConstructor
class AccessChangeRow {

    static final String FIELD_ACCESS_CHANGE_ID = "accessChangeId";
    static final String FIELD_TENANT_ID = "tenantId";
    static final String FIELD_ORGANIZATION_ID = "organizationId";
    static final String FIELD_ORGANIZATION_NAME = "organizationName";
    static final String FIELD_ACTION = "action";
    static final String FIELD_OCCURRED_AT = "occurredAt";
    static final String FIELD_MACHINE_ID = "machineId";

    private static final String FIELD_TARGET_PERSON_NAME = "targetPersonName";
    private static final String FIELD_SYSTEM = "system";
    private static final String FIELD_EVIDENCE = "evidence";
    private static final String FIELD_ACTOR_TYPE = "actorType";
    private static final String FIELD_CHANGED_FIELDS = "fields";
    private static final String FIELD_REASON = "reason";
    private static final String FIELD_OTHER_PROFILE_NAME = "otherProfileName";
    private static final String FIELD_FOLDED_NAME = "foldedName";
    private static final String FIELD_DEVICE_NAME = "deviceName";
    private static final String FIELD_SESSION_ID = "sessionId";
    private static final String UNNAMED_PERSON = "a person";
    private static final String EVERY_CUSTOMER = "every customer";
    private static final String UNNAMED_DEVICE = "a device";

    static final List<String> DETAILS_OF_EVERY_ACTION = List.of(FIELD_ACTOR_TYPE, "actorUserId", "targetPersonId");
    static final List<String> ACCOUNT_DETAILS = List.of(FIELD_SYSTEM, FIELD_EVIDENCE, FIELD_REASON, "connectionId",
            "externalKey", "signInName");
    static final List<String> PROFILE_UPDATE_DETAILS = List.of(FIELD_CHANGED_FIELDS, "customersAdded",
            "customersRemoved");
    static final List<String> DISMISSAL_DETAILS = List.of("otherProfileId", FIELD_OTHER_PROFILE_NAME, "reasons");
    static final List<String> JOIN_DETAILS = List.of("foldedProfileId", FIELD_FOLDED_NAME, "reasons");
    static final List<String> DEVICE_DETAILS = List.of(FIELD_MACHINE_ID, FIELD_DEVICE_NAME);
    static final List<String> DEVICE_USE_DETAILS = List.of(FIELD_MACHINE_ID, FIELD_DEVICE_NAME, "previousUse");
    static final List<String> SUSPENSION_DETAILS = List.of(FIELD_REASON, "cause", "expectedBackOn");
    static final List<String> SESSION_DETAILS = List.of(FIELD_SESSION_ID, FIELD_MACHINE_ID, FIELD_DEVICE_NAME);
    static final List<String> SIGN_UP_DETAILS = List.of(FIELD_MACHINE_ID, "newProfile");
    static final List<String> SIGN_IN_SETTING_DETAILS = List.of("setting", "oldValue", "newValue", "oldSource",
            "newSource", FIELD_REASON);
    static final List<String> SECOND_FACTOR_SET_UP_DETAILS = List.of("replaced");
    static final List<String> NO_DETAILS = List.of();

    private final JsonNode after;

    String text(String field) {
        return after.path(field).asString(null);
    }

    String person() {
        return text(FIELD_TARGET_PERSON_NAME);
    }

    String primaryUser() {
        return namedPerson();
    }

    String accountOwner() {
        return namedPerson();
    }

    String customer() {
        return textOr(FIELD_ORGANIZATION_NAME, EVERY_CUSTOMER);
    }

    String device() {
        return textOr(FIELD_DEVICE_NAME, UNNAMED_DEVICE);
    }

    String otherPerson() {
        return text(FIELD_OTHER_PROFILE_NAME);
    }

    String foldedPerson() {
        return text(FIELD_FOLDED_NAME);
    }

    String systemCode() {
        return text(FIELD_SYSTEM);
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

    String changedFields() {
        return text(FIELD_CHANGED_FIELDS);
    }

    private String namedPerson() {
        return textOr(FIELD_TARGET_PERSON_NAME, UNNAMED_PERSON);
    }

    private String textOr(String field, String fallback) {
        return after.path(field).asString(fallback);
    }
}
