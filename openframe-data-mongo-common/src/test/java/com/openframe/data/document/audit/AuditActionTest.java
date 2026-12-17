package com.openframe.data.document.audit;

import org.junit.jupiter.api.Test;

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
}
