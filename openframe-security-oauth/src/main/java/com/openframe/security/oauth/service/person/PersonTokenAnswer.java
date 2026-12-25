package com.openframe.security.oauth.service.person;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;

import static com.openframe.core.constants.PersonGrantNames.RECOVERY_CODES;

@Getter
@Setter
@NoArgsConstructor
class PersonTokenAnswer {

    @JsonProperty("access_token")
    private String accessToken;
    @JsonProperty("refresh_token")
    private String refreshToken;
    @JsonProperty("expires_in")
    private Integer expiresIn;
    @JsonProperty(RECOVERY_CODES)
    private List<String> recoveryCodes;
}
