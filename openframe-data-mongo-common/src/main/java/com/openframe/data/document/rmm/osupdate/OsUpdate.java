package com.openframe.data.document.rmm.osupdate;

import com.openframe.data.document.TenantScoped;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Transient;
import org.springframework.data.annotation.Version;
import org.springframework.data.domain.Persistable;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "os_updates")
@CompoundIndex(
        name = "tenant_platform_identifier",
        def = "{'tenantId': 1, 'platform': 1, 'identifier': 1}",
        unique = true)
@CompoundIndex(
        name = "tenant_first_seen",
        def = "{'tenantId': 1, 'firstSeenAt': -1, '_id': -1}")
@CompoundIndex(
        name = "tenant_published",
        def = "{'tenantId': 1, 'publishedAt': -1, '_id': -1}")
@CompoundIndex(
        name = "tenant_id",
        def = "{'tenantId': 1, '_id': 1}")
public class OsUpdate implements TenantScoped, Persistable<String> {

    @Id
    private String id;

    // WARNING: entries stored before the version existed have none; isNew() keeps them from being inserted again
    @Version
    private Long version;

    private String tenantId;

    private OsPlatform platform;

    // Opaque: stored and joined on exactly as the agent sent it.
    private String identifier;

    private String displayName;

    private String displayVersion;

    private List<String> kbArticleIds;

    private OsUpdateSeverity severity;

    private List<String> categories;
    // Category names follow the language of the device, the ids do not.
    private List<String> categoryIds;
    private OsUpdateType updateType;
    private OsUpdateClassification classification;

    private List<String> cveIds;

    private Instant publishedAt;

    private Long sizeBytes;

    private OsUpdateRebootBehavior rebootBehavior;

    private Boolean browseOnly;

    // Null on an update stored before the backend read it.
    private Boolean canRequestUserInput;

    // As the device's last report has it. Null on an update stored before the backend read it.
    private Boolean eulaAccepted;

    private Instant firstSeenAt;

    // A CVE of the update is known to be exploited: by the vendor's bulletin or the CISA KEV catalog.
    private Boolean exploited;

    // The highest CVSS base score of its CVEs for the products it fixes, from the vendor's bulletin.
    private Double cvssScore;

    // Null = never checked against the vendor's bulletin. Set also when the bulletin has no data for the update.
    private Instant enrichedAt;

    // Null = not skipped. A skipped update is left out of every install command.
    private Instant skippedAt;

    // User.id of the technician who skipped the update. Null = not skipped.
    private String skippedBy;

    @Override
    @Transient
    public boolean isNew() {
        return id == null;
    }
}
