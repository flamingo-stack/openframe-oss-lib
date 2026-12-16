package com.openframe.authz.keys.signing;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(SigningProperties.class)
public class SigningConfiguration {

    // Present with the switch on, and with only the template set so that, after a rollback, a pod can still sign with
    // a KMS key another pod (switch still on) just activated. A service without a valid template does not start.
    @Bean
    @ConditionalOnExpression("${security.signing.kms.enabled:false} or '${security.signing.kms-key-template:}' != ''")
    public KmsSigningClient kmsSigningClient(SigningProperties properties) {
        SigningKeyTemplate.requireValid(properties.getKmsKeyTemplate());
        return GcpKmsSigningClient.withDefaultCredentials(properties.getKms().getTimeout());
    }
}
