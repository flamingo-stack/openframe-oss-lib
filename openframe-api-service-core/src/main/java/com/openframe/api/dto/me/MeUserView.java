package com.openframe.api.dto.me;

import java.util.List;

/**
 * The caller from the token, as {@code /me} has always returned it.
 *
 * @param id          the user id
 * @param email       the email
 * @param displayName the name to show
 * @param roles       the token's legacy roles
 * @param tenantId    the tenant
 * @param isSuperUser whether the caller is in the super tenant
 */
public record MeUserView(String id, String email, String displayName, List<String> roles, String tenantId,
                         boolean isSuperUser) {
}
