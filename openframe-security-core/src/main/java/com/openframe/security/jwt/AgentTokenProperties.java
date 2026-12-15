package com.openframe.security.jwt;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "openframe.security.agent-token")
public class AgentTokenProperties {

    private SharedKeyUse sharedKey = SharedKeyUse.SIGN;
    private Keys keys = new Keys();
    private SigningKey signingKey = new SigningKey();

    @Getter
    @Setter
    public static class Keys {

        private Duration cacheTtl;
        private Duration unknownKeyReloadAfter;
        private long cacheMaxSize;
        private Duration readTimeout;
    }

    @Getter
    @Setter
    public static class SigningKey {

        private Duration cacheTtl;
    }
}
