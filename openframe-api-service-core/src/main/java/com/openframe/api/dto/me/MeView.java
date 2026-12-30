package com.openframe.api.dto.me;

import com.fasterxml.jackson.annotation.JsonUnwrapped;

/**
 * {@code GET /me}: {@code authenticated} and {@code user} exactly as before RBAC (the frontend and the e2e tests
 * read them; {@code MeContractTest} guards them), with the access fields beside them at the top level.
 *
 * @param authenticated always true on a 200
 * @param user          the caller from the token
 * @param access        what the caller may do, unwrapped into this object
 */
public record MeView(boolean authenticated, MeUserView user, @JsonUnwrapped MeAccessView access) {
}
