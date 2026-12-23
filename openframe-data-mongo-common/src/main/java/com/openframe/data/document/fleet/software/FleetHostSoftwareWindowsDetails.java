package com.openframe.data.document.fleet.software;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** A row of Fleet's {@code host_software_windows_details}: what Windows reports about one installation. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "fleet_host_software_windows_details")
public class FleetHostSoftwareWindowsDetails {

    public static final String SOFTWARE_ID = "softwareId";

    // the same key as the FleetHostSoftwareEntry the details belong to
    @Id
    private String id;

    private Long hostId;

    private Long softwareId;

    private String arpKey;

    private String packageFamilyName;

    private Boolean systemComponent;

    private String installerType;

    private String installScope;

    private String installArch;

    private String wingetId;
}
