package com.openframe.data.document.audit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class AuditActionPersonSignInTest {

    @ParameterizedTest
    @CsvSource({
            "auth.session.renew,                    LOGIN,  Session renewal refused",
            "client_account.invite,                 CHANGE, Person invited to sign in",
            "client_account.invite.resend,          CHANGE, Sign-in invite sent again",
            "client_account.invite.revoke,          CHANGE, Sign-in invite revoked",
            "client_account.activate,               CHANGE, Client account activated",
            "client_account.lock,                   CHANGE, Client account locked",
            "client_account.unlock,                 CHANGE, Client account unlocked",
            "client_account.suspend,                CHANGE, Client access suspended",
            "client_account.restore,                CHANGE, Client access restored",
            "client_account.password_reset.send,    CHANGE, Client password reset sent",
            "client_account.password.change,        CHANGE, Client password changed",
            "client_account.session.end,            CHANGE, Client session ended",
            "client_account.sessions.end,           CHANGE, Client signed out everywhere",
            "client_account.delete,                 CHANGE, Client account deleted",
            "client_account.second_factor.set_up,   CHANGE, Authenticator app set up",
            "client_account.second_factor.replace,  CHANGE, Authenticator app replaced",
            "client_account.second_factor.reset,    CHANGE, Authenticator app reset",
            "client_account.recovery_codes.renew,   CHANGE, Recovery codes renewed",
            "client_account.setup.remind,           CHANGE, Set-up reminder sent"
    })
    void catalog_actionOnAPersonsAccount_hasItsLabelKindAndThePersonAsTarget(String name, AuditKind kind, String label) {
        // setup
        AuditAction[] catalog = AuditAction.values();

        // execution
        String actionLabel = AuditAction.labelOf(name);

        // verifications
        assertThat(actionLabel).isEqualTo(label);
        assertThat(Arrays.stream(catalog).filter(action -> action.getName().equals(name)))
                .extracting(AuditAction::getKind, action -> action.getTargetType().name())
                .containsExactly(tuple(kind, "PERSON"));
        assertThat(AuditAction.NAMES_HIDDEN_FROM_TENANT).doesNotContain(name);
    }

    @Test
    void labelOf_personTarget_readsPerson() {
        // setup
        String target = "PERSON";

        // execution
        String label = AuditTargetType.labelOf(target);

        // verifications
        assertThat(label).isEqualTo("Person");
    }

    @Test
    void signInNames_staffAndPeople_theFourActionsOfASignInOnly() {
        // setup
        String[] expected = {"auth.login", "auth.login.fail", "auth.logout", "auth.session.renew"};

        // execution
        List<String> signInNames = AuditAction.SIGN_IN_NAMES;

        // verifications
        assertThat(signInNames).containsExactly(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"cause", "expectedBackOn", "lockedUntil", "secondStep", "sessionId"})
    void detailKeys_ofTheAccountActions_exist(String key) {
        // setup
        AuditDetailKey[] keys = AuditDetailKey.values();

        // execution
        Stream<String> stored = Arrays.stream(keys).map(AuditDetailKey::getKey);

        // verifications
        assertThat(stored).contains(key);
    }
}
