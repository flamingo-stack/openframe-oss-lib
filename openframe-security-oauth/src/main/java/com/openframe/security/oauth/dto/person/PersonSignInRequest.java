package com.openframe.security.oauth.dto.person;

import jakarta.validation.constraints.AssertTrue;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import static org.springframework.util.StringUtils.hasText;

@Getter
@Setter
@NoArgsConstructor
public class PersonSignInRequest {

    private String address;
    private String password;
    private String attemptId;
    private String code;

    @AssertTrue
    public boolean isPasswordStepOrCodeStep() {
        return (isPasswordStep() && hasNoCodePart()) || (isCodeStep() && hasNoPasswordPart());
    }

    public boolean isCodeStep() {
        return hasText(attemptId) && hasText(code);
    }

    private boolean isPasswordStep() {
        return hasText(address) && hasText(password);
    }

    private boolean hasNoCodePart() {
        return !hasText(attemptId) && !hasText(code);
    }

    private boolean hasNoPasswordPart() {
        return !hasText(address) && !hasText(password);
    }
}
