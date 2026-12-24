package com.openframe.security.oauth.service.person;

import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class PersonProof {

    private final String personToken;
    private final String currentPassword;
    private final String code;
}
