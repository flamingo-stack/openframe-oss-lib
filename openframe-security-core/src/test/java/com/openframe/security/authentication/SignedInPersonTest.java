package com.openframe.security.authentication;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SignedInPersonTest {

    private static final String PERSON_ID = "profile-1";

    @Test
    void of_person_somebody() {
        // execution
        SignedInPerson somebody = SignedInPerson.of(PERSON_ID);

        // verifications
        assertThat(somebody)
                .extracting(SignedInPerson::getPersonId)
                .isEqualTo(PERSON_ID);
    }

    @Test
    void nobody_noArguments_noPerson() {
        // setup
        SignedInPerson sameAnswerAsBefore = SignedInPerson.nobody();

        // execution
        SignedInPerson nobody = SignedInPerson.nobody();

        // verifications
        assertThat(nobody)
                .isEqualTo(sameAnswerAsBefore)
                .extracting(SignedInPerson::getPersonId)
                .isNull();
    }

    @Test
    void toString_somebody_personNotShown() {
        // setup
        SignedInPerson somebody = SignedInPerson.of(PERSON_ID);

        // execution
        String text = somebody.toString();

        // verifications
        assertThat(text).doesNotContain(PERSON_ID);
    }
}
