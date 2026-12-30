package com.openframe.data.document.rmm.osupdate;

import com.openframe.data.document.TenantScoped;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/**
 * The OS update settings of a tenant: one document per tenant at most. A tenant that saved none has no document
 * and gets the defaults of the fields.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "os_update_settings")
@CompoundIndex(name = "tenant_unique", def = "{'tenantId': 1}", unique = true)
public class OsUpdateSettings implements TenantScoped {

    @Id
    private String id;

    @Version
    private Long version;

    private String tenantId;

    // OS Auto-Update: "Add new devices automatically". Read at the first OS report of a device.
    @Builder.Default
    private boolean addNewDevicesAutomatically = true;

    // The incident settings new policies start with: those "Turn On for All" makes. Null = no incident.
    private OsUpdateIncidentSettings incidentDefaults;

    private Instant createdAt;

    private Instant updatedAt;
}
