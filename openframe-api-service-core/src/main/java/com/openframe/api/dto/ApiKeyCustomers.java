package com.openframe.api.dto;

import java.util.List;

/**
 * The customers on an API key: all of them (including ones added later), or the listed organization ids.
 *
 * @param all             every customer
 * @param organizationIds the customers when {@code all} is false; empty is none
 */
public record ApiKeyCustomers(boolean all, List<String> organizationIds) {

    /** Every customer. */
    public static ApiKeyCustomers allCustomers() {
        return new ApiKeyCustomers(true, List.of());
    }
}
