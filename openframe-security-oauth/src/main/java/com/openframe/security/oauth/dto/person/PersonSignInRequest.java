package com.openframe.security.oauth.dto.person;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
public class PersonSignInRequest {

    @NotBlank
    private String address;

    @NotBlank
    private String password;
}
