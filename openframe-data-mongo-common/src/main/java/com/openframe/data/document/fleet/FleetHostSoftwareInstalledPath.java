package com.openframe.data.document.fleet;

import com.openframe.data.document.TenantScoped;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "fleet_host_software_installed_paths")
public class FleetHostSoftwareInstalledPath implements TenantScoped {

    @Id
    private Long id;

    private Long hostId;

    // of the connection that holds the host when the row arrived; null while no connection does
    private String tenantId;

    private Long softwareId;

    private String installedPath;
}
