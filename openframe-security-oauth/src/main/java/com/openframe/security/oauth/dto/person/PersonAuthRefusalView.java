package com.openframe.security.oauth.dto.person;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class PersonAuthRefusalView {

    private final String code;
    private final String until;
    private final String attemptId;

    public static PersonAuthRefusalView of(String code) {
        return new PersonAuthRefusalView(code, null, null);
    }
}
