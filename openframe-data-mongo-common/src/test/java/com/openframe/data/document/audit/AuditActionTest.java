package com.openframe.data.document.audit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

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

    @ParameterizedTest
    @CsvSource({
            "device.wipe, Device wipe requested",
            "device.package_manager.install, Package manager install sent",
            "remote_session.start, Remote session allowed",
            "script.run, Script run sent",
            "command.run, Command run sent",
            "execution.cancel, Run cancel sent",
            "script_schedule.run, Script schedule run sent",
            "software_schedule.run, Software schedule run sent",
            "software.install, Software install sent",
            "software.update, Software update sent",
            "software.adopt, Software adoption sent",
            "billing.subscription.update, Subscription change requested"
    })
    void labelOf_actionWhoseResultComesLater_doesNotSayItIsDone(String action, String expectedLabel) {
        // execution
        String label = AuditAction.labelOf(action);

        // verifications
        assertThat(label).isEqualTo(expectedLabel);
    }

    @ParameterizedTest
    @CsvSource({
            "api_key.disable, API key disabled: owner lost access",
            "billing.subscription.cancel, Subscription cancellation requested",
            "billing.usage_enforcement.change, AI token budget used up",
            "mesh.consent.change, Remote connection notice or consent in MeshCentral",
            "remote_recording.download, Recording opened or downloaded",
            "script.output.view, Script or its output viewed",
            "os_update.restart, Restart for OS updates sent or planned",
            "ticket.archive, All resolved tickets archived",
            "ticket.escalate, Ticket escalated automatically",
            "ticket.reopen, Ticket reopened by the end user",
            "directory.connection.create, Directory connection created",
            "directory.connection.disconnect, Directory disconnected",
            "directory.consent.revoke, Directory consent revoked by the customer",
            "ai.model_config.set, AI model saved for Mingo or Fae",
            "ai.guardrail_policy.set, Guardrail policy saved and activated"
    })
    void labelOf_actionWithAnEasilyMisreadName_saysWhatReallyHappened(String action, String expectedLabel) {
        // execution
        String label = AuditAction.labelOf(action);

        // verifications
        assertThat(label).isEqualTo(expectedLabel);
    }

    @ParameterizedTest
    @EnumSource(names = {"TENANT_BLOCK", "TENANT_UNBLOCK", "TENANT_SESSIONS_REVOKE", "USER_SESSIONS_REVOKE",
            "TENANT_SIGNING_KEY_REVOKE", "TENANT_SIGNING_KEYS_REVOKE_ALL", "TENANT_TRUST_OVERRIDE_SET",
            "TENANT_TRUST_OVERRIDE_DELETE", "TENANT_DELETION_REQUEST", "TENANT_DELETION_CANCEL",
            "TENANT_ERASURE_REQUEST", "STAFF_TENANT_ACCESS_START", "BACKOFFICE_ANNOUNCEMENT_SEND",
            "AI_BASE_RULE_CREATE", "AI_BASE_RULE_UPDATE", "AI_BASE_RULE_DELETE", "AI_BASE_RULE_RESTORE",
            "AI_BASE_TEMPLATE_CREATE", "AI_BASE_TEMPLATE_UPDATE", "AI_BASE_TEMPLATE_DELETE", "AI_BASE_TEMPLATE_RESTORE",
            "BLOCKED_EMAIL_ADD", "BLOCKED_EMAIL_REMOVE", "BLOCKED_EMAIL_DOMAIN_ADD", "BLOCKED_EMAIL_DOMAIN_REMOVE"})
    void getExplanation_neverInTheCustomersLog_sendsToSupport(AuditAction action) {
        // execution
        String explanation = action.getExplanation();

        // verifications
        assertThat(explanation).startsWith("This is never stored in this log")
                .contains("OpenFrame support can check it");
    }

    @Test
    void getExplanation_nameSaysEverything_none() {
        // setup
        AuditAction signIn = AuditAction.AUTH_LOGIN;

        // execution
        String explanation = signIn.getExplanation();

        // verifications
        assertThat(explanation).isNull();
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
}
