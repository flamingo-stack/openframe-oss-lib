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
class PersonRecoveryCodesAnswer {

    @JsonProperty(RECOVERY_CODES)
    private List<String> recoveryCodes;
}
