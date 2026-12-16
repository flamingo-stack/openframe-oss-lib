package com.openframe.security.jwt;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum SharedKeyUse {

    SIGN(true, true),
    ACCEPT(false, true),
    REFUSE(false, false);

    private final boolean signing;
    private final boolean accepted;
}
