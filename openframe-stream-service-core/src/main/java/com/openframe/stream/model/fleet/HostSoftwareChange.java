package com.openframe.stream.model.fleet;

import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
@EqualsAndHashCode
public class HostSoftwareChange {

    private final long hostId;
    private final String commit;
}
