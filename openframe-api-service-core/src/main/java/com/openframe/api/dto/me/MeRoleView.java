package com.openframe.api.dto.me;

/**
 * The caller's role on {@code /me}.
 *
 * @param id      a built-in id or a custom role's id
 * @param name    the name shown
 * @param builtIn one of the four roles every tenant has
 */
public record MeRoleView(String id, String name, boolean builtIn) {
}
