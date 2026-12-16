package com.openframe.client.dto.installer;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InstallerTicketRequest {

    @NotBlank
    @Size(max = 64)
    @ToString.Exclude
    private String code;

    @NotBlank
    @Size(max = 64)
    private String installerVersion;

    @NotBlank
    @Pattern(regexp = "windows|macos")
    private String platform;
}
