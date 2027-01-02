package com.openframe.security.oauth.service.person;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import static com.openframe.core.constants.PersonGrantNames.ATTEMPT_ID;

@Getter
@Setter
@NoArgsConstructor
class PersonSetUpAnswer {

    @JsonProperty(ATTEMPT_ID)
    private String attemptId;
    private String secret;
    @JsonProperty("otpauth_uri")
    private String otpauthUri;
}
