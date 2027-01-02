package com.openframe.security.oauth.dto.person;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;

import java.util.List;

@Getter
@AllArgsConstructor
@EqualsAndHashCode
public class PersonRecoveryCodes {

    private final List<String> recoveryCodes;
}
