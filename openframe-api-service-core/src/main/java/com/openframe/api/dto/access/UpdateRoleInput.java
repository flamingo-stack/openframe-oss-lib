package com.openframe.api.dto.access;

import com.openframe.core.exception.ValidationException;
import com.openframe.security.access.AccessLevels;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** GraphQL input of {@code updateRole}; a null field is kept. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UpdateRoleInput {

    /** The role. */
    @NotBlank
    private String id;

    /** The version the editor loaded; null for a built-in never edited. */
    private Long version;

    /** A custom role's new name. */
    @Size(max = 60)
    private String name;

    /** A custom role's new description. */
    @Size(max = 500)
    private String description;

    /** The new level per area; an area left out is None. Null keeps the levels. */
    @Valid
    private List<AreaLevelInput> levels;

    /**
     * The levels for the grant rules, which run before the resolver: null when the input keeps them, and a
     * malformed list reads as no levels, so the check never fails on it and the resolver refuses it.
     */
    public AccessLevels levelsToCheck() {
        try {
            return toLevels();
        } catch (ValidationException malformed) {
            return AccessLevels.none();
        }
    }

    /** The levels the input names; null when it keeps them. */
    public AccessLevels toLevels() {
        return levels == null ? null : AreaLevelInput.toLevels(levels);
    }
}
