package com.openframe.security.oauth.service.person;

import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class PersonCodeStep {

    private final String attemptId;
    private final String code;
}
