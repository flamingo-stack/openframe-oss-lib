package com.openframe.stream.deserializer;

import com.openframe.data.model.enums.UnifiedEventType;
import com.openframe.data.model.enums.IntegratedToolType;
import com.openframe.data.model.enums.MessageType;
import com.openframe.kafka.model.debezium.CommonDebeziumMessage;
import com.openframe.kafka.model.debezium.DebeziumMessage;
import com.openframe.stream.model.fleet.debezium.DeserializedDebeziumMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.apache.commons.lang3.StringUtils.isBlank;

@Slf4j
@Component
@RequiredArgsConstructor
public class AccessChangeEventDeserializer implements KafkaMessageDeserializer {

    private static final DateTimeFormatter DAY_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd")
            .withZone(ZoneOffset.UTC);
    private static final String TOOL_EVENT_ID_SEPARATOR = "-";
    private static final String FIELD_ACCESS_CHANGE_ID = "accessChangeId";
    private static final String FIELD_TENANT_ID = "tenantId";
    private static final String FIELD_ORGANIZATION_ID = "organizationId";
    private static final String FIELD_ORGANIZATION_NAME = "organizationName";
    private static final String FIELD_ACTION = "action";
    private static final String FIELD_TARGET_PERSON_NAME = "targetPersonName";
    private static final String FIELD_SYSTEM = "system";
    private static final String FIELD_EVIDENCE = "evidence";
    private static final String FIELD_OCCURRED_AT = "occurredAt";
    private static final String FIELD_ACTOR_TYPE = "actorType";
    private static final String FIELD_CHANGED_FIELDS = "fields";
    private static final String FIELD_REASON = "reason";
    private static final String FIELD_OTHER_PROFILE_NAME = "otherProfileName";
    private static final String FIELD_FOLDED_NAME = "foldedName";
    private static final List<String> DETAIL_FIELDS = List.of(FIELD_ACTOR_TYPE, "actorUserId", "targetPersonId",
            FIELD_SYSTEM, FIELD_EVIDENCE, FIELD_REASON, "connectionId", "externalKey", "signInName",
            FIELD_CHANGED_FIELDS, "customersAdded", "customersRemoved", "otherProfileId", FIELD_OTHER_PROFILE_NAME,
            "reasons", "foldedProfileId", FIELD_FOLDED_NAME);

    private static final String PROFILE_CREATED = "PROFILE_CREATED";
    private static final String ACCOUNT_LINKED = "DIRECTORY_ACCOUNT_LINKED";
    private static final String ACCOUNT_UNLINKED = "DIRECTORY_ACCOUNT_UNLINKED";
    private static final String CONTACT_ADDED = "CONTACT_ADDED";
    private static final String PROFILE_UPDATED = "PROFILE_UPDATED";
    private static final String CONTACT_REMOVED = "CONTACT_REMOVED";
    private static final String ACCOUNT_MARKED_AS_PERSON = "ACCOUNT_MARKED_AS_PERSON";
    private static final String PROFILE_MARKED_NOT_A_PERSON = "PROFILE_MARKED_NOT_A_PERSON";
    private static final String POSSIBLE_DUPLICATE_DISMISSED = "POSSIBLE_DUPLICATE_DISMISSED";
    private static final String PROFILES_JOINED = "PROFILES_JOINED";
    private static final String VERIFIED_EMAIL = "VERIFIED_EMAIL";
    private static final String TECHNICIAN_DECISION = "TECHNICIAN_DECISION";
    private static final String UNLINKED_BY_HAND = "HAND";
    private static final String MIGRATION_ACTOR = "MIGRATION";
    private static final Map<String, UnifiedEventType> EVENT_TYPES = Map.of(
            PROFILE_CREATED, UnifiedEventType.IDENTITY_PROFILE_CREATED,
            ACCOUNT_LINKED, UnifiedEventType.IDENTITY_ACCOUNT_LINKED,
            ACCOUNT_UNLINKED, UnifiedEventType.IDENTITY_ACCOUNT_UNLINKED,
            CONTACT_ADDED, UnifiedEventType.IDENTITY_CONTACT_ADDED,
            PROFILE_UPDATED, UnifiedEventType.IDENTITY_PROFILE_UPDATED,
            CONTACT_REMOVED, UnifiedEventType.IDENTITY_CONTACT_REMOVED,
            ACCOUNT_MARKED_AS_PERSON, UnifiedEventType.IDENTITY_ACCOUNT_MARKED_AS_PERSON,
            PROFILE_MARKED_NOT_A_PERSON, UnifiedEventType.IDENTITY_PROFILE_MARKED_NOT_A_PERSON,
            POSSIBLE_DUPLICATE_DISMISSED, UnifiedEventType.IDENTITY_POSSIBLE_DUPLICATE_DISMISSED,
            PROFILES_JOINED, UnifiedEventType.IDENTITY_PROFILES_JOINED);
    private static final Map<String, String> SYSTEM_NAMES = Map.of(
            "MICROSOFT_365", "Microsoft 365",
            "GOOGLE_WORKSPACE", "Google Workspace");
    private static final String CREATED_MESSAGE = "Created profile for %s from %s";
    private static final String LINKED_VERIFIED_MESSAGE = "Linked %s account to %s (verified address)";
    private static final String LINKED_BY_SYNC_MESSAGE = "Linked %s account to %s (created by the sync)";
    private static final String LINKED_BY_HAND_MESSAGE = "Linked %s account to %s (by a technician)";
    private static final String UNLINKED_MESSAGE = "Unlinked %s account from %s (account gone)";
    private static final String UNLINKED_BY_HAND_MESSAGE = "Unlinked %s account from %s (by a technician)";
    private static final String MARKED_AS_PERSON_MESSAGE = "Marked %s account as a person: %s";
    private static final String MARKED_NOT_A_PERSON_MESSAGE = "Marked %s as not a person";
    private static final String DUPLICATE_DISMISSED_MESSAGE = "Marked %s and %s as not the same person";
    private static final String PROFILES_JOINED_MESSAGE = "Joined %s into %s";
    private static final String CONTACT_ADDED_MESSAGE = "Added contact %s";
    private static final String CONTACT_MOVED_MESSAGE = "Added contact %s (moved from the customer record)";
    private static final String PROFILE_UPDATED_MESSAGE = "Updated profile of %s";
    private static final String PROFILE_FIELDS_UPDATED_MESSAGE = "Updated profile of %s (%s)";
    private static final String CONTACT_REMOVED_MESSAGE = "Removed contact %s";
    private static final String UNNAMED_SYSTEM = "a directory";
    private static final String UNKNOWN_ACTION_MESSAGE = "Access change %s for %s";
    private static final String FIELD_SEPARATOR = ",";
    private static final String FIELD_LABEL_SEPARATOR = ", ";
    private static final Map<String, String> FIELD_LABELS = Map.of(
            "displayName", "name",
            "jobTitle", "title",
            "organizationIds", "customers");

    private final ObjectMapper mapper;

    @Override
    public MessageType getType() {
        return MessageType.ACCESS_CHANGE_EVENT;
    }

    @Override
    public DeserializedDebeziumMessage deserialize(CommonDebeziumMessage message, MessageType type) {
        DebeziumMessage.Payload<JsonNode> payload = message.getPayload();
        JsonNode after = payload.getAfter();
        if (after == null || after.isNull()) {
            return skipped(payload, null);
        }
        String action = text(after, FIELD_ACTION);
        Instant occurredAt = occurredAtOf(after);
        if (occurredAt == null) {
            log.warn("Skipping access change {} without a valid occurredAt", text(after, FIELD_ACCESS_CHANGE_ID));
            return skipped(payload, action);
        }
        UnifiedEventType eventType = eventTypeOf(action);
        boolean unknownAction = eventType == UnifiedEventType.UNKNOWN;
        if (unknownAction) {
            log.warn("Skipping access change {} with unknown action {}", text(after, FIELD_ACCESS_CHANGE_ID), action);
        }
        String ingestDay = DAY_FORMATTER.format(occurredAt);
        String toolEventId = toolEventId(after);
        String readableMessage = readableMessage(after, eventType, action);
        IntegratedToolType integratedToolType = type.getIntegratedToolType();
        String debeziumMessage = after.toString();
        String details = details(after);
        long eventTimestamp = occurredAt.toEpochMilli();
        String tenantId = text(after, FIELD_TENANT_ID);
        String organizationId = text(after, FIELD_ORGANIZATION_ID);
        String organizationName = text(after, FIELD_ORGANIZATION_NAME);
        return DeserializedDebeziumMessage.builder()
                .payload(payload)
                .ingestDay(ingestDay)
                .sourceEventType(action)
                .toolEventId(toolEventId)
                .unifiedEventType(eventType)
                .message(readableMessage)
                .integratedToolType(integratedToolType)
                .debeziumMessage(debeziumMessage)
                .details(details)
                .eventTimestamp(eventTimestamp)
                .skipProcessing(unknownAction)
                .isVisible(true)
                .tenantId(tenantId)
                .organizationId(organizationId)
                .organizationName(organizationName)
                .build();
    }

    private static Instant occurredAtOf(JsonNode after) {
        String occurredAtText = text(after, FIELD_OCCURRED_AT);
        if (occurredAtText == null) {
            return null;
        }
        try {
            return Instant.parse(occurredAtText);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static DeserializedDebeziumMessage skipped(DebeziumMessage.Payload<JsonNode> payload, String action) {
        return DeserializedDebeziumMessage.builder()
                .payload(payload)
                .sourceEventType(action)
                .unifiedEventType(UnifiedEventType.UNKNOWN)
                .skipProcessing(true)
                .build();
    }

    private static UnifiedEventType eventTypeOf(String action) {
        if (action == null) {
            return UnifiedEventType.UNKNOWN;
        }
        return EVENT_TYPES.getOrDefault(action, UnifiedEventType.UNKNOWN);
    }

    private static String toolEventId(JsonNode after) {
        String accessChangeId = text(after, FIELD_ACCESS_CHANGE_ID);
        String organizationId = text(after, FIELD_ORGANIZATION_ID);
        if (organizationId == null) {
            return accessChangeId;
        }
        return accessChangeId + TOOL_EVENT_ID_SEPARATOR + organizationId;
    }

    private static String readableMessage(JsonNode after, UnifiedEventType eventType, String action) {
        String person = text(after, FIELD_TARGET_PERSON_NAME);
        String system = systemName(after);
        return switch (eventType) {
            case IDENTITY_PROFILE_CREATED -> CREATED_MESSAGE.formatted(person, system);
            case IDENTITY_ACCOUNT_LINKED -> linkedMessage(after).formatted(system, person);
            case IDENTITY_ACCOUNT_UNLINKED -> unlinkedMessage(after).formatted(system, person);
            case IDENTITY_CONTACT_ADDED -> contactAddedMessage(after).formatted(person);
            case IDENTITY_PROFILE_UPDATED -> profileUpdatedMessage(after, person);
            case IDENTITY_CONTACT_REMOVED -> CONTACT_REMOVED_MESSAGE.formatted(person);
            case IDENTITY_ACCOUNT_MARKED_AS_PERSON -> MARKED_AS_PERSON_MESSAGE.formatted(system, person);
            case IDENTITY_PROFILE_MARKED_NOT_A_PERSON -> MARKED_NOT_A_PERSON_MESSAGE.formatted(person);
            case IDENTITY_POSSIBLE_DUPLICATE_DISMISSED -> duplicateDismissedMessage(after, person);
            case IDENTITY_PROFILES_JOINED -> profilesJoinedMessage(after, person);
            default -> UNKNOWN_ACTION_MESSAGE.formatted(action, person);
        };
    }

    private static String systemName(JsonNode after) {
        String systemCode = text(after, FIELD_SYSTEM);
        if (systemCode == null) {
            return UNNAMED_SYSTEM;
        }
        return SYSTEM_NAMES.getOrDefault(systemCode, systemCode);
    }

    private static String contactAddedMessage(JsonNode after) {
        String actorType = text(after, FIELD_ACTOR_TYPE);
        boolean isMovedFromTheCustomerRecord = MIGRATION_ACTOR.equals(actorType);
        return isMovedFromTheCustomerRecord ? CONTACT_MOVED_MESSAGE : CONTACT_ADDED_MESSAGE;
    }

    private static String profileUpdatedMessage(JsonNode after, String person) {
        String changedFields = text(after, FIELD_CHANGED_FIELDS);
        if (isBlank(changedFields)) {
            return PROFILE_UPDATED_MESSAGE.formatted(person);
        }
        String[] fieldNames = changedFields.split(FIELD_SEPARATOR);
        List<String> labels = Arrays.stream(fieldNames)
                .map(String::trim)
                .map(AccessChangeEventDeserializer::fieldLabel)
                .toList();
        String namedFields = String.join(FIELD_LABEL_SEPARATOR, labels);
        return PROFILE_FIELDS_UPDATED_MESSAGE.formatted(person, namedFields);
    }

    private static String fieldLabel(String field) {
        return FIELD_LABELS.getOrDefault(field, field);
    }

    private static String unlinkedMessage(JsonNode after) {
        String reason = text(after, FIELD_REASON);
        return UNLINKED_BY_HAND.equals(reason) ? UNLINKED_BY_HAND_MESSAGE : UNLINKED_MESSAGE;
    }

    private static String profilesJoinedMessage(JsonNode after, String person) {
        String foldedPerson = text(after, FIELD_FOLDED_NAME);
        return PROFILES_JOINED_MESSAGE.formatted(foldedPerson, person);
    }

    private static String duplicateDismissedMessage(JsonNode after, String person) {
        String otherPerson = text(after, FIELD_OTHER_PROFILE_NAME);
        return DUPLICATE_DISMISSED_MESSAGE.formatted(person, otherPerson);
    }

    private static String linkedMessage(JsonNode after) {
        String evidence = text(after, FIELD_EVIDENCE);
        if (TECHNICIAN_DECISION.equals(evidence)) {
            return LINKED_BY_HAND_MESSAGE;
        }
        return VERIFIED_EMAIL.equals(evidence) ? LINKED_VERIFIED_MESSAGE : LINKED_BY_SYNC_MESSAGE;
    }

    private String details(JsonNode after) {
        ObjectNode details = mapper.createObjectNode();
        DETAIL_FIELDS.stream()
                .filter(after::hasNonNull)
                .forEach(field -> copyField(after, details, field));
        return details.toString();
    }

    private static void copyField(JsonNode after, ObjectNode details, String field) {
        JsonNode value = after.get(field);
        details.set(field, value);
    }

    private static String text(JsonNode node, String field) {
        return node.path(field).asString(null);
    }
}
