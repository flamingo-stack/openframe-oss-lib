package com.openframe.security.oauth.service.person;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
class PersonSetUpAnswer {

    @JsonProperty("attempt_id")
    private String attemptId;
    private String secret;
    @JsonProperty("otpauth_uri")
    private String otpauthUri;
}
