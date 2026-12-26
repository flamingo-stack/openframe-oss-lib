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
@Document(collection = "fleet_host_software")
public class FleetHostSoftware {

    @Id
    private String id;

    private Long hostId;

    private Long softwareId;

    public static String idOf(Long hostId, Long softwareId) {
        return hostId + ":" + softwareId;
    }
}
