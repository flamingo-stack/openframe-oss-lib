package com.openframe.api.dto.installer;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class RevokeInstallerFilesRequest {

    @NotBlank
    private String organizationId;
}
