package com.openframe.client.dto.agent;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ClientSecretReplaceRequest {

    @NotNull
    @Size(min = 32, max = 72)
    @Pattern(regexp = "[A-Za-z0-9_-]*", message = "must contain only letters, digits, '-' and '_'")
    private String clientSecret;
}
