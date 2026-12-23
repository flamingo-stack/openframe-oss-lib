package com.openframe.data.document.rmm.software;

import com.openframe.data.document.CustomerScoped;
import com.openframe.data.document.TenantScoped;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.List;

/**
 * A software action being put together: the devices and packages a person picks before running it now or on a
 * schedule. It carries the customers of its devices (decision 11), so a person limited to some customers only sees
 * and runs bundles wholly inside them; a draft with no device yet is stored as the creator's customers (decision 5).
 */
@CustomerScoped(field = "organizationIds", many = true, fillEmptyWithScope = true)
@Document(collection = "software_bundles")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SoftwareBundle implements TenantScoped {

    @Id
    private String id;

    private String tenantId;
    private SoftwareAction action;
    private SoftwareBundleMode mode;
    private SoftwareBundleStatus status;
    private List<String> machineIds;

    /** The distinct customers of {@link #machineIds}; empty when no device has one. */
    private List<String> organizationIds;
    private List<SoftwareBundlePackage> packages;
    private PackageUpdateSettings updateSettings;
    private SoftwareAutoUpdate autoUpdate;
    private Instant startAt;
    private String scheduleId;
    private List<String> executionIds;

    private String createdBy;
    private String parentEventId;
    private String rootEventId;
    private Instant createdAt;
    private Instant updatedAt;
    private Instant completedAt;
    private Instant expireAt;
}
