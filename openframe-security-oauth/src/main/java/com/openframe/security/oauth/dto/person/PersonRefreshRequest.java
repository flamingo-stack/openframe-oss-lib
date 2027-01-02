package com.openframe.security.oauth.dto.person;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
public class PersonRefreshRequest {

    @NotBlank
    private String refreshToken;
}
