package com.openframe.data.document.mdm;

import com.openframe.data.document.TenantScoped;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/**
 * One MDM event on a device: a lock, wipe or recovery-key view asked for, sent or answered.
 * <p>
 * Customer scope (design doc #55): an entry carries no customer; it is reached through its device. The device's
 * history ({@code MdmDeviceEventService.events}, cursor included) first reads the device through the customer filter,
 * and entries are written only after the device was read through it (lock, wipe, recovery key) or by system work.
 */
@Document(collection = "mdm_device_events")
@CompoundIndex(name = "tenant_machine_at_idx", def = "{'tenantId': 1, 'machineId': 1, 'at': -1, '_id': -1}")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MdmDeviceEventEntry implements TenantScoped {

    @Id
    private String id;

    private String tenantId;

    private String machineId;

    private MdmDeviceEventType type;

    private Instant at;

    private String byUserId;

    private String detail;

    public static String requestStepId(String requestId, MdmDeviceEventType type) {
        return requestId + ":" + type.name();
    }
}
