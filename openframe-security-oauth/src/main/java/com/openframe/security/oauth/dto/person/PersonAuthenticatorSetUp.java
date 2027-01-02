package com.openframe.security.oauth.dto.person;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;

@Getter
@AllArgsConstructor
@EqualsAndHashCode
@JsonInclude(JsonInclude.Include.NON_NULL)
public class PersonAuthenticatorSetUp {

    private final String attemptId;
    private final String secret;
    private final String otpauthUri;
}
