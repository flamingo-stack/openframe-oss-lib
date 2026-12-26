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
@Document(collection = "fleet_software")
public class FleetSoftware {

    @Id
    private Long id;

    private Long titleId;

    private String name;

    private String version;

    private String source;

    private String vendor;

    private String release;

    private String arch;

    private String bundleIdentifier;

    private String extensionId;

    private String extensionFor;

    private String applicationId;

    private String upgradeCode;
}
