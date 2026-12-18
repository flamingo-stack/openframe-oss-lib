package com.openframe.api.service.installer;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Data
@Component
@ConfigurationProperties(prefix = "openframe.installer.link")
public class InstallerLinkProperties {

    private int perIpLimit = 30;
    private Duration window = Duration.ofMinutes(1);
    private int emailDailyLimit = 50;
    private String emailTemplateId;
}
