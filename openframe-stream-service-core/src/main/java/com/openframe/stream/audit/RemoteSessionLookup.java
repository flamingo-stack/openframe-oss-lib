package com.openframe.stream.audit;

import java.time.Instant;
import java.util.Optional;

public interface RemoteSessionLookup {

    Optional<RemoteSessionAuditIds> findByRelayId(String tenantId, String machineId, String relayId);

    Optional<RemoteSessionAuditIds> findByMachineIdAndTime(String tenantId, String machineId, Instant at);
}
