package com.openframe.stream.deserializer;

import com.openframe.data.model.enums.UnifiedEventType;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.apache.commons.lang3.StringUtils.isBlank;

@Getter
@AllArgsConstructor
enum AccessChangeLine {

    PROFILE_CREATED(UnifiedEventType.IDENTITY_PROFILE_CREATED,
            change -> "Created profile for %s from %s",
            List.of(AccessChangeRow::person, AccessChangeLine::systemName),
            AccessChangeRow.ACCOUNT_DETAILS),
    DIRECTORY_ACCOUNT_LINKED(UnifiedEventType.IDENTITY_ACCOUNT_LINKED,
            AccessChangeLine::linkedTemplate,
            List.of(AccessChangeLine::systemName, AccessChangeRow::person),
            AccessChangeRow.ACCOUNT_DETAILS),
    DIRECTORY_ACCOUNT_UNLINKED(UnifiedEventType.IDENTITY_ACCOUNT_UNLINKED,
            AccessChangeLine::unlinkedTemplate,
            List.of(AccessChangeLine::systemName, AccessChangeRow::person),
            AccessChangeRow.ACCOUNT_DETAILS),
    CONTACT_ADDED(UnifiedEventType.IDENTITY_CONTACT_ADDED,
            AccessChangeLine::contactAddedTemplate,
            List.of(AccessChangeRow::person),
            AccessChangeRow.NO_DETAILS),
    PROFILE_UPDATED(UnifiedEventType.IDENTITY_PROFILE_UPDATED,
            change -> "Updated profile of %s%s",
            List.of(AccessChangeRow::person, AccessChangeLine::changedFieldsNote),
            AccessChangeRow.PROFILE_UPDATE_DETAILS),
    CONTACT_REMOVED(UnifiedEventType.IDENTITY_CONTACT_REMOVED,
            change -> "Removed contact %s",
            List.of(AccessChangeRow::person),
            AccessChangeRow.NO_DETAILS),
    ACCOUNT_MARKED_AS_PERSON(UnifiedEventType.IDENTITY_ACCOUNT_MARKED_AS_PERSON,
            change -> "Marked %s account as a person: %s",
            List.of(AccessChangeLine::systemName, AccessChangeRow::person),
            AccessChangeRow.ACCOUNT_DETAILS),
    PROFILE_MARKED_NOT_A_PERSON(UnifiedEventType.IDENTITY_PROFILE_MARKED_NOT_A_PERSON,
            change -> "Marked %s as not a person",
            List.of(AccessChangeRow::person),
            AccessChangeRow.NO_DETAILS),
    POSSIBLE_DUPLICATE_DISMISSED(UnifiedEventType.IDENTITY_POSSIBLE_DUPLICATE_DISMISSED,
            change -> "Marked %s and %s as not the same person",
            List.of(AccessChangeRow::person, AccessChangeRow::otherPerson),
            AccessChangeRow.DISMISSAL_DETAILS),
    PROFILES_JOINED(UnifiedEventType.IDENTITY_PROFILES_JOINED,
            change -> "Joined %s into %s",
            List.of(AccessChangeRow::foldedPerson, AccessChangeRow::person),
            AccessChangeRow.JOIN_DETAILS),
    DEVICE_PRIMARY_USER_SET(UnifiedEventType.IDENTITY_DEVICE_PRIMARY_USER_SET,
            change -> "Made %s the primary user of %s",
            List.of(AccessChangeRow::primaryUser, AccessChangeRow::device),
            AccessChangeRow.DEVICE_DETAILS),
    DEVICE_PRIMARY_USER_CLEARED(UnifiedEventType.IDENTITY_DEVICE_PRIMARY_USER_CLEARED,
            change -> "Removed %s as the primary user of %s",
            List.of(AccessChangeRow::primaryUser, AccessChangeRow::device),
            AccessChangeRow.DEVICE_DETAILS),
    DEVICE_SPARE_SET(UnifiedEventType.IDENTITY_DEVICE_SPARE_SET,
            change -> "Marked %s as spare",
            List.of(AccessChangeRow::device),
            AccessChangeRow.DEVICE_USE_DETAILS),
    DEVICE_SHARED_SET(UnifiedEventType.IDENTITY_DEVICE_SHARED_SET,
            change -> "Marked %s as shared",
            List.of(AccessChangeRow::device),
            AccessChangeRow.DEVICE_USE_DETAILS),
    CLIENT_ACCOUNT_INVITED(UnifiedEventType.IDENTITY_CLIENT_ACCOUNT_INVITED,
            change -> "Invited %s to sign in to Fae",
            List.of(AccessChangeRow::accountOwner),
            AccessChangeRow.NO_DETAILS),
    CLIENT_INVITE_RESENT(UnifiedEventType.IDENTITY_CLIENT_INVITE_RESENT,
            change -> "Sent %s a new invite",
            List.of(AccessChangeRow::accountOwner),
            AccessChangeRow.NO_DETAILS),
    CLIENT_INVITE_REVOKED(UnifiedEventType.IDENTITY_CLIENT_INVITE_REVOKED,
            change -> "Took back the invite of %s",
            List.of(AccessChangeRow::accountOwner),
            AccessChangeRow.NO_DETAILS),
    CLIENT_ACCOUNT_ACTIVATED(UnifiedEventType.IDENTITY_CLIENT_ACCOUNT_ACTIVATED,
            change -> "%s set up their account",
            List.of(AccessChangeRow::accountOwner),
            AccessChangeRow.NO_DETAILS),
    CLIENT_ACCOUNT_CREATED_BY_SIGN_UP(UnifiedEventType.IDENTITY_CLIENT_ACCOUNT_CREATED_BY_SIGN_UP,
            change -> "%s created their own account",
            List.of(AccessChangeRow::accountOwner),
            AccessChangeRow.SIGN_UP_DETAILS),
    CLIENT_ACCESS_SUSPENDED(UnifiedEventType.IDENTITY_CLIENT_ACCESS_SUSPENDED,
            change -> "Suspended client access for %s%s",
            List.of(AccessChangeRow::accountOwner, AccessChangeLine::reasonNote),
            AccessChangeRow.SUSPENSION_DETAILS),
    CLIENT_ACCESS_RESTORED(UnifiedEventType.IDENTITY_CLIENT_ACCESS_RESTORED,
            change -> "Restored client access for %s",
            List.of(AccessChangeRow::accountOwner),
            AccessChangeRow.NO_DETAILS),
    CLIENT_ACCOUNT_LOCKED(UnifiedEventType.IDENTITY_CLIENT_ACCOUNT_LOCKED,
            change -> "Locked the account of %s after failed sign-ins",
            List.of(AccessChangeRow::accountOwner),
            AccessChangeRow.NO_DETAILS),
    CLIENT_ACCOUNT_UNLOCKED(UnifiedEventType.IDENTITY_CLIENT_ACCOUNT_UNLOCKED,
            change -> "Unlocked the account of %s",
            List.of(AccessChangeRow::accountOwner),
            AccessChangeRow.NO_DETAILS),
    CLIENT_PASSWORD_RESET_SENT(UnifiedEventType.IDENTITY_CLIENT_PASSWORD_RESET_SENT,
            change -> "Sent %s a password reset",
            List.of(AccessChangeRow::accountOwner),
            AccessChangeRow.NO_DETAILS),
    CLIENT_PASSWORD_CHANGED(UnifiedEventType.IDENTITY_CLIENT_PASSWORD_CHANGED,
            change -> "%s changed their password",
            List.of(AccessChangeRow::accountOwner),
            AccessChangeRow.NO_DETAILS),
    SECOND_FACTOR_SET_UP(UnifiedEventType.IDENTITY_SECOND_FACTOR_SET_UP,
            change -> "%s set up an authenticator app",
            List.of(AccessChangeRow::accountOwner),
            AccessChangeRow.SECOND_FACTOR_SET_UP_DETAILS),
    SECOND_FACTOR_RESET(UnifiedEventType.IDENTITY_SECOND_FACTOR_RESET,
            change -> "Reset the authenticator app of %s",
            List.of(AccessChangeRow::accountOwner),
            AccessChangeRow.NO_DETAILS),
    RECOVERY_CODES_RENEWED(UnifiedEventType.IDENTITY_RECOVERY_CODES_RENEWED,
            change -> "%s made new recovery codes",
            List.of(AccessChangeRow::accountOwner),
            AccessChangeRow.NO_DETAILS),
    CLIENT_SESSION_ENDED(UnifiedEventType.IDENTITY_CLIENT_SESSION_ENDED,
            change -> "Ended a session of %s on %s",
            List.of(AccessChangeRow::accountOwner, AccessChangeRow::device),
            AccessChangeRow.SESSION_DETAILS),
    CLIENT_SIGNED_OUT_EVERYWHERE(UnifiedEventType.IDENTITY_CLIENT_SIGNED_OUT_EVERYWHERE,
            change -> "Signed %s out everywhere",
            List.of(AccessChangeRow::accountOwner),
            AccessChangeRow.NO_DETAILS),
    SIGN_IN_SETTING_CHANGED(UnifiedEventType.IDENTITY_SIGN_IN_SETTING_CHANGED,
            change -> "Changed a sign-in rule for %s",
            List.of(AccessChangeRow::customer),
            AccessChangeRow.SIGN_IN_SETTING_DETAILS),
    SECOND_FACTOR_TURNED_OFF(UnifiedEventType.IDENTITY_SECOND_FACTOR_TURNED_OFF,
            change -> "Turned the second step off for %s%s",
            List.of(AccessChangeRow::customer, AccessChangeLine::reasonNote),
            AccessChangeRow.SIGN_IN_SETTING_DETAILS),
    CLIENT_ACCOUNT_DELETED(UnifiedEventType.IDENTITY_CLIENT_ACCOUNT_DELETED,
            change -> "Removed the account of %s",
            List.of(AccessChangeRow::accountOwner),
            AccessChangeRow.NO_DETAILS),
    CLIENT_SETUP_REMINDER_SENT(UnifiedEventType.IDENTITY_CLIENT_SETUP_REMINDER_SENT,
            change -> "Sent %s a reminder to finish setting up their account",
            List.of(AccessChangeRow::accountOwner),
            AccessChangeRow.NO_DETAILS);

    private static final Map<String, AccessChangeLine> BY_ACTION = Arrays.stream(values())
            .collect(Collectors.toMap(Enum::name, Function.identity()));
    private static final List<String> SHOWN_DETAILS = Stream.concat(
                    AccessChangeRow.DETAILS_OF_EVERY_ACTION.stream(),
                    Arrays.stream(values()).map(AccessChangeLine::getDetailFields).flatMap(List::stream))
            .distinct()
            .toList();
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
    private static final String NO_REASON_NOTE = "";
    private static final String REASON_NOTE = ": %s";
    private static final String UNKNOWN_ACTION_MESSAGE = "Access change %s for %s";
    private static final String LINKED_VERIFIED_MESSAGE = "Linked %s account to %s (verified address)";
    private static final String LINKED_BY_SYNC_MESSAGE = "Linked %s account to %s (created by the sync)";
    private static final String LINKED_BY_HAND_MESSAGE = "Linked %s account to %s (by a technician)";
    private static final String UNLINKED_MESSAGE = "Unlinked %s account from %s (account gone)";
    private static final String UNLINKED_BY_HAND_MESSAGE = "Unlinked %s account from %s (by a technician)";
    private static final String CONTACT_ADDED_MESSAGE = "Added contact %s";
    private static final String CONTACT_MOVED_MESSAGE = "Added contact %s (moved from the customer record)";
    private static final String VERIFIED_EMAIL = "VERIFIED_EMAIL";
    private static final String TECHNICIAN_DECISION = "TECHNICIAN_DECISION";
    private static final String UNLINKED_BY_HAND = "HAND";
    private static final String MIGRATION_ACTOR = "MIGRATION";

    private final UnifiedEventType eventType;
    private final Function<AccessChangeRow, String> template;
    private final List<Function<AccessChangeRow, String>> shownValues;
    private final List<String> detailFields;

    static List<String> shownDetails() {
        return SHOWN_DETAILS;
    }

    static UnifiedEventType eventTypeOf(String action) {
        return of(action)
                .map(AccessChangeLine::getEventType)
                .orElse(UnifiedEventType.UNKNOWN);
    }

    static String lineOf(String action, AccessChangeRow change) {
        return of(action)
                .map(line -> line.lineOf(change))
                .orElseGet(() -> unknownActionLine(action, change));
    }

    private static Optional<AccessChangeLine> of(String action) {
        return Optional.ofNullable(action).map(BY_ACTION::get);
    }

    private String lineOf(AccessChangeRow change) {
        String chosenTemplate = template.apply(change);
        Object[] shown = shownValues.stream()
                .map(value -> value.apply(change))
                .toArray();
        return chosenTemplate.formatted(shown);
    }

    private static String unknownActionLine(String action, AccessChangeRow change) {
        String person = change.person();
        return UNKNOWN_ACTION_MESSAGE.formatted(action, person);
    }

    private static String systemName(AccessChangeRow change) {
        String systemCode = change.systemCode();
        if (systemCode == null) {
            return UNNAMED_SYSTEM;
        }
        return SYSTEM_NAMES.getOrDefault(systemCode, systemCode);
    }

    private static String changedFieldsNote(AccessChangeRow change) {
        String changedFields = change.changedFields();
        if (isBlank(changedFields)) {
            return NO_FIELDS_NOTE;
        }
        String[] fieldNames = changedFields.split(FIELD_SEPARATOR);
        List<String> labels = Arrays.stream(fieldNames)
                .map(String::trim)
                .map(AccessChangeLine::fieldLabel)
                .toList();
        String namedFields = String.join(FIELD_LABEL_SEPARATOR, labels);
        return FIELDS_NOTE.formatted(namedFields);
    }

    private static String reasonNote(AccessChangeRow change) {
        String reason = change.reason();
        if (isBlank(reason)) {
            return NO_REASON_NOTE;
        }
        String statedReason = reason.trim();
        return REASON_NOTE.formatted(statedReason);
    }

    private static String fieldLabel(String field) {
        return FIELD_LABELS.getOrDefault(field, field);
    }

    private static String linkedTemplate(AccessChangeRow change) {
        String evidence = change.evidence();
        if (TECHNICIAN_DECISION.equals(evidence)) {
            return LINKED_BY_HAND_MESSAGE;
        }
        return VERIFIED_EMAIL.equals(evidence) ? LINKED_VERIFIED_MESSAGE : LINKED_BY_SYNC_MESSAGE;
    }

    private static String unlinkedTemplate(AccessChangeRow change) {
        String reason = change.reason();
        return UNLINKED_BY_HAND.equals(reason) ? UNLINKED_BY_HAND_MESSAGE : UNLINKED_MESSAGE;
    }

    private static String contactAddedTemplate(AccessChangeRow change) {
        String actorType = change.actorType();
        boolean isMovedFromTheCustomerRecord = MIGRATION_ACTOR.equals(actorType);
        return isMovedFromTheCustomerRecord ? CONTACT_MOVED_MESSAGE : CONTACT_ADDED_MESSAGE;
    }
}
