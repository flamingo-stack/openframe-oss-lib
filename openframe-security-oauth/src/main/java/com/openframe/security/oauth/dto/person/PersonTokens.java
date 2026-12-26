package com.openframe.security.oauth.dto.person;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;

import java.util.List;

@Getter
@AllArgsConstructor
@EqualsAndHashCode
public class PersonTokens {

    private final String personToken;
    private final String refreshToken;
    private final Integer expiresIn;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private final List<String> recoveryCodes;

    public PersonTokens(String personToken, String refreshToken, Integer expiresIn) {
        this(personToken, refreshToken, expiresIn, null);
    }
}
