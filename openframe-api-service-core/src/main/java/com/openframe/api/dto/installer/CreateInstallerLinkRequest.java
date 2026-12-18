package com.openframe.api.dto.installer;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CreateInstallerLinkRequest {

    @NotBlank
    private String organizationId;

    @Email
    @Size(max = 254)
    private String email;
}
