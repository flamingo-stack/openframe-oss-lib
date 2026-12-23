package com.openframe.data.document.fleet.software;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** A row of Fleet's {@code software_titles}: a program regardless of its version, shared by all tenants. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "fleet_software_titles")
public class FleetSoftwareTitle {

    @Id
    private Long id;

    private String name;

    private String source;

    private String extensionFor;

    private String bundleIdentifier;

    private String applicationId;

    private String upgradeCode;

    private Boolean kernel;
}
