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

@Getter
@AllArgsConstructor
enum AccessChangeLine {

    PROFILE_CREATED(UnifiedEventType.IDENTITY_PROFILE_CREATED,
            change -> "Created profile for %s from %s",
            List.of(AccessChangeRow::person, AccessChangeRow::system)),
    DIRECTORY_ACCOUNT_LINKED(UnifiedEventType.IDENTITY_ACCOUNT_LINKED,
            AccessChangeLine::linkedTemplate,
            List.of(AccessChangeRow::system, AccessChangeRow::person)),
    DIRECTORY_ACCOUNT_UNLINKED(UnifiedEventType.IDENTITY_ACCOUNT_UNLINKED,
            AccessChangeLine::unlinkedTemplate,
            List.of(AccessChangeRow::system, AccessChangeRow::person)),
    CONTACT_ADDED(UnifiedEventType.IDENTITY_CONTACT_ADDED,
            AccessChangeLine::contactAddedTemplate,
            List.of(AccessChangeRow::person)),
    PROFILE_UPDATED(UnifiedEventType.IDENTITY_PROFILE_UPDATED,
            change -> "Updated profile of %s%s",
            List.of(AccessChangeRow::person, AccessChangeRow::changedFieldsNote)),
    CONTACT_REMOVED(UnifiedEventType.IDENTITY_CONTACT_REMOVED,
            change -> "Removed contact %s",
            List.of(AccessChangeRow::person)),
    ACCOUNT_MARKED_AS_PERSON(UnifiedEventType.IDENTITY_ACCOUNT_MARKED_AS_PERSON,
            change -> "Marked %s account as a person: %s",
            List.of(AccessChangeRow::system, AccessChangeRow::person)),
    PROFILE_MARKED_NOT_A_PERSON(UnifiedEventType.IDENTITY_PROFILE_MARKED_NOT_A_PERSON,
            change -> "Marked %s as not a person",
            List.of(AccessChangeRow::person)),
    POSSIBLE_DUPLICATE_DISMISSED(UnifiedEventType.IDENTITY_POSSIBLE_DUPLICATE_DISMISSED,
            change -> "Marked %s and %s as not the same person",
            List.of(AccessChangeRow::person, AccessChangeRow::otherPerson)),
    PROFILES_JOINED(UnifiedEventType.IDENTITY_PROFILES_JOINED,
            change -> "Joined %s into %s",
            List.of(AccessChangeRow::foldedPerson, AccessChangeRow::person));

    private static final Map<String, AccessChangeLine> BY_ACTION = Arrays.stream(values())
            .collect(Collectors.toMap(Enum::name, Function.identity()));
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
