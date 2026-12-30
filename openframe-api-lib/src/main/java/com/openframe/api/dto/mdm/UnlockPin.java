package com.openframe.api.dto.mdm;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UnlockPin {
    private String machineId;
    @ToString.Exclude
    private String pin;
}
