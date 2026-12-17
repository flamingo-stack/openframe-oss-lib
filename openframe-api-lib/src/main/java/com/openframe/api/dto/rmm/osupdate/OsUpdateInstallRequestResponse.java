package com.openframe.api.dto.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdateInstallRequestResponse {

    private String id;

    // The devices an install command was sent to.
    private int deviceCount;

    private Instant createdAt;
}
