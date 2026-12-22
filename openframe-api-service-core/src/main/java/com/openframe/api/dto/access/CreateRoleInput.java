package com.openframe.api.dto.access;

import com.openframe.core.exception.ValidationException;
import com.openframe.security.access.AccessLevels;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** GraphQL input of {@code createRole}. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CreateRoleInput {

    /** Unique in the tenant, ignoring case. */
    @NotBlank
    @Size(max = 60)
    private String name;

    /** Optional. */
    @Size(max = 500)
    private String description;

    /** The built-in role id it was copied from, or null. */
    private String template;

    /** The level per area; an area left out is None. */
    @NotNull
    @Valid
    private List<AreaLevelInput> levels;

    /**
     * The levels for the grant rules, which run before the resolver: a malformed list reads as no levels, so the
     * check never fails on it and the resolver refuses it as a bad request.
     */
    public AccessLevels levelsToCheck() {
        try {
            return toLevels();
        } catch (ValidationException malformed) {
            return AccessLevels.none();
        }
    }

    /** The levels the input names, for the service. */
    public AccessLevels toLevels() {
        return levels == null ? AccessLevels.none() : AreaLevelInput.toLevels(levels);
    }
}
