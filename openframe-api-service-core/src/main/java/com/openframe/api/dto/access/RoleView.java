package com.openframe.api.dto.access;

import com.openframe.security.access.AccessLevels;
import lombok.Builder;

import java.time.Instant;

/**
 * A role as the roles page shows it: a built-in one from code (with the tenant's edits for Technician and
 * Read-only) or a stored custom one.
 *
 * @param id          a built-in id ({@code OWNER}, {@code ADMIN}, {@code TECHNICIAN}, {@code READ_ONLY}) or a custom
 *                    role's document id
 * @param name        the name shown in the editor
 * @param description the description shown in the editor; null when none
 * @param builtIn     one of the four roles every tenant has
 * @param locked      Owner and Admin: their levels never change
 * @param template    the built-in role a custom role was copied from; null for a built-in or one built from nothing
 * @param levels      the level per area
 * @param version     the stored version to send back on an edit; null for a built-in never edited
 * @param updatedAt   when the role was last saved; null for one never stored
 */
@Builder
public record RoleView(String id, String name, String description, boolean builtIn, boolean locked,
                       String template, AccessLevels levels, Long version, Instant updatedAt) {
}
