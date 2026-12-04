package com.openframe.api.dto.mdm;

import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UpdateWindowsDiskEncryptionInput {
    @NotNull
    private List<String> organizationIds;
}
