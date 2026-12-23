package com.openframe.security.oauth.service.person;

import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;

import java.util.Map;

@Getter
@Builder
@EqualsAndHashCode
public class PersonAuthTenant {

    private final String tenantId;
    private final String gatewayAuthority;
    private final Map<String, String> gatewayHeaders;
}
