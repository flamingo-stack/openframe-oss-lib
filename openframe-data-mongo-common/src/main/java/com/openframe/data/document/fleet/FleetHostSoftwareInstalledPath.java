package com.openframe.data.document.fleet;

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
public class FleetHostSoftwareInstalledPath {

    @Id
    private Long id;

    private Long hostId;

    private Long softwareId;

    private String installedPath;
}
