package com.openframe.client.service;

import com.openframe.client.service.auth.AgentAudit;
import com.openframe.core.agentkey.AgentKeyResponse;
import com.openframe.core.agentkey.AgentLogKeyService;
import com.openframe.data.service.machine.MachineWriter;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Service;

import static com.openframe.data.service.machine.MachineFields.FETCHED_LOG_KEY_CREATED_AT;
import static com.openframe.data.service.machine.MachineUpdate.machineUpdate;

@Service
@RequiredArgsConstructor
public class AgentLogKeyFetchService {

    private final AgentLogKeyService logKeyService;
    private final MachineWriter machineWriter;
    private final AgentAudit agentAudit;

    public AgentKeyResponse fetch() {
        return agentAudit.viewLogKey(logKeyService::current, this::markFetched);
    }

    private boolean markFetched(String machineId, AgentKeyResponse key) {
        Criteria anotherKey = Criteria.where(FETCHED_LOG_KEY_CREATED_AT.path()).ne(key.createdAt());
        return machineWriter.update(machineId, anotherKey,
                machineUpdate().set(FETCHED_LOG_KEY_CREATED_AT, key.createdAt())).isPresent();
    }
}
