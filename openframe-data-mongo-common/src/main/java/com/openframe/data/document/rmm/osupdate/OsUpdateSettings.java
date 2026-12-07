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
 * WARNING: the settings are only stored: nothing adds a device to a policy by itself yet.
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

    // OS Auto-Update: "Add new devices automatically".
    @Builder.Default
    private boolean addNewDevicesAutomatically = true;

    private Instant createdAt;

    private Instant updatedAt;
}
