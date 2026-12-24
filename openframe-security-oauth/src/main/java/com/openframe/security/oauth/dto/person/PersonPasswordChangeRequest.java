package com.openframe.security.oauth.dto.person;

import jakarta.validation.constraints.AssertTrue;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import static org.springframework.util.StringUtils.hasText;

@Getter
@Setter
@NoArgsConstructor
public class PersonPasswordChangeRequest {

    private String currentPassword;
    private String code;
    private String newPassword;

    @AssertTrue
    public boolean isAtMostOneProof() {
        return !hasText(currentPassword) || !hasText(code);
    }
}
