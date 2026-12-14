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
import java.util.List;

// How stable one device was after one install of OS updates: its failures after the install against its usual level.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "os_update_stabilities")
@CompoundIndex(
        name = "tenant_machine_installed",
        def = "{'tenantId': 1, 'machineId': 1, 'installedAt': 1}",
        unique = true)
@CompoundIndex(name = "tenant_identifiers", def = "{'tenantId': 1, 'identifiers': 1}")
@CompoundIndex(name = "tenant_os_version", def = "{'tenantId': 1, 'osVersion': 1}")
public class OsUpdateStability implements TenantScoped {

    @Id
    private String id;

    @Version
    private Long version;

    private String tenantId;

    private String machineId;

    private String organizationId;

    // Of the device at the install.
    private String osVersion;

    // The updates installed together: Windows applies them with one restart, so they are rated together.
    private List<String> identifiers;

    private List<String> titles;

    // The first update of the install.
    private Instant installedAt;

    // The install is rated until then: afterInstallDays after it, or the next install when that comes first.
    private Instant closesAt;

    private OsStabilityBaseline baseline;

    private OsStabilityFailures afterInstall;

    // Hours and days after the install in which the device sent a report: the time it was on.
    private int onlineHours;

    private int onlineDays;

    private Instant lastReportAt;

    private Double windowsIndexBefore;

    private Double windowsIndexAfter;

    // 1 to 10. Null = COLLECTING or NOT_RATED.
    private Double score;

    private OsUpdateStabilityStatus status;

    private List<OsUpdateStabilityReason> reasons;
}
