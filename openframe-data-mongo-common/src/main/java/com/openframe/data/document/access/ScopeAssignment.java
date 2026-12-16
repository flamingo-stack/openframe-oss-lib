package com.openframe.data.document.access;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/**
 * The customers stored on a person, an invitation or an API key: all, or the organization ids listed.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ScopeAssignment {

    /** All customers, or only {@link #organizationIds}. */
    private ScopeType type;

    /** The customers when {@link #type} is {@code ORGANIZATIONS}; empty means none yet. */
    @Builder.Default
    private List<String> organizationIds = new ArrayList<>();

    /** Every customer, including ones added later. */
    public static ScopeAssignment allCustomers() {
        return ScopeAssignment.builder().type(ScopeType.ALL).build();
    }
}
