package com.openframe.api.service.installer;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NewInstallerLinkTest {

    private static final String TOKEN = "Xq7KpL2mN9vR4tYw8ZcB1dFg6HjS3aEu";

    @Test
    void toString_neverCarriesTheToken() {
        // setup
        NewInstallerLink link = NewInstallerLink.builder().token(TOKEN).build();

        // execution
        String text = link.toString();

        // verifications
        assertThat(text).doesNotContain(TOKEN);
    }
}
