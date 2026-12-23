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

/**
 * Keeps one package updated on one device.
 * <p>
 * Customer scope (design doc #55): a policy carries no customer, and the policies of a Software span every device of
 * the tenant, so they are not keyed by a parent the caller has read. {@code SoftwareAutoUpdateService} narrows every
 * read and change to the devices a limited caller can see; turning auto-update on is reached only through a software
 * bundle whose devices were checked. The client service's updates are system work. Only the ids of the Software with
 * a policy are read tenant-wide, for the software list's auto-update flag.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "package_auto_update_policies")
@CompoundIndex(name = "tenant_machine_package", def = "{'tenantId': 1, 'machineId': 1, 'packageManager': 1, 'packageName': 1}", unique = true)
@CompoundIndex(name = "tenant_package", def = "{'tenantId': 1, 'packageManager': 1, 'packageName': 1}")
@CompoundIndex(name = "tenant_software", def = "{'tenantId': 1, 'softwareId': 1}")
public class PackageAutoUpdatePolicy implements TenantScoped {

    @Id
    private String id;

    private String tenantId;
    private String machineId;

    private PackageManagerType packageManager;
    private String packageName;
    private BrewPackageType brewPackageType;
    private String softwareId;

    private boolean enabled;
    private PackageUpdateSettings settings;
    private String lastVersion;
    // the last order's request: turning the policy off or a newer version withdraws what the engine still holds of it
    private String requestId;

    private String createdBy;
    private Instant createdAt;
    private String updatedBy;
    private Instant updatedAt;
}
