package com.openframe.api.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SSODomainVerifyRequest {

    @NotBlank(message = "Domain cannot be empty")
    private String domain;
}
