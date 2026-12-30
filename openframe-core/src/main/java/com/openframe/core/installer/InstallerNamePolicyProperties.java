package com.openframe.core.installer;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "openframe.installer.name-policy")
public class InstallerNamePolicyProperties {

    private List<String> brands = new ArrayList<>();
    private Set<String> allowedTenantIds = new LinkedHashSet<>();
}
