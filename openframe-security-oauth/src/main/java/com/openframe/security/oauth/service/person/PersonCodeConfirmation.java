package com.openframe.security.oauth.service.person;

import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class PersonCodeConfirmation {

    private final String personToken;
    private final String attemptId;
    private final String code;
}
