package com.openframe.api.service.installer;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NewInstallerLinkTest {

    private static final String TOKEN = "Xq7KpL2mN9vR4tYw8ZcB1dFg6HjS3aEu";
    private static final String RECIPIENT = "client@example.com";

    @Test
    void isEmailed_withRecipient_true() {
        // setup
        NewInstallerLink link = NewInstallerLink.builder().token(TOKEN).recipient(RECIPIENT).build();

        // execution
        boolean emailed = link.isEmailed();

        // verifications
        assertThat(emailed).isTrue();
    }

    @Test
    void isEmailed_withoutRecipient_false() {
        // setup
        NewInstallerLink link = NewInstallerLink.builder().token(TOKEN).build();

        // execution
        boolean emailed = link.isEmailed();

        // verifications
        assertThat(emailed).isFalse();
    }

    @Test
    void toString_neverCarriesTheToken() {
        // setup
        NewInstallerLink link = NewInstallerLink.builder().token(TOKEN).recipient(RECIPIENT).build();

        // execution
        String text = link.toString();

        // verifications
        assertThat(text).doesNotContain(TOKEN);
    }
}
