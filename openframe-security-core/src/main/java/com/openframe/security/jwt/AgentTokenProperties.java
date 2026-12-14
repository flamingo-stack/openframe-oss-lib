package com.openframe.security.jwt;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "openframe.security.agent-token")
public class AgentTokenProperties {

    private SharedKeyUse sharedKey = SharedKeyUse.SIGN;
}
