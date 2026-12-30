package com.openframe.fixture.access;

import com.openframe.security.authentication.AuthPrincipal;

import java.util.List;

/**
 * A fixture outside the security packages that reads a principal's roles, for the architecture rule test.
 */
public class PrincipalRolesReader {

    /** Reads the roles the way no service may. */
    public List<String> rolesOf(AuthPrincipal principal) {
        return principal.getRoles();
    }
}
