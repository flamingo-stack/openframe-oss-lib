package com.openframe.api.dto.access;

import com.openframe.security.access.AccessLevels;
import lombok.Builder;

/**
 * An edit of a custom role, or of Technician or Read-only; a null field is kept.
 *
 * @param id          the role
 * @param version     the version the editor loaded; null for a built-in never edited
 * @param name        a custom role's new name
 * @param description a custom role's new description
 * @param levels      the new level per area
 */
@Builder
public record UpdateRoleCommand(String id, Long version, String name, String description, AccessLevels levels) {
}
