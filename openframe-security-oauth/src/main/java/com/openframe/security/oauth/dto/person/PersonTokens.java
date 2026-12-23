package com.openframe.security.oauth.dto.person;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;

@Getter
@AllArgsConstructor
@EqualsAndHashCode
public class PersonTokens {

    private final String personToken;
    private final String refreshToken;
    private final Integer expiresIn;
}
