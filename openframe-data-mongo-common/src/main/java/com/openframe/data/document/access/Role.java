package com.openframe.data.document.access;

import com.openframe.data.document.TenantScoped;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A tenant's stored role: a custom role, or Technician or Read-only once the tenant edits them (Owner and Admin
 * live in code and are never stored). Levels are kept as area and level names, so a role saved by a newer lib
 * still loads on an older one; the resolver skips an area it doesn't know.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = Role.COLLECTION)
@CompoundIndex(name = Role.TENANT_NAME_INDEX, def = "{'tenantId': 1, 'name': 1}", unique = true,
        collation = Role.NAME_COLLATION)
@CompoundIndex(name = Role.TENANT_OVERRIDES_INDEX, def = "{'tenantId': 1, 'overrides': 1}", unique = true,
        partialFilter = Role.OVERRIDES_SET)
public class Role implements TenantScoped {

    /** The collection. */
    public static final String COLLECTION = "roles";

    /** Unique role name per tenant, ignoring case. */
    public static final String TENANT_NAME_INDEX = "tenant_name";

    /** At most one edited copy of each built-in role per tenant. */
    public static final String TENANT_OVERRIDES_INDEX = "tenant_overrides";

    /** Compares names ignoring case: "Helpdesk" and "helpdesk" are the same name. */
    public static final String NAME_COLLATION = "{'locale': 'en', 'strength': 2}";

    /** Only documents that override a built-in role; a custom role has no {@code overrides}. */
    public static final String OVERRIDES_SET = "{'overrides': {'$type': 'string'}}";

    /** The document id; a custom role's id is what an access assignment names. */
    @Id
    private String id;

    /** The tenant the role belongs to. */
    private String tenantId;

    /** Shown in the editor; unique within the tenant, ignoring case. */
    private String name;

    /** Shown in the editor. */
    private String description;

    /** The built-in role this one was copied from ({@code TECHNICIAN}, {@code READ_ONLY}); null for one built from nothing. */
    private String template;

    /**
     * The built-in role this document overrides for the tenant ({@code TECHNICIAN} or {@code READ_ONLY}, once
     * edited); null for a custom role. At most one override per built-in per tenant.
     */
    private String overrides;

    /** Area name to level name ({@code DEVICES -> MANAGE}); an area not listed is None. */
    @Builder.Default
    private Map<String, String> levels = new LinkedHashMap<>();

    /** Stops two editors from overwriting each other's changes. */
    @Version
    private Long version;

    /** When the role was first saved. */
    @CreatedDate
    private Instant createdAt;

    /** When the role was last saved. */
    @LastModifiedDate
    private Instant updatedAt;
}
