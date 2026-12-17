package com.openframe.api.dto.rmm.osupdate;

import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdateSettingsInput {

    @NotNull
    private Boolean addNewDevicesAutomatically;
}
