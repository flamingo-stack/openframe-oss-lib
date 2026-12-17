package com.openframe.authz.service.auth.strategy;

import com.openframe.authz.config.oidc.AppleSSOProperties;
import com.openframe.authz.keys.signing.KmsEs256Signer;
import com.openframe.authz.service.sso.SSOConfigService;
import com.openframe.data.document.sso.SSOConfig;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;

/** The Apple client secret for a config and client id: the one entry point of the web, native and revocation flows. */
@Component
public class AppleClientSecrets {

    private final AppleSSOProperties props;
    private final SSOConfigService ssoConfigService;
    private final AppleClientSecretFactory factory;
    private final KmsEs256Signer kms;
    private final Clock clock;

    @Autowired
    public AppleClientSecrets(AppleSSOProperties props, SSOConfigService ssoConfigService,
                              AppleClientSecretFactory factory, ObjectProvider<KmsEs256Signer> kms) {
        this(props, ssoConfigService, factory, kms.getIfAvailable(), Clock.systemUTC());
    }

    AppleClientSecrets(AppleSSOProperties props, SSOConfigService ssoConfigService, AppleClientSecretFactory factory,
                       KmsEs256Signer kms, Clock clock) {
        this.props = props;
        this.ssoConfigService = ssoConfigService;
        this.factory = factory;
        this.kms = kms;
        this.clock = clock;
    }

    public String clientSecret(SSOConfig cfg, String clientId) {
        throw new UnsupportedOperationException("not implemented");
    }
}
