package com.openframe.authz.service.sso.apple;

import com.openframe.authz.config.oidc.AppleSSOProperties;
import com.openframe.authz.keys.signing.KmsEcClient;
import com.openframe.authz.keys.signing.KmsEs256Signer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;

/**
 * CU-17tkuw6g459: the default Apple app's client secret signed by a Cloud KMS key. The signer is its own bean, never a
 * {@code KmsSigningClient}, so tenant token signing does not change with this flag. A missing or broken key never stops
 * the service: only Sign in with Apple fails, with an ERROR naming the cause.
 */
@Slf4j
@Configuration
public class AppleKmsConfiguration {

    private static final String KEY_VERSION_PROPERTY = "openframe.sso.apple.kms.key-version";

    @Bean
    @ConditionalOnExpression("${openframe.sso.apple.kms.enabled:false} and '${openframe.sso.apple.kms.key-version:}'.trim() != ''")
    public KmsEs256Signer appleKmsSigner(AppleSSOProperties props) {
        return new KmsEs256Signer(KmsEcClient.gcp(props.getKms().getTimeout()), props.getKms().getKeyVersion().trim());
    }

    @Bean
    @ConditionalOnProperty(value = "openframe.sso.apple.kms.enabled", havingValue = "true")
    public SmartInitializingSingleton appleKmsSettingsCheck(AppleSSOProperties props) {
        return () -> {
            if (props.getKms().getKeyVersion() == null || props.getKms().getKeyVersion().isBlank()) {
                log.error("Apple client secret signing in Cloud KMS is on but {} is not set: Sign in with Apple is off",
                        KEY_VERSION_PROPERTY);
            }
            if (props.hasPrivateKeyConfigured()) {
                log.warn("Apple client secret signing in Cloud KMS is on: openframe.sso.apple.default-client-secret "
                        + "(APPLE_PRIVATE_KEY) is ignored and should be removed");
            }
        };
    }

    // Checks the key in the background once the service is ready; never delays or stops the startup
    @EventListener(ApplicationReadyEvent.class)
    public void checkKeyInBackground(ApplicationReadyEvent event) {
        event.getApplicationContext().getBeanProvider(KmsEs256Signer.class)
                .ifAvailable(signer -> Thread.ofVirtual().name("apple-kms-check").start(new AppleKmsStartupCheck(signer)::run));
    }
}
