package com.openframe.api.dto.access;

import com.openframe.data.document.access.AccessPreset;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** GraphQL input of {@code setDefaultAccess}. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SetDefaultAccessInput {

    /** The preset new people get. */
    @NotNull
    private AccessPreset preset;
}
