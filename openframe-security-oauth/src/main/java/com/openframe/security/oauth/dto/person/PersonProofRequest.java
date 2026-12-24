package com.openframe.security.oauth.dto.person;

import jakarta.validation.constraints.AssertTrue;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import static org.springframework.util.StringUtils.hasText;

@Getter
@Setter
@NoArgsConstructor
public class PersonProofRequest {

    private String currentPassword;
    private String code;

    @AssertTrue
    public boolean isExactlyOneProof() {
        return hasText(currentPassword) != hasText(code);
    }
}
