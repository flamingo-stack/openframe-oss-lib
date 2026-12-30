package com.openframe.data.document.rmm.software;

import com.openframe.data.document.TenantScoped;
import com.openframe.data.document.packagesearch.BrewPackageType;
import com.openframe.data.document.packagesearch.PackageManagerType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.List;

/**
 * One order to install, update or adopt a package on some devices, as sent to them.
 * <p>
 * Customer scope (design doc #55): a request carries no customer. It is written only after every device it names was
 * read through the customer filter ({@code DeviceService.verifyDispatchable}) or by system work (schedules, bundles
 * sent when a device comes online, auto-update), and read only for the devices of a page already read through the
 * filter ({@code SoftwareAdoptionService}) or by the client service.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "package_update_request")
@CompoundIndex(name = "tenant_requestId", def = "{'tenantId': 1, 'requestId': 1}", unique = true)
@CompoundIndex(name = "tenant_status", def = "{'tenantId': 1, 'status': 1}")
public class PackageUpdateRequest implements TenantScoped {

    @Id
    private String id;

    private String tenantId;

    private String requestId;

    private String executionId;

    private SoftwareAction action;
    private PackageUpdateSource source;

    private PackageManagerType packageManager;
    private String packageName;
    private BrewPackageType brewPackageType;

    private String softwareId;

    private PackageUpdateMode mode;

    private Integer forceCountdownSeconds;

    private Long deadlineSeconds;

    private SoftwareActionStatus status;

    private List<String> machineIds;
    private int totalMachineCount;

    private int attempts;

    private String initiatedBy;
    private String parentEventId;
    private String rootEventId;

    private Instant createdAt;
    private Instant updatedAt;
}
