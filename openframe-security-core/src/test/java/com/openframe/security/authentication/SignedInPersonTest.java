package com.openframe.security.authentication;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SignedInPersonTest {

    private static final String PERSON_ID = "profile-1";
    private static final String SESSION_ID = "session-1";

    @Test
    void of_personAndSession_somebodyWithBoth() {
        // setup
        String personId = PERSON_ID;

        // execution
        SignedInPerson somebody = SignedInPerson.of(personId, SESSION_ID);

        // verifications
        assertThat(somebody)
                .extracting(SignedInPerson::getPersonId, SignedInPerson::getSessionId, SignedInPerson::isNobody)
                .containsExactly(PERSON_ID, SESSION_ID, false);
    }

    @Test
    void nobody_noArguments_noPersonAndNoSession() {
        // setup
        SignedInPerson sameAnswerAsBefore = SignedInPerson.nobody();

        // execution
        SignedInPerson nobody = SignedInPerson.nobody();

        // verifications
        assertThat(nobody)
                .isEqualTo(sameAnswerAsBefore)
                .extracting(SignedInPerson::getPersonId, SignedInPerson::getSessionId, SignedInPerson::isNobody)
                .containsExactly(null, null, true);
    }

    @Test
    void toString_somebody_personAndSessionNotShown() {
        // setup
        SignedInPerson somebody = SignedInPerson.of(PERSON_ID, SESSION_ID);

        // execution
        String text = somebody.toString();

        // verifications
        assertThat(text).doesNotContain(PERSON_ID, SESSION_ID);
    }
}
