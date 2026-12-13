package com.openframe.api.dto.mdm;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RecoveryKey {
    private String machineId;
    @ToString.Exclude
    private String key;
    private String keyProtectorId;
    private String drive;
    private Instant storedAt;
}
