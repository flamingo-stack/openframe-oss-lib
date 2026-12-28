package com.openframe.data.model.enums;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class UnifiedEventTypeTest {

    @Test
    void remoteSessionDeleted_isAnInfoEventWithItsSummary() {
        // setup
        UnifiedEventType type = UnifiedEventType.REMOTE_SESSION_DELETED;

        // execution
        Severity severity = type.getSeverity();
        String summary = type.getSummary();

        // verifications
        assertThat(severity).isEqualTo(Severity.INFO);
        assertThat(summary).isEqualTo("Remote session deleted");
    }

    @ParameterizedTest
    @CsvSource({
            "REMOTE_CLIPBOARD_COPIED, Clipboard copied from the remote device",
            "REMOTE_CLIPBOARD_PASTED, Clipboard pasted to the remote device"
    })
    void clipboardTypes_infoWithTheirSummaries(UnifiedEventType type, String expectedSummary) {
        // execution
        Severity severity = type.getSeverity();
        String summary = type.getSummary();

        // verifications
        assertThat(severity).isEqualTo(Severity.INFO);
        assertThat(summary).isEqualTo(expectedSummary);
    }

    @ParameterizedTest
    @CsvSource({
            "IDENTITY_PROFILE_CREATED, Profile created",
            "IDENTITY_ACCOUNT_LINKED, Account linked",
            "IDENTITY_ACCOUNT_UNLINKED, Account unlinked",
            "IDENTITY_CONTACT_ADDED, Contact added",
            "IDENTITY_PROFILE_UPDATED, Profile updated",
            "IDENTITY_CONTACT_REMOVED, Contact removed",
            "IDENTITY_ACCOUNT_MARKED_AS_PERSON, Account marked as a person",
            "IDENTITY_PROFILE_MARKED_NOT_A_PERSON, Profile marked not a person",
            "IDENTITY_POSSIBLE_DUPLICATE_DISMISSED, Possible duplicate dismissed",
            "IDENTITY_PROFILES_JOINED, Profiles joined",
            "IDENTITY_DEVICE_PRIMARY_USER_SET, Primary user of a device set",
            "IDENTITY_DEVICE_PRIMARY_USER_CLEARED, Primary user of a device cleared",
            "IDENTITY_DEVICE_SPARE_SET, Device marked as spare",
            "IDENTITY_DEVICE_SHARED_SET, Device marked as shared"
    })
    void identityEventTypes_allInfoSeverityWithTheirSummaries(String name, String expectedSummary) {
        // setup
        UnifiedEventType type = UnifiedEventType.valueOf(name);

        // execution
        Severity severity = type.getSeverity();
        String summary = type.getSummary();

        // verifications
        assertThat(severity).isEqualTo(Severity.INFO);
        assertThat(summary).isEqualTo(expectedSummary);
    }

    @ParameterizedTest
    @CsvSource({
            "HOST_WIPE_REQUESTED, CRITICAL, Host wipe requested",
            "HOST_WIPED, CRITICAL, Host wiped",
            "HOST_WIPE_FAILED, ERROR, Host wipe failed"
    })
    void hostWipeTypes_severityAndSummary(UnifiedEventType type, Severity expectedSeverity, String expectedSummary) {
        // execution
        Severity severity = type.getSeverity();
        String summary = type.getSummary();

        // verifications
        assertThat(severity).isEqualTo(expectedSeverity);
        assertThat(summary).isEqualTo(expectedSummary);
    }

    @ParameterizedTest
    @CsvSource({
            "HOST_LOCK_REQUESTED, WARNING, Host lock requested",
            "HOST_LOCKED, WARNING, Host locked",
            "HOST_LOCK_FAILED, ERROR, Host lock failed",
            "HOST_UNLOCKED, INFO, Host unlocked",
            "HOST_UNLOCK_FAILED, ERROR, Host unlock failed",
            "HOST_UNLOCK_PIN_READ, WARNING, Host unlock PIN read"
    })
    void hostLockTypes_severityAndSummary(UnifiedEventType type, Severity expectedSeverity, String expectedSummary) {
        // execution
        Severity severity = type.getSeverity();
        String summary = type.getSummary();

        // verifications
        assertThat(severity).isEqualTo(expectedSeverity);
        assertThat(summary).isEqualTo(expectedSummary);
    }
}
