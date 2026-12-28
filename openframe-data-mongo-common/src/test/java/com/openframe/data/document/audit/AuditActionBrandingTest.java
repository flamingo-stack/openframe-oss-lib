package com.openframe.data.document.audit;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AuditActionBrandingTest {

    @Test
    void brandingUpdate_definition_changeOnBrandingTarget() {
        // setup
        AuditAction action = AuditAction.BRANDING_UPDATE;

        // execution
        String name = action.getName();

        // verifications
        assertThat(name).isEqualTo("branding.update");
        assertThat(action)
                .extracting(AuditAction::getKind, AuditAction::getTargetType)
                .containsExactly(AuditKind.CHANGE, AuditTargetType.BRANDING);
    }

    @Test
    void labelOf_brandingUpdate_brandingNameChanged() {
        // setup
        String name = "branding.update";

        // execution
        String label = AuditAction.labelOf(name);

        // verifications
        assertThat(label).isEqualTo("Branding name changed");
    }

    @Test
    void actionsHiddenFromTenant_brandingUpdate_notHidden() {
        // setup
        String name = AuditAction.BRANDING_UPDATE.getName();

        // execution
        boolean hidden = AuditAction.ACTIONS_HIDDEN_FROM_TENANT.contains(name);

        // verifications
        assertThat(hidden).isFalse();
    }

    @Test
    void labelOf_brandingTarget_branding() {
        // setup
        String name = AuditTargetType.BRANDING.name();

        // execution
        String label = AuditTargetType.labelOf(name);

        // verifications
        assertThat(label).isEqualTo("Branding");
    }
}
