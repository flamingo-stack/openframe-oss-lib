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
@Document(collection = "roles")
@CompoundIndex(name = "tenant_name", def = "{'tenantId': 1, 'name': 1}", unique = true)
public class Role implements TenantScoped {

    @Id
    private String id;

    private String tenantId;

    /** Shown in the editor; unique within the tenant. */
    private String name;

    private String description;

    /** The built-in role this one was created from or overrides ({@code TECHNICIAN}, {@code READ_ONLY}); null for one built from nothing. */
    private String template;

    /** Area name to level name ({@code DEVICES -> MANAGE}); an area not listed is None. */
    @Builder.Default
    private Map<String, String> levels = new LinkedHashMap<>();

    @Version
    private Long version;

    @CreatedDate
    private Instant createdAt;

    @LastModifiedDate
    private Instant updatedAt;
}
