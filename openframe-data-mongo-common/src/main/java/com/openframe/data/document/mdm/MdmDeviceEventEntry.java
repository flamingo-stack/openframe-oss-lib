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
