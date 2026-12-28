package com.openframe.data.service.mdm;

import com.openframe.data.document.device.Machine;
import com.openframe.data.document.mdm.MdmDeviceEventEntry;
import com.openframe.data.document.mdm.MdmDeviceEventType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class MdmDeviceEventRecorder {

    private static final String ID_FIELD = "_id";
    private static final String TENANT_ID_FIELD = "tenantId";

    private final MongoTemplate mongoTemplate;

    public void recordView(Machine machine, MdmDeviceEventType viewed, String viewedBy, Instant viewedAt) {
        String eventId = UUID.randomUUID().toString();
        MdmDeviceEventEntry view = MdmDeviceEventEntry.builder()
                .id(eventId)
                .tenantId(machine.getTenantId())
                .machineId(machine.getMachineId())
                .type(viewed)
                .at(viewedAt)
                .byUserId(viewedBy)
                .build();
        record(view);
    }

    public void record(MdmDeviceEventEntry event) {
        try {
            mongoTemplate.insert(event);
        } catch (DuplicateKeyException alreadyRecorded) {
            log.debug("{} {} of machineId={} is already recorded", event.getType(), event.getId(),
                    event.getMachineId());
        } catch (DataAccessException failure) {
            log.warn("Failed to record {} {} of machineId={} tenantId={}", event.getType(), event.getId(),
                    event.getMachineId(), event.getTenantId(), failure);
        }
    }

    public void forget(String tenantId, String eventId) {
        Query event = Query.query(Criteria.where(ID_FIELD).is(eventId).and(TENANT_ID_FIELD).is(tenantId));
        try {
            mongoTemplate.remove(event, MdmDeviceEventEntry.class);
        } catch (DataAccessException failure) {
            log.warn("Failed to forget event {} tenantId={}", eventId, tenantId, failure);
        }
    }
}
