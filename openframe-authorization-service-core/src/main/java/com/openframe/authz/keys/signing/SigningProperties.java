package com.openframe.authz.keys.signing;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@Getter
@Setter
@ConfigurationProperties(prefix = "security.signing")
public class SigningProperties {

    private String kmsKeyTemplate;
    /** How long a new key is published in JWKS before it signs: longer than the gateways' JWKS refresh. */
    private Duration publishLead = Duration.ofMinutes(2);
    /** How long a key retired by rotation stays published: access token lifetime plus skew. */
    private Duration retiredKeyGrace = Duration.ofMinutes(20);
    private Duration rotationPeriod = Duration.ofDays(90);
    private Kms kms = new Kms();

    @Getter
    @Setter
    public static class Kms {
        private boolean enabled;
        private Duration timeout = Duration.ofSeconds(3);
    }
}
