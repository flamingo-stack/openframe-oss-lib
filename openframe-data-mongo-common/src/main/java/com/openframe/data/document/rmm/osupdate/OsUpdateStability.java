package com.openframe.data.document.rmm.osupdate;

import com.openframe.data.document.CustomerScoped;
import com.openframe.data.document.TenantScoped;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

// How stable one device was after one install of one OS update: its failures after the install against its usual level.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@CustomerScoped
@Document(collection = "os_update_stabilities")
@CompoundIndex(
        name = "tenant_machine_identifier_installed",
        def = "{'tenantId': 1, 'machineId': 1, 'identifier': 1, 'installedAt': 1}",
        unique = true)
@CompoundIndex(name = "tenant_identifier_installed", def = "{'tenantId': 1, 'identifier': 1, 'installedAt': -1}")
@CompoundIndex(name = "tenant_os_version_installed", def = "{'tenantId': 1, 'osVersion': 1, 'installedAt': -1}")
public class OsUpdateStability implements TenantScoped {

    // Kept this long after its window closes, then removed by the TTL index on closesAt.
    public static final Duration RETENTION = Duration.ofDays(180);

    @Id
    private String id;

    @Version
    private Long version;

    private String tenantId;

    private String machineId;

    private String organizationId;

    // Of the device at the install.
    private String osVersion;

    private String identifier;

    private String title;

    // The other updates installed in the same go: Windows applied them with the same restart.
    private List<String> installedTogether;

    private Instant installedAt;

    // The restart that applied the update, set once. Null = no restart yet, or the device cannot tell.
    private Instant bootedAt;

    // The update is rated until then: afterInstallDays after the install, or the next install when that comes first.
    private Instant closesAt;

    private OsStabilityBaseline baseline;

    private OsStabilityFailures afterInstall;

    // Hours and days after the window opened in which the device sent a report: the time it was on.
    private int onlineHours;

    private int onlineDays;

    private Instant lastReportAt;

    private Double windowsIndexBefore;

    private Double windowsIndexAfter;

    // 1 to 10. Null = COLLECTING or NOT_RATED.
    private Double score;

    private OsUpdateStabilityStatus status;

    private List<OsUpdateStabilityReason> reasons;

    // When the owners were told the device runs worse after the update. Null = not told.
    private Instant unstableNotifiedAt;
}
