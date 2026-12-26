package com.openframe.data.document.audit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Arrays;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class AuditActionSignUpAndRulesTest {

    @ParameterizedTest
    @CsvSource({
            "client_account.sign_up,          PERSON,       Client account made by sign-up",
            "client_sign_in_settings.update,  ORGANIZATION, Client sign-in rules changed"
    })
    void catalog_signUpAndChangeOfTheRules_aChangeWithItsLabelAndTargetShownToTheTenant(
            String name, AuditTargetType target, String label) {
        // setup
        AuditAction[] catalog = AuditAction.values();

        // execution
        String actionLabel = AuditAction.labelOf(name);

        // verifications
        assertThat(actionLabel).isEqualTo(label);
        assertThat(Arrays.stream(catalog).filter(action -> action.getName().equals(name)))
                .extracting(AuditAction::getKind, AuditAction::getTargetType)
                .containsExactly(tuple(AuditKind.CHANGE, target));
        assertThat(AuditAction.NAMES_HIDDEN_FROM_TENANT).doesNotContain(name);
        assertThat(AuditAction.SIGN_IN_NAMES).doesNotContain(name);
    }

    @Test
    void detailKeys_newProfileOfASignUp_exists() {
        // setup
        AuditDetailKey[] keys = AuditDetailKey.values();

        // execution
        Stream<String> stored = Arrays.stream(keys).map(AuditDetailKey::getKey);

        // verifications
        assertThat(stored).contains("newProfile");
    }
}
