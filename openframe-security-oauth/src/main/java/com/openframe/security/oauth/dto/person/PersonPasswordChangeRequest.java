package com.openframe.security.oauth.dto.person;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
public class PersonPasswordChangeRequest {

    private String currentPassword;
    private String newPassword;
}
