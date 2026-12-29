package com.openframe.data.document.audit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static com.openframe.data.document.audit.AuditAction.INSIGHT_GROUP_CUSTOMER_EMAIL_SEND;
import static org.assertj.core.api.Assertions.assertThat;

class AuditActionTest {

    private static final String CUSTOMER_EMAIL_SEND = "insight_group.customer_email.send";

    @Test
    void labelOf_incidentCustomerEmail_readsCustomerEmailed() {
        // setup
        String action = CUSTOMER_EMAIL_SEND;

        // execution
        String label = AuditAction.labelOf(action);

        // verifications
        assertThat(label).isEqualTo("Customer emailed");
    }

    @Test
    void labelOf_customerEmailWithoutAnAnswerFromTheProvider_saysItMayHaveBeenSent() {
        // setup
        String action = "insight_group.customer_email.unconfirmed";

        // execution
        String label = AuditAction.labelOf(action);

        // verifications
        assertThat(label).isEqualTo("Customer email may have been sent");
    }

    @Test
    void labelOf_customerEmailThatDidNotLeave_saysItWasNotSent() {
        // setup
        String action = "insight_group.customer_email.fail";

        // execution
        String label = AuditAction.labelOf(action);

        // verifications
        assertThat(label).isEqualTo("Customer email not sent");
    }

    @Test
    void labelOf_installerLinkCreated_saysCreatedNotSent() {
        // setup
        String action = "install_link.create";

        // execution
        String label = AuditAction.labelOf(action);

        // verifications
        assertThat(label).isEqualTo("Installer link created");
    }

    @Test
    void labelOf_installerLinkEmail_readsInstallerLinkEmailed() {
        // setup
        String action = "install_link.email.send";

        // execution
        String label = AuditAction.labelOf(action);

        // verifications
        assertThat(label).isEqualTo("Installer link emailed");
    }

    @Test
    void getTargetType_incidentCustomerEmail_changeOfTheIncident() {
        // setup
        AuditAction action = INSIGHT_GROUP_CUSTOMER_EMAIL_SEND;

        // execution
        AuditTargetType targetType = action.getTargetType();

        // verifications
        assertThat(targetType).isEqualTo(AuditTargetType.INSIGHT_GROUP);
        assertThat(action.getKind()).isEqualTo(AuditKind.CHANGE);
        assertThat(action.getName()).isEqualTo(CUSTOMER_EMAIL_SEND);
    }

    @ParameterizedTest
    @CsvSource({
            "ai.memory_rule.create, Mingo memory rule created",
            "ai.memory_rule.update, Mingo memory rule edited",
            "ai.memory_rule.forget, Mingo memory rule forgotten",
            "ai.memory_rule.delete, Mingo memory rule deleted"
    })
    void catalog_memoryRuleChange_usesReadableLabelsAndRuleTarget(String name, String expectedLabel) {
        // setup
        String targetName = "MEMORY_RULE";

        // execution
        String actionLabel = AuditAction.labelOf(name);
        String targetLabel = AuditTargetType.labelOf(targetName);

        // verifications
        assertThat(actionLabel).isEqualTo(expectedLabel);
        assertThat(targetLabel).isEqualTo("Memory rule");
        assertThat(AuditAction.values()).filteredOn(action -> action.getName().equals(name))
                .singleElement().satisfies(action -> {
                    assertThat(action.getKind()).isEqualTo(AuditKind.CHANGE);
                    assertThat(action.getTargetType().name()).isEqualTo(targetName);
                });
    }

    @Test
    void isStoredOnEveryRead_deviceSecrets_everyViewIsStored() {
        // execution / verifications
        assertThat(AuditAction.DEVICE_UNLOCK_PIN_VIEW.isStoredOnEveryRead()).isTrue();
        assertThat(AuditAction.DEVICE_RECOVERY_KEY_VIEW.isStoredOnEveryRead()).isTrue();
        assertThat(AuditAction.MAC_ENROLLMENT_LINK_VIEW.isStoredOnEveryRead()).isTrue();
    }
}
