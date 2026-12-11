package com.openframe.client.dto.installer;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record InstallerTicketRequest(@NotBlank @Size(max = 64) String code,
                                     @NotBlank @Size(max = 64) String installerVersion,
                                     @NotBlank @Pattern(regexp = "windows|macos") String platform) {
}
