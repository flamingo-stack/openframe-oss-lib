package com.openframe.api.service.installer;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Data
@Component
@ConfigurationProperties(prefix = "openframe.installer.file")
public class InstallerFileProperties {

    private String urlTemplate;
    private Duration cacheTtl = Duration.ofMinutes(5);
}
