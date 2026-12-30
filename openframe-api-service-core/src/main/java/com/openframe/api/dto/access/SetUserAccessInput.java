package com.openframe.api.dto.access;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** GraphQL input of {@code setUserAccess}. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SetUserAccessInput {

    /** The person's global id. */
    @NotBlank
    private String userId;

    /** A built-in role id or a custom role's id. */
    @NotBlank
    private String roleId;

    /** The customers; null is every customer. */
    private CustomersInput customers;
}
