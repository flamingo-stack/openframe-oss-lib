package com.openframe.data.document.fleet.software;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** A row of Fleet's {@code software}: one version of a program, shared by all tenants. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "fleet_software")
public class FleetSoftwareVersion {

    public static final String TITLE_ID = "titleId";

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
