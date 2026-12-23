package com.openframe.api.dto.access;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** Customers in an access change: all of them, or the listed ones (global Organization ids). */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CustomersInput {

    /** Every customer, including ones added later. */
    private boolean all;

    /** The customers when {@code all} is false; none means no customers yet. */
    private List<String> ids;
}
