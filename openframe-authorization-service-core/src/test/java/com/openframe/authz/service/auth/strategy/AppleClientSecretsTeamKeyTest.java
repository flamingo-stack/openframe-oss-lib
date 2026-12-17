package com.openframe.authz.service.auth.strategy;

import com.openframe.authz.config.oidc.AppleSSOProperties;
import com.openframe.authz.keys.signing.FakeKmsEcClient;
import com.openframe.authz.keys.signing.KmsEs256Signer;
import com.openframe.authz.service.sso.SSOConfigService;
import com.openframe.data.document.sso.SSOConfig;
import org.junit.jupiter.api.Test;

import java.time.Clock;

import static com.openframe.authz.keys.signing.FakeKmsEcClient.VERSION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** CU-17tkuw6g459 PIT follow-up: a KMS-signed secret still needs the team and key id; KMS is not asked without them. */
class AppleClientSecretsTeamKeyTest {

    @Test
    void withTheFlagOnABlankTeamIdIsRefusedBeforeKmsSigns() {
        FakeKmsEcClient kms = new FakeKmsEcClient();
        AppleSSOProperties props = new AppleSSOProperties();
        props.getKms().setEnabled(true);
        props.getKms().setKeyVersion(VERSION);
        AppleClientSecrets secrets = new AppleClientSecrets(props, mock(SSOConfigService.class),
                new AppleClientSecretFactory(), new KmsEs256Signer(kms, VERSION), Clock.systemUTC());
        SSOConfig cfg = new SSOConfig();
        cfg.setClientId("ai.openframe.signin");
        cfg.setTeamId(" ");
        cfg.setKeyId("KEY");

        assertThatThrownBy(() -> secrets.clientSecret(cfg, "ai.openframe.signin"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(kms.signCalls).hasValue(0);
    }
}
