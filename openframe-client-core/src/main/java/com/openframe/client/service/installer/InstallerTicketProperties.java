package com.openframe.client.service.installer;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Data
@Component
@ConfigurationProperties(prefix = "openframe.installer.ticket")
public class InstallerTicketProperties {

    private String minInstallerVersion;
    private int perIpLimit = 30;
    private int perCodeLimit = 30;
    private Duration window = Duration.ofMinutes(1);
}
