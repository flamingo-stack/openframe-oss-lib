package com.openframe.stream.model.fleet;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Arrays;

@Getter
@RequiredArgsConstructor
public enum FleetSoftwareTable {

    SOFTWARE("software"),
    SOFTWARE_TITLES("software_titles"),
    HOST_SOFTWARE("host_software"),
    HOST_SOFTWARE_WINDOWS_DETAILS("host_software_windows_details"),
    HOST_SOFTWARE_INSTALLED_PATHS("host_software_installed_paths");

    private final String tableName;

    public static FleetSoftwareTable ofTableName(String tableName) {
        return Arrays.stream(values())
                .filter(table -> table.tableName.equals(tableName))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown Fleet software table: " + tableName));
    }
}
