package com.openframe.data.document.ticket;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RequesterSourceTest {

    @Test
    void valueOf_storedFaeSignIn_isReadable() {
        // setup
        String stored = "FAE_SIGN_IN";

        // execution
        RequesterSource source = RequesterSource.valueOf(stored);

        // verifications
        assertThat(source).hasToString(stored);
    }

    @Test
    void of_faeSignIn_requesterKeepsTheSource() {
        // setup
        RequesterSource source = RequesterSource.valueOf("FAE_SIGN_IN");

        // execution
        RequesterPerson requester = RequesterPerson.of("profile-1", source);

        // verifications
        assertThat(requester)
                .returns("profile-1", RequesterPerson::getProfileId)
                .returns(source, RequesterPerson::getSource);
    }
}
