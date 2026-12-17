package com.openframe.authz.config.oidc;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Criteria 2, 4 and 5 of CU-17tkuw6g459. */
class AppleSSOPropertiesTest {

    private static final String VERSION = "projects/p/locations/global/keyRings/r/cryptoKeys/apple/cryptoKeyVersions/1";

    private static AppleSSOProperties apple(String privateKey) {
        AppleSSOProperties props = new AppleSSOProperties();
        props.setDefaultClientId("ai.openframe.signin");
        props.setDefaultTeamId("TEAM");
        props.setDefaultKeyId("KEY");
        props.setDefaultClientSecret(privateKey);
        return props;
    }

    @Test
    void withTheFlagOffAppleNeedsThePrivateKeyAsToday() {
        assertThat(apple(null).isConfigured()).isFalse();
        assertThat(apple("pem").isConfigured()).isTrue();
        assertThat(apple("pem").getDefaultClientSecret()).isEqualTo("pem");
    }

    @Test
    void withTheFlagOffAKeyVersionAloneDoesNotConfigureApple() {
        AppleSSOProperties props = apple(null);
        props.getKms().setKeyVersion(VERSION);

        assertThat(props.isConfigured()).isFalse();
    }

    @Test
    void withTheFlagOnAppleIsConfiguredWithoutAPrivateKeyWhenTheKeyVersionIsSet() {
        AppleSSOProperties props = apple(null);
        props.getKms().setEnabled(true);
        props.getKms().setKeyVersion(VERSION);

        assertThat(props.isConfigured()).isTrue();
    }

    @Test
    void withTheFlagOnAndNoKeyVersionAppleIsNotConfiguredEvenWithAPrivateKey() {
        AppleSSOProperties props = apple("pem");
        props.getKms().setEnabled(true);
        props.getKms().setKeyVersion(" ");

        assertThat(props.isConfigured()).isFalse();
    }

    @Test
    void withTheFlagOnTheTeamAndKeyIdAreStillRequired() {
        AppleSSOProperties props = apple(null);
        props.getKms().setEnabled(true);
        props.getKms().setKeyVersion(VERSION);
        props.setDefaultKeyId(null);

        assertThat(props.isConfigured()).isFalse();
    }

    @Test
    void withTheFlagOnThePrivateKeyIsNotHandedOut() {
        AppleSSOProperties props = apple("pem");
        props.getKms().setEnabled(true);
        props.getKms().setKeyVersion(VERSION);

        assertThat(props.getDefaultClientSecret()).isNull();
    }
}
