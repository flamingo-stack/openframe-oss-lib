package com.openframe.data.document.access;

import com.openframe.data.document.TenantScoped;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/**
 * A tenant's access settings: one document per tenant. A tenant without one uses {@link AccessPreset#DEFAULT}.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = AccessSettings.COLLECTION)
public class AccessSettings implements TenantScoped {

    /** The collection. */
    public static final String COLLECTION = "access_settings";

    @Id
    private String id;

    /** The tenant; one document each. */
    @Indexed(unique = true)
    private String tenantId;

    /**
     * The {@link AccessPreset} name new people get. Kept as a name, so a preset added by a newer lib does not
     * break an older reader: {@link AccessPreset#parse} falls back to the default.
     */
    private String defaultPreset;

    /** Who last changed the settings. */
    private String updatedBy;

    /** When the settings last changed. */
    @LastModifiedDate
    private Instant updatedAt;

    /** Stops two Admins from overwriting each other's change. */
    @Version
    private Long version;

    /** The preset new people get. */
    public AccessPreset preset() {
        return AccessPreset.parse(defaultPreset);
    }
}
