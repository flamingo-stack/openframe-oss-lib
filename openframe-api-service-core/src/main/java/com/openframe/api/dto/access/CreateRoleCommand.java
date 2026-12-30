package com.openframe.api.dto.access;

import com.openframe.security.access.AccessLevels;
import lombok.Builder;

/**
 * A new custom role.
 *
 * @param name        unique in the tenant, ignoring case; never a built-in role's name
 * @param description optional
 * @param template    the built-in role it was copied from, or null
 * @param levels      the level per area; null takes the template's
 */
@Builder
public record CreateRoleCommand(String name, String description, String template, AccessLevels levels) {
}
