package com.openframe.security.oauth.service.person;

import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class PersonPasswordChange {

    private final String personToken;
    private final String currentPassword;
    private final String code;
    private final String newPassword;
}
