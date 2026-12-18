package com.openframe.api.service.installer;

import com.openframe.core.service.SecretKeyGenerator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class InstallerLinkCodeTest {

    private static final String TOKEN = "Xq7KpL2mN9vR4tYw8ZcB1dFg6HjS3aEu";

    @ParameterizedTest
    @CsvSource({
            "Xq7KpL2mN9vR4tYw8ZcB1dFg6HjS3aEu, TQcXKEOn9y30W22Ukai9IBfAOwXVU4oD",
            "AbCdEfGhIjKlMnOpQrStUvWxYz012345, 0QZp5EtjZHOHQEZrbNSR94wrN9HJG5lt"
    })
    void of_knownToken_returnsTheSameCodeForever(String token, String expectedCode) {
        // setup

        // execution
        String code = InstallerLinkCode.of(token);

        // verifications
        assertThat(code).isEqualTo(expectedCode);
    }

    @Test
    void of_token_returnsACodeShapedLikeAnInstallCode() {
        // setup

        // execution
        String code = InstallerLinkCode.of(TOKEN);

        // verifications
        assertThat(SecretKeyGenerator.hasKeyShape(code)).isTrue();
    }

    @Test
    void of_token_codeDiffersFromTheToken() {
        // setup

        // execution
        String code = InstallerLinkCode.of(TOKEN);

        // verifications
        assertThat(code).isNotEqualTo(TOKEN);
    }
}
