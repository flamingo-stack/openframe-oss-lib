package com.openframe.data.document.audit;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class AuditActionAddressChangeTest {

    private static final String NAME = "client_account.address.change";

    @Test
    void catalog_signInAddressOfAnAccountChanged_changeOfAPersonThatTheTenantSees() {
        // setup
        AuditAction[] catalog = AuditAction.values();

        // execution
        String label = AuditAction.labelOf(NAME);

        // verifications
        assertThat(label).isEqualTo("Sign-in address changed");
        assertThat(Arrays.stream(catalog).filter(action -> action.getName().equals(NAME)))
                .extracting(AuditAction::getKind, AuditAction::getTargetType)
                .containsExactly(tuple(AuditKind.CHANGE, AuditTargetType.PERSON));
        assertThat(AuditAction.NAMES_HIDDEN_FROM_TENANT).doesNotContain(NAME);
    }
}
