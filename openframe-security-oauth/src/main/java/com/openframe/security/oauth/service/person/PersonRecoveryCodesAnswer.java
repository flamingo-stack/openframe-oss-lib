package com.openframe.security.oauth.service.person;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;

@Getter
@Setter
@NoArgsConstructor
class PersonRecoveryCodesAnswer {

    @JsonProperty("recovery_codes")
    private List<String> recoveryCodes;
}
