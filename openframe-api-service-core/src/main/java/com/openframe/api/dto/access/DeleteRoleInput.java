package com.openframe.api.dto.access;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** GraphQL input of {@code deleteRole}. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DeleteRoleInput {

    /** The custom role. */
    @NotBlank
    private String id;
}
