package com.openframe.core.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class InvitationAcceptTokenTest {

    @Test
    void generate_twoCalls_returnsDifferentUrlSafeTokensOf256Bits() {
        String first = InvitationAcceptToken.generate();
        String second = InvitationAcceptToken.generate();

        assertThat(first).isNotEqualTo(second);
        assertThat(first).matches("[A-Za-z0-9_-]{43}");
        assertThat(second).matches("[A-Za-z0-9_-]{43}");
    }

    @Test
    void hash_ofToken_isItsSha256AndDiffersPerToken() {
        String token = InvitationAcceptToken.generate();
        String other = InvitationAcceptToken.generate();

        assertThat(InvitationAcceptToken.hash(token)).isEqualTo(Sha256.hex(token));
        assertThat(InvitationAcceptToken.hash(token)).isNotEqualTo(InvitationAcceptToken.hash(other));
    }
}
