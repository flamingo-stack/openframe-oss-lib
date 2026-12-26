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
@Document(collection = "fleet_host_software_windows_details")
public class FleetHostSoftwareWindowsDetails implements TenantScoped {

    @Id
    private String id;

    private Long hostId;

    // of the connection that holds the host when the row arrived; null while no connection does
    private String tenantId;

    private Long softwareId;

    private String arpKey;

    private String packageFamilyName;

    private Boolean systemComponent;

    private String installerType;

    private String installScope;

    private String installArch;

    private String wingetId;
}
