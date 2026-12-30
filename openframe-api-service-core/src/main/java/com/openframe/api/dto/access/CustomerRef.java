package com.openframe.api.dto.access;

/**
 * A customer named in someone's access.
 *
 * @param id   the customer's global id
 * @param name its name
 */
public record CustomerRef(String id, String name) {
}
