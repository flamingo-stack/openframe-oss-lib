package com.openframe.stream.handler.software.mirror;

import com.openframe.data.document.fleet.software.FleetHostSoftwareEntry;
import com.openframe.data.document.fleet.software.FleetHostSoftwareWindowsDetails;
import com.openframe.data.document.fleet.software.FleetSoftwareCve;
import com.openframe.data.document.fleet.software.FleetSoftwareTitle;
import com.openframe.data.document.fleet.software.FleetSoftwareVersion;

import java.util.List;
import java.util.function.Function;

/** A Fleet table we keep a copy of: which document a row becomes and which id it is stored under. */
record MirroredTable<T>(String name, Class<T> document, Function<FleetRow, Object> idOf, Function<FleetRow, T> toDocument) {

    static final MirroredTable<FleetHostSoftwareEntry> HOST_SOFTWARE = new MirroredTable<>("host_software",
            FleetHostSoftwareEntry.class, MirroredTable::hostSoftwareId, MirroredTable::hostSoftware);
    static final MirroredTable<FleetHostSoftwareWindowsDetails> WINDOWS_DETAILS = new MirroredTable<>(
            "host_software_windows_details", FleetHostSoftwareWindowsDetails.class, MirroredTable::hostSoftwareId,
            MirroredTable::windowsDetails);
    static final MirroredTable<FleetSoftwareVersion> SOFTWARE = new MirroredTable<>("software",
            FleetSoftwareVersion.class, MirroredTable::rowId, MirroredTable::softwareVersion);
    static final MirroredTable<FleetSoftwareTitle> SOFTWARE_TITLES = new MirroredTable<>("software_titles",
            FleetSoftwareTitle.class, MirroredTable::rowId, MirroredTable::softwareTitle);
    static final MirroredTable<FleetSoftwareCve> SOFTWARE_CVE = new MirroredTable<>("software_cve",
            FleetSoftwareCve.class, MirroredTable::rowId, MirroredTable::softwareCve);

    static final List<MirroredTable<?>> ALL =
            List.of(SOFTWARE_TITLES, SOFTWARE, SOFTWARE_CVE, HOST_SOFTWARE, WINDOWS_DETAILS);

    private static Object rowId(FleetRow row) {
        return row.id("id");
    }

    private static String hostSoftwareId(FleetRow row) {
        return FleetHostSoftwareEntry.idOf(row.id("host_id"), row.id("software_id"));
    }

    private static FleetHostSoftwareEntry hostSoftware(FleetRow row) {
        return FleetHostSoftwareEntry.builder()
                .id(hostSoftwareId(row))
                .hostId(row.id("host_id"))
                .softwareId(row.id("software_id"))
                .build();
    }

    private static FleetHostSoftwareWindowsDetails windowsDetails(FleetRow row) {
        return FleetHostSoftwareWindowsDetails.builder()
                .id(hostSoftwareId(row))
                .hostId(row.id("host_id"))
                .softwareId(row.id("software_id"))
                .arpKey(row.text("arp_key"))
                .packageFamilyName(row.text("package_family_name"))
                .systemComponent(row.flag("system_component"))
                .installerType(row.text("installer_type"))
                .installScope(row.text("install_scope"))
                .installArch(row.text("install_arch"))
                .wingetId(row.text("winget_id"))
                .build();
    }

    private static FleetSoftwareVersion softwareVersion(FleetRow row) {
        return FleetSoftwareVersion.builder()
                .id(row.id("id"))
                .titleId(row.number("title_id"))
                .name(row.text("name"))
                .version(row.text("version"))
                .source(row.text("source"))
                .vendor(row.text("vendor"))
                .release(row.text("release"))
                .arch(row.text("arch"))
                .bundleIdentifier(row.text("bundle_identifier"))
                .extensionId(row.text("extension_id"))
                .extensionFor(row.text("extension_for"))
                .applicationId(row.text("application_id"))
                .upgradeCode(row.text("upgrade_code"))
                .build();
    }

    private static FleetSoftwareTitle softwareTitle(FleetRow row) {
        return FleetSoftwareTitle.builder()
                .id(row.id("id"))
                .name(row.text("name"))
                .source(row.text("source"))
                .extensionFor(row.text("extension_for"))
                .bundleIdentifier(row.text("bundle_identifier"))
                .applicationId(row.text("application_id"))
                .upgradeCode(row.text("upgrade_code"))
                .kernel(row.flag("is_kernel"))
                .build();
    }

    private static FleetSoftwareCve softwareCve(FleetRow row) {
        return FleetSoftwareCve.builder()
                .id(row.id("id"))
                .softwareId(row.number("software_id"))
                .cve(row.text("cve"))
                .source(row.integer("source"))
                .resolvedInVersion(row.text("resolved_in_version"))
                .build();
    }
}
