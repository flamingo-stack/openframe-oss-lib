package com.openframe.api.dto.access;

import java.util.List;

/**
 * Customers as the API shows a scope: all of them (including ones added later), or the listed ones.
 *
 * @param all   every customer; {@code items} is then empty
 * @param items the named customers when {@code all} is false
 */
public record CustomersView(boolean all, List<CustomerRef> items) {

    /** Every customer. */
    public static CustomersView allCustomers() {
        return new CustomersView(true, List.of());
    }
}
