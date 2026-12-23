package com.openframe.stream.deserializer;

import com.openframe.data.model.enums.UnifiedEventType;
import com.openframe.data.model.enums.IntegratedToolType;
import com.openframe.data.model.enums.MessageType;
import com.openframe.kafka.model.debezium.CommonDebeziumMessage;
import com.openframe.kafka.model.debezium.DebeziumMessage;
import com.openframe.stream.model.fleet.debezium.DeserializedDebeziumMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.NullNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class AccessChangeEventDeserializerTest {

    private static final long PROCESSING_TIMESTAMP = 1753868000000L;
    private static final String OCCURRED_AT = "2026-11-10T10:15:30Z";
    private static final String ACCESS_CHANGE_ID = "ac-1";
    private static final String TENANT_ID = "tenant-1";
    private static final String ORGANIZATION_ID = "org-1";
    private static final String ORGANIZATION_NAME = "Acme";
    private static final String PERSON_ID = "profile-1";
    private static final String PERSON_NAME = "Rhea Patel";
    private static final String CONNECTION_ID = "conn-1";
    private static final String EXTERNAL_KEY = "graph-id-1";
    private static final String SIGN_IN_NAME = "rhea@acme.com";
    private static final String ACTOR_USER_ID = "user-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String DEVICE_NAME = "LT-0455";

    private final ObjectMapper mapper = new JsonMapper();
    private final AccessChangeEventDeserializer deserializer = new AccessChangeEventDeserializer(mapper);

    private ObjectNode after;

    @BeforeEach
    void setUp() {
        after = mapper.createObjectNode()
                .put("accessChangeId", ACCESS_CHANGE_ID)
                .put("tenantId", TENANT_ID)
                .put("organizationId", ORGANIZATION_ID)
                .put("organizationName", ORGANIZATION_NAME)
                .put("action", "DIRECTORY_ACCOUNT_LINKED")
                .put("actorType", "SYNC")
                .put("targetPersonId", PERSON_ID)
                .put("targetPersonName", PERSON_NAME)
                .put("system", "MICROSOFT_365")
                .put("evidence", "VERIFIED_EMAIL")
                .put("connectionId", CONNECTION_ID)
                .put("externalKey", EXTERNAL_KEY)
                .put("signInName", SIGN_IN_NAME)
                .put("occurredAt", OCCURRED_AT);
    }

    @Test
    void getType_always_accessChangeEvent() {
        // execution
        MessageType type = deserializer.getType();

        // verifications
        assertThat(type).isEqualTo(MessageType.ACCESS_CHANGE_EVENT);
    }

    @Test
    void deserialize_profileCreated_tenantTimeActorPersonAndMessage() {
        // setup
        after.put("action", "PROFILE_CREATED").remove("evidence");
        CommonDebeziumMessage message = message(after);
        long occurredAt = Instant.parse(OCCURRED_AT).toEpochMilli();

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result)
                .returns(TENANT_ID, DeserializedDebeziumMessage::getTenantId)
                .returns(ORGANIZATION_ID, DeserializedDebeziumMessage::getOrganizationId)
                .returns(ORGANIZATION_NAME, DeserializedDebeziumMessage::getOrganizationName)
                .returns(occurredAt, DeserializedDebeziumMessage::getEventTimestamp)
                .returns("2026-11-10", DeserializedDebeziumMessage::getIngestDay)
                .returns("PROFILE_CREATED", DeserializedDebeziumMessage::getSourceEventType)
                .returns(UnifiedEventType.IDENTITY_PROFILE_CREATED, DeserializedDebeziumMessage::getUnifiedEventType)
                .returns("Created profile for Rhea Patel from Microsoft 365", DeserializedDebeziumMessage::getMessage);
    }

    @Test
    void deserialize_profileCreated_detailsCarryActorPersonAndAccount() {
        // setup
        after.put("action", "PROFILE_CREATED").remove("evidence");
        CommonDebeziumMessage message = message(after);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        JsonNode details = mapper.readTree(result.getDetails());
        assertThat(details.path("actorType").asString()).isEqualTo("SYNC");
        assertThat(details.path("targetPersonId").asString()).isEqualTo(PERSON_ID);
        assertThat(details.path("system").asString()).isEqualTo("MICROSOFT_365");
        assertThat(details.path("connectionId").asString()).isEqualTo(CONNECTION_ID);
        assertThat(details.path("externalKey").asString()).isEqualTo(EXTERNAL_KEY);
        assertThat(details.path("signInName").asString()).isEqualTo(SIGN_IN_NAME);
    }

    @Test
    void deserialize_accountLinked_detailsCarryEvidence() {
        // setup
        after.put("action", "DIRECTORY_ACCOUNT_LINKED");
        CommonDebeziumMessage message = message(after);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        JsonNode details = mapper.readTree(result.getDetails());
        assertThat(details.path("evidence").asString()).isEqualTo("VERIFIED_EMAIL");
    }

    @Test
    void deserialize_accountLinkedVerifiedEmail_linkedMessageWithVerifiedAddress() {
        // setup
        CommonDebeziumMessage message = message(after);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result)
                .returns(UnifiedEventType.IDENTITY_ACCOUNT_LINKED, DeserializedDebeziumMessage::getUnifiedEventType)
                .returns("Linked Microsoft 365 account to Rhea Patel (verified address)",
                        DeserializedDebeziumMessage::getMessage);
    }

    @Test
    void deserialize_accountLinkedSyncCreated_createdBySyncMessage() {
        // setup
        after.put("evidence", "SYNC_CREATED").put("system", "GOOGLE_WORKSPACE");
        CommonDebeziumMessage message = message(after);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result.getMessage())
                .isEqualTo("Linked Google Workspace account to Rhea Patel (created by the sync)");
    }

    @Test
    void deserialize_profileCreatedWithoutSystem_messageSaysADirectory() {
        // setup
        after.put("action", "PROFILE_CREATED").remove(List.of("evidence", "system"));
        CommonDebeziumMessage message = message(after);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result)
                .returns(UnifiedEventType.IDENTITY_PROFILE_CREATED, DeserializedDebeziumMessage::getUnifiedEventType)
                .returns("Created profile for Rhea Patel from a directory", DeserializedDebeziumMessage::getMessage);
    }

    @Test
    void deserialize_accountUnlinked_unlinkedEventTypeAndGoneReason() {
        // setup
        after.put("action", "DIRECTORY_ACCOUNT_UNLINKED").put("system", "GOOGLE_WORKSPACE")
                .put("reason", "GONE").remove("evidence");
        CommonDebeziumMessage message = message(after);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result)
                .returns(UnifiedEventType.IDENTITY_ACCOUNT_UNLINKED, DeserializedDebeziumMessage::getUnifiedEventType)
                .returns("Unlinked Google Workspace account from Rhea Patel (account gone)",
                        DeserializedDebeziumMessage::getMessage);
    }

    @Test
    void deserialize_contactAdded_mappedWithReadableMessage() {
        // setup
        ObjectNode contactAdded = technicianChange("CONTACT_ADDED");
        CommonDebeziumMessage message = message(contactAdded);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result)
                .returns(false, DeserializedDebeziumMessage::getSkipProcessing)
                .returns(UnifiedEventType.IDENTITY_CONTACT_ADDED, DeserializedDebeziumMessage::getUnifiedEventType)
                .returns("Added contact Rhea Patel", DeserializedDebeziumMessage::getMessage);
    }

    @Test
    void deserialize_contactAddedByTheMove_messageSaysMovedFromTheCustomerRecord() {
        // setup
        ObjectNode contactMoved = technicianChange("CONTACT_ADDED").put("actorType", "MIGRATION");
        contactMoved.remove("actorUserId");
        CommonDebeziumMessage message = message(contactMoved);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result)
                .returns(UnifiedEventType.IDENTITY_CONTACT_ADDED, DeserializedDebeziumMessage::getUnifiedEventType)
                .returns("Added contact Rhea Patel (moved from the customer record)",
                        DeserializedDebeziumMessage::getMessage);
    }

    @Test
    void deserialize_profileUpdated_messageNamesChangedFields() {
        // setup
        ObjectNode profileUpdated = technicianChange("PROFILE_UPDATED")
                .put("fields", "displayName,jobTitle,notes,organizationIds");
        CommonDebeziumMessage message = message(profileUpdated);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result)
                .returns(UnifiedEventType.IDENTITY_PROFILE_UPDATED, DeserializedDebeziumMessage::getUnifiedEventType)
                .returns("Updated profile of Rhea Patel (name, title, notes, customers)",
                        DeserializedDebeziumMessage::getMessage);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void deserialize_profileUpdatedWithoutFieldNames_messageNamesThePersonOnly(String fields) {
        // setup
        ObjectNode profileUpdated = technicianChange("PROFILE_UPDATED").put("fields", fields);
        CommonDebeziumMessage message = message(profileUpdated);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result.getMessage()).isEqualTo("Updated profile of Rhea Patel");
    }

    @Test
    void deserialize_contactRemoved_messageKeepsPersonName() {
        // setup
        ObjectNode contactRemoved = technicianChange("CONTACT_REMOVED");
        CommonDebeziumMessage message = message(contactRemoved);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result)
                .returns(UnifiedEventType.IDENTITY_CONTACT_REMOVED, DeserializedDebeziumMessage::getUnifiedEventType)
                .returns("Removed contact Rhea Patel", DeserializedDebeziumMessage::getMessage);
    }

    @Test
    void deserialize_technicianAction_detailsCarryActorUserId() {
        // setup
        ObjectNode contactAdded = technicianChange("CONTACT_ADDED");
        CommonDebeziumMessage message = message(contactAdded);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        JsonNode details = mapper.readTree(result.getDetails());
        assertThat(details.path("actorType").asString()).isEqualTo("TECHNICIAN");
        assertThat(details.path("actorUserId").asString()).isEqualTo(ACTOR_USER_ID);
        assertThat(details.path("targetPersonId").asString()).isEqualTo(PERSON_ID);
        assertThat(details.has("system")).isFalse();
    }

    @Test
    void deserialize_customersChanged_detailsCarryAddedAndRemoved() {
        // setup
        ObjectNode profileUpdated = technicianChange("PROFILE_UPDATED")
                .put("fields", "organizationIds")
                .put("customersAdded", "org-2")
                .put("customersRemoved", "org-1");
        CommonDebeziumMessage message = message(profileUpdated);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        JsonNode details = mapper.readTree(result.getDetails());
        assertThat(details.path("fields").asString()).isEqualTo("organizationIds");
        assertThat(details.path("customersAdded").asString()).isEqualTo("org-2");
        assertThat(details.path("customersRemoved").asString()).isEqualTo("org-1");
    }

    @Test
    void deserialize_unknownAction_skippedAsUnknownNotShownAsUnlink() {
        // setup
        after.put("action", "PROFILE_MERGED");
        CommonDebeziumMessage message = message(after);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result)
                .returns(true, DeserializedDebeziumMessage::getSkipProcessing)
                .returns(UnifiedEventType.UNKNOWN, DeserializedDebeziumMessage::getUnifiedEventType)
                .returns("Access change PROFILE_MERGED for Rhea Patel", DeserializedDebeziumMessage::getMessage);
    }

    @Test
    void deserialize_missingAction_skippedAsUnknown() {
        // setup
        after.remove("action");
        CommonDebeziumMessage message = message(after);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result)
                .returns(true, DeserializedDebeziumMessage::getSkipProcessing)
                .returns(UnifiedEventType.UNKNOWN, DeserializedDebeziumMessage::getUnifiedEventType);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "yesterday"})
    void deserialize_missingOrMalformedOccurredAt_skippedWithoutThrowing(String occurredAt) {
        // setup
        after.put("occurredAt", occurredAt);
        CommonDebeziumMessage message = message(after);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result)
                .returns(true, DeserializedDebeziumMessage::getSkipProcessing)
                .returns(UnifiedEventType.UNKNOWN, DeserializedDebeziumMessage::getUnifiedEventType)
                .returns("DIRECTORY_ACCOUNT_LINKED", DeserializedDebeziumMessage::getSourceEventType);
    }

    @ParameterizedTest
    @MethodSource("absentAfterNodes")
    void deserialize_absentAfterNode_skippedWithoutThrowing(JsonNode absentAfter) {
        // setup
        CommonDebeziumMessage message = message(absentAfter);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result)
                .returns(true, DeserializedDebeziumMessage::getSkipProcessing)
                .returns(UnifiedEventType.UNKNOWN, DeserializedDebeziumMessage::getUnifiedEventType)
                .returns(null, DeserializedDebeziumMessage::getSourceEventType);
    }

    @Test
    void deserialize_anyAction_noMachineNoAgentVisible() {
        // setup
        CommonDebeziumMessage message = message(after);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result)
                .returns(null, DeserializedDebeziumMessage::getAgentId)
                .returns(null, DeserializedDebeziumMessage::getMachineId)
                .returns(null, DeserializedDebeziumMessage::getUserId)
                .returns(true, DeserializedDebeziumMessage::getIsVisible)
                .returns(false, DeserializedDebeziumMessage::getSkipProcessing);
    }

    @Test
    void deserialize_anyAction_openframeToolAndOrganizationSuffixedToolEventId() {
        // setup
        CommonDebeziumMessage message = message(after);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result)
                .returns(IntegratedToolType.OPENFRAME, DeserializedDebeziumMessage::getIntegratedToolType)
                .returns("ac-1-org-1", DeserializedDebeziumMessage::getToolEventId);
    }

    @Test
    void deserialize_tenantLevelChange_bareToolEventIdNoOrganization() {
        // setup
        after.remove("organizationId");
        after.remove("organizationName");
        CommonDebeziumMessage message = message(after);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result)
                .returns(ACCESS_CHANGE_ID, DeserializedDebeziumMessage::getToolEventId)
                .returns(null, DeserializedDebeziumMessage::getOrganizationId);
    }

    @Test
    void deserialize_accountMarkedAsPerson_typeAndLine() {
        // setup
        ObjectNode marked = technicianChange("ACCOUNT_MARKED_AS_PERSON")
                .put("system", "MICROSOFT_365")
                .put("signInName", SIGN_IN_NAME);
        CommonDebeziumMessage message = message(marked);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result)
                .returns("Marked Microsoft 365 account as a person: Rhea Patel",
                        DeserializedDebeziumMessage::getMessage)
                .returns(false, DeserializedDebeziumMessage::getSkipProcessing);
        assertThat(result.getUnifiedEventType()).hasToString("IDENTITY_ACCOUNT_MARKED_AS_PERSON");
    }

    @Test
    void deserialize_profileMarkedNotAPerson_typeAndLine() {
        // setup
        ObjectNode marked = technicianChange("PROFILE_MARKED_NOT_A_PERSON");
        CommonDebeziumMessage message = message(marked);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result)
                .returns("Marked Rhea Patel as not a person", DeserializedDebeziumMessage::getMessage)
                .returns(false, DeserializedDebeziumMessage::getSkipProcessing);
        assertThat(result.getUnifiedEventType()).hasToString("IDENTITY_PROFILE_MARKED_NOT_A_PERSON");
    }

    @Test
    void deserialize_possibleDuplicateDismissed_typeLineAndDetailsCarried() {
        // setup
        ObjectNode dismissed = technicianChange("POSSIBLE_DUPLICATE_DISMISSED")
                .put("otherProfileId", "profile-2")
                .put("otherProfileName", "Patel Rhea")
                .put("reasons", "NAME_MATCH,PHONE_MATCH");
        CommonDebeziumMessage message = message(dismissed);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        JsonNode details = mapper.readTree(result.getDetails());
        assertThat(result)
                .returns("Marked Rhea Patel and Patel Rhea as not the same person",
                        DeserializedDebeziumMessage::getMessage)
                .returns(false, DeserializedDebeziumMessage::getSkipProcessing);
        assertThat(result.getUnifiedEventType()).hasToString("IDENTITY_POSSIBLE_DUPLICATE_DISMISSED");
        assertThat(details.path("otherProfileId").asString()).isEqualTo("profile-2");
        assertThat(details.path("otherProfileName").asString()).isEqualTo("Patel Rhea");
        assertThat(details.path("reasons").asString()).isEqualTo("NAME_MATCH,PHONE_MATCH");
        assertThat(details.path("actorUserId").asString()).isEqualTo(ACTOR_USER_ID);
    }

    @Test
    void deserialize_profilesJoined_typeLineAndDetailsCarried() {
        // setup
        ObjectNode joined = technicianChange("PROFILES_JOINED")
                .put("foldedProfileId", "profile-2")
                .put("foldedName", "Bob Patel")
                .put("reasons", "SURNAME,PHONE");
        CommonDebeziumMessage message = message(joined);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        JsonNode details = mapper.readTree(result.getDetails());
        assertThat(result)
                .returns("Joined Bob Patel into Rhea Patel", DeserializedDebeziumMessage::getMessage)
                .returns(false, DeserializedDebeziumMessage::getSkipProcessing);
        assertThat(result.getUnifiedEventType()).hasToString("IDENTITY_PROFILES_JOINED");
        assertThat(details.path("foldedProfileId").asString()).isEqualTo("profile-2");
        assertThat(details.path("foldedName").asString()).isEqualTo("Bob Patel");
        assertThat(details.path("reasons").asString()).isEqualTo("SURNAME,PHONE");
    }

    @Test
    void deserialize_unlinkWithoutReason_lineEndsAccountGone() {
        // setup
        after.put("action", "DIRECTORY_ACCOUNT_UNLINKED").remove("evidence");
        CommonDebeziumMessage message = message(after);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result.getMessage()).isEqualTo("Unlinked Microsoft 365 account from Rhea Patel (account gone)");
    }

    @Test
    void deserialize_unlinkByHand_lineSaysByATechnician() {
        // setup
        ObjectNode unlinked = technicianChange("DIRECTORY_ACCOUNT_UNLINKED")
                .put("system", "GOOGLE_WORKSPACE")
                .put("signInName", SIGN_IN_NAME)
                .put("reason", "HAND");
        CommonDebeziumMessage message = message(unlinked);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        JsonNode details = mapper.readTree(result.getDetails());
        assertThat(result)
                .returns(UnifiedEventType.IDENTITY_ACCOUNT_UNLINKED, DeserializedDebeziumMessage::getUnifiedEventType)
                .returns("Unlinked Google Workspace account from Rhea Patel (by a technician)",
                        DeserializedDebeziumMessage::getMessage);
        assertThat(details.path("reason").asString()).isEqualTo("HAND");
    }

    @Test
    void deserialize_accountLinkedByATechnician_lineSaysByATechnician() {
        // setup
        ObjectNode linked = technicianChange("DIRECTORY_ACCOUNT_LINKED")
                .put("system", "MICROSOFT_365")
                .put("evidence", "TECHNICIAN_DECISION")
                .put("signInName", SIGN_IN_NAME);
        CommonDebeziumMessage message = message(linked);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result)
                .returns(UnifiedEventType.IDENTITY_ACCOUNT_LINKED, DeserializedDebeziumMessage::getUnifiedEventType)
                .returns("Linked Microsoft 365 account to Rhea Patel (by a technician)",
                        DeserializedDebeziumMessage::getMessage);
    }

    @ParameterizedTest
    @MethodSource("deviceActions")
    void deserialize_deviceAction_typeAndLine(String action, String eventType, String line) {
        // setup
        ObjectNode changed = deviceChange(action);
        CommonDebeziumMessage message = message(changed);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result)
                .returns(line, DeserializedDebeziumMessage::getMessage)
                .returns(false, DeserializedDebeziumMessage::getSkipProcessing);
        assertThat(result.getUnifiedEventType()).hasToString(eventType);
    }

    @ParameterizedTest
    @ValueSource(strings = {"DEVICE_SPARE_SET", "DEVICE_SHARED_SET"})
    void deserialize_spareActionWithoutPerson_processedAndNothingReadsNull(String action) {
        // setup
        ObjectNode changed = deviceChange(action);
        changed.remove("targetPersonId");
        changed.remove("targetPersonName");
        CommonDebeziumMessage message = message(changed);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result.getSkipProcessing()).isFalse();
        assertThat(result.getMessage()).contains(DEVICE_NAME).doesNotContain("null");
        assertThat(result.getDetails()).doesNotContain("null", "targetPersonId");
    }

    @Test
    void deserialize_deviceAction_detailsCarryTheDevice() {
        // setup
        ObjectNode changed = deviceChange("DEVICE_PRIMARY_USER_SET");
        CommonDebeziumMessage message = message(changed);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        JsonNode details = mapper.readTree(result.getDetails());
        assertThat(details.path("machineId").asString()).isEqualTo(MACHINE_ID);
        assertThat(details.path("deviceName").asString()).isEqualTo(DEVICE_NAME);
        assertThat(details.path("targetPersonId").asString()).isEqualTo(PERSON_ID);
    }

    @ParameterizedTest
    @ValueSource(strings = {"DEVICE_SPARE_SET", "DEVICE_SHARED_SET"})
    void deserialize_deviceUseAction_detailsCarryThePreviousUse(String action) {
        // setup
        ObjectNode changed = deviceChange(action).put("previousUse", "UNASSIGNED");
        CommonDebeziumMessage message = message(changed);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        JsonNode details = mapper.readTree(result.getDetails());
        assertThat(details.path("previousUse").asString()).isEqualTo("UNASSIGNED");
    }

    @ParameterizedTest
    @MethodSource("linesWithoutNames")
    void deserialize_deviceActionWithoutNames_lineStaysReadable(String action, String line) {
        // setup
        ObjectNode changed = deviceChange(action);
        changed.remove("deviceName");
        changed.remove("targetPersonName");
        CommonDebeziumMessage message = message(changed);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result.getMessage()).isEqualTo(line);
    }

    @Test
    void deserialize_deviceChange_machineIdCarriedForTheDeviceLog() {
        // setup
        ObjectNode changed = deviceChange("DEVICE_PRIMARY_USER_SET");
        CommonDebeziumMessage message = message(changed);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result.getMachineId()).isEqualTo(MACHINE_ID);
    }

    @ParameterizedTest
    @MethodSource("clientAccountActions")
    void deserialize_clientAccountAction_typeAndLine(String action, String eventType, String line) {
        // setup
        ObjectNode changed = deviceChange(action);
        CommonDebeziumMessage message = message(changed);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result)
                .returns(line, DeserializedDebeziumMessage::getMessage)
                .returns(false, DeserializedDebeziumMessage::getSkipProcessing);
        assertThat(result.getUnifiedEventType()).hasToString(eventType);
    }

    @ParameterizedTest
    @MethodSource("clientAccountLinesWithoutNames")
    void deserialize_clientAccountActionWithoutNames_lineStaysReadable(String action, String line) {
        // setup
        ObjectNode changed = technicianChange(action);
        changed.remove("targetPersonName");
        changed.remove("organizationName");
        CommonDebeziumMessage message = message(changed);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result.getMessage()).isEqualTo(line);
    }

    @ParameterizedTest
    @MethodSource("actionsWithAReason")
    void deserialize_actionWithAReason_lineEndsWithTheReason(String action, String reason, String line) {
        // setup
        ObjectNode changed = technicianChange(action).put("reason", reason);
        CommonDebeziumMessage message = message(changed);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result.getMessage()).isEqualTo(line);
    }

    @Test
    void deserialize_clientAccessSuspended_detailsCarryReasonCauseAndExpectedBackDate() {
        // setup
        ObjectNode changed = technicianChange("CLIENT_ACCESS_SUSPENDED")
                .put("reason", "on leave")
                .put("cause", "TECHNICIAN")
                .put("expectedBackOn", "2027-01-15");
        CommonDebeziumMessage message = message(changed);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        JsonNode details = mapper.readTree(result.getDetails());
        assertThat(details.path("reason").asString()).isEqualTo("on leave");
        assertThat(details.path("cause").asString()).isEqualTo("TECHNICIAN");
        assertThat(details.path("expectedBackOn").asString()).isEqualTo("2027-01-15");
    }

    @Test
    void deserialize_clientSessionEnded_detailsCarrySessionAndDevice() {
        // setup
        ObjectNode changed = deviceChange("CLIENT_SESSION_ENDED").put("sessionId", "session-1");
        CommonDebeziumMessage message = message(changed);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        JsonNode details = mapper.readTree(result.getDetails());
        assertThat(details.path("sessionId").asString()).isEqualTo("session-1");
        assertThat(details.path("machineId").asString()).isEqualTo(MACHINE_ID);
        assertThat(details.path("deviceName").asString()).isEqualTo(DEVICE_NAME);
    }

    @Test
    void deserialize_signInSettingChanged_detailsCarryTheSettingWithOldAndNewValue() {
        // setup
        ObjectNode changed = technicianChange("SIGN_IN_SETTING_CHANGED")
                .put("setting", "sessionDays")
                .put("oldValue", "30")
                .put("newValue", "7");
        CommonDebeziumMessage message = message(changed);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        JsonNode details = mapper.readTree(result.getDetails());
        assertThat(details.path("setting").asString()).isEqualTo("sessionDays");
        assertThat(details.path("oldValue").asString()).isEqualTo("30");
        assertThat(details.path("newValue").asString()).isEqualTo("7");
    }

    @Test
    void deserialize_personActsForThemselves_detailsCarryThePersonAsActorType() {
        // setup
        ObjectNode changed = technicianChange("CLIENT_PASSWORD_CHANGED").put("actorType", "PERSON");
        changed.remove("actorUserId");
        CommonDebeziumMessage message = message(changed);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        JsonNode details = mapper.readTree(result.getDetails());
        assertThat(details.path("actorType").asString()).isEqualTo("PERSON");
        assertThat(result.getSkipProcessing()).isFalse();
    }

    private ObjectNode deviceChange(String action) {
        return technicianChange(action)
                .put("machineId", MACHINE_ID)
                .put("deviceName", DEVICE_NAME);
    }

    private static Stream<Arguments> deviceActions() {
        return Stream.of(
                Arguments.of("DEVICE_PRIMARY_USER_SET", "IDENTITY_DEVICE_PRIMARY_USER_SET",
                        "Made Rhea Patel the primary user of LT-0455"),
                Arguments.of("DEVICE_PRIMARY_USER_CLEARED", "IDENTITY_DEVICE_PRIMARY_USER_CLEARED",
                        "Removed Rhea Patel as the primary user of LT-0455"),
                Arguments.of("DEVICE_SPARE_SET", "IDENTITY_DEVICE_SPARE_SET", "Marked LT-0455 as spare"),
                Arguments.of("DEVICE_SHARED_SET", "IDENTITY_DEVICE_SHARED_SET", "Marked LT-0455 as shared"));
    }

    private static Stream<Arguments> clientAccountActions() {
        return Stream.of(
                Arguments.of("CLIENT_ACCOUNT_INVITED", "IDENTITY_CLIENT_ACCOUNT_INVITED",
                        "Invited Rhea Patel to sign in to Fae"),
                Arguments.of("CLIENT_INVITE_RESENT", "IDENTITY_CLIENT_INVITE_RESENT", "Sent Rhea Patel a new invite"),
                Arguments.of("CLIENT_INVITE_REVOKED", "IDENTITY_CLIENT_INVITE_REVOKED",
                        "Took back the invite of Rhea Patel"),
                Arguments.of("CLIENT_ACCOUNT_ACTIVATED", "IDENTITY_CLIENT_ACCOUNT_ACTIVATED",
                        "Rhea Patel set up their account"),
                Arguments.of("CLIENT_ACCOUNT_CREATED_BY_SIGN_UP", "IDENTITY_CLIENT_ACCOUNT_CREATED_BY_SIGN_UP",
                        "Rhea Patel created their own account"),
                Arguments.of("CLIENT_ACCESS_SUSPENDED", "IDENTITY_CLIENT_ACCESS_SUSPENDED",
                        "Suspended client access for Rhea Patel"),
                Arguments.of("CLIENT_ACCESS_RESTORED", "IDENTITY_CLIENT_ACCESS_RESTORED",
                        "Restored client access for Rhea Patel"),
                Arguments.of("CLIENT_ACCOUNT_LOCKED", "IDENTITY_CLIENT_ACCOUNT_LOCKED",
                        "Locked the account of Rhea Patel after failed sign-ins"),
                Arguments.of("CLIENT_ACCOUNT_UNLOCKED", "IDENTITY_CLIENT_ACCOUNT_UNLOCKED",
                        "Unlocked the account of Rhea Patel"),
                Arguments.of("CLIENT_PASSWORD_RESET_SENT", "IDENTITY_CLIENT_PASSWORD_RESET_SENT",
                        "Sent Rhea Patel a password reset"),
                Arguments.of("CLIENT_PASSWORD_CHANGED", "IDENTITY_CLIENT_PASSWORD_CHANGED",
                        "Rhea Patel changed their password"),
                Arguments.of("SECOND_FACTOR_SET_UP", "IDENTITY_SECOND_FACTOR_SET_UP",
                        "Rhea Patel set up an authenticator app"),
                Arguments.of("SECOND_FACTOR_RESET", "IDENTITY_SECOND_FACTOR_RESET",
                        "Reset the authenticator app of Rhea Patel"),
                Arguments.of("RECOVERY_CODES_RENEWED", "IDENTITY_RECOVERY_CODES_RENEWED",
                        "Rhea Patel made new recovery codes"),
                Arguments.of("CLIENT_SESSION_ENDED", "IDENTITY_CLIENT_SESSION_ENDED",
                        "Ended a session of Rhea Patel on LT-0455"),
                Arguments.of("CLIENT_SIGNED_OUT_EVERYWHERE", "IDENTITY_CLIENT_SIGNED_OUT_EVERYWHERE",
                        "Signed Rhea Patel out everywhere"),
                Arguments.of("SIGN_IN_SETTING_CHANGED", "IDENTITY_SIGN_IN_SETTING_CHANGED",
                        "Changed a sign-in rule for Acme"),
                Arguments.of("SECOND_FACTOR_TURNED_OFF", "IDENTITY_SECOND_FACTOR_TURNED_OFF",
                        "Turned the second step off for Acme"),
                Arguments.of("CLIENT_ACCOUNT_DELETED", "IDENTITY_CLIENT_ACCOUNT_DELETED",
                        "Removed the account of Rhea Patel"));
    }

    private static Stream<Arguments> clientAccountLinesWithoutNames() {
        return Stream.of(
                Arguments.of("CLIENT_ACCOUNT_INVITED", "Invited a person to sign in to Fae"),
                Arguments.of("CLIENT_SESSION_ENDED", "Ended a session of a person on a device"),
                Arguments.of("SIGN_IN_SETTING_CHANGED", "Changed a sign-in rule for every customer"),
                Arguments.of("SECOND_FACTOR_TURNED_OFF", "Turned the second step off for every customer"));
    }

    private static Stream<Arguments> actionsWithAReason() {
        return Stream.of(
                Arguments.of("CLIENT_ACCESS_SUSPENDED", "on leave", "Suspended client access for Rhea Patel: on leave"),
                Arguments.of("SECOND_FACTOR_TURNED_OFF", "pilot week",
                        "Turned the second step off for Acme: pilot week"),
                Arguments.of("CLIENT_ACCESS_SUSPENDED", " ", "Suspended client access for Rhea Patel"));
    }

    private static Stream<Arguments> linesWithoutNames() {
        return Stream.of(
                Arguments.of("DEVICE_PRIMARY_USER_SET", "Made a person the primary user of a device"),
                Arguments.of("DEVICE_PRIMARY_USER_CLEARED", "Removed a person as the primary user of a device"),
                Arguments.of("DEVICE_SPARE_SET", "Marked a device as spare"),
                Arguments.of("DEVICE_SHARED_SET", "Marked a device as shared"));
    }

    private ObjectNode technicianChange(String action) {
        return mapper.createObjectNode()
                .put("accessChangeId", ACCESS_CHANGE_ID)
                .put("tenantId", TENANT_ID)
                .put("organizationId", ORGANIZATION_ID)
                .put("organizationName", ORGANIZATION_NAME)
                .put("action", action)
                .put("actorType", "TECHNICIAN")
                .put("actorUserId", ACTOR_USER_ID)
                .put("targetPersonId", PERSON_ID)
                .put("targetPersonName", PERSON_NAME)
                .put("occurredAt", OCCURRED_AT);
    }

    private static Stream<Arguments> absentAfterNodes() {
        JsonNode missing = null;
        JsonNode jsonNull = NullNode.getInstance();
        return Stream.of(Arguments.of(missing), Arguments.of(jsonNull));
    }

    private static CommonDebeziumMessage message(JsonNode after) {
        DebeziumMessage.Payload<JsonNode> payload = new DebeziumMessage.Payload<>();
        payload.setAfter(after);
        payload.setOperation("c");
        payload.setTimestamp(PROCESSING_TIMESTAMP);
        CommonDebeziumMessage message = new CommonDebeziumMessage();
        message.setPayload(payload);
        return message;
    }
}
