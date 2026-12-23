package com.openframe.data.document.fleet.software;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** A row of Fleet's {@code host_software}: this version is installed on this host. The tenant is the host's. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "fleet_host_software")
public class FleetHostSoftwareEntry {

    public static final String HOST_ID = "hostId";
    public static final String SOFTWARE_ID = "softwareId";

    @Id
    private String id;

    private Long hostId;

    private Long softwareId;

    public static String idOf(long hostId, long softwareId) {
        return hostId + ":" + softwareId;
    }
}
