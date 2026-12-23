package com.openframe.stream.service.software;

import com.openframe.core.util.SoftwareNames;
import com.openframe.core.util.SoftwareVersions;
import com.openframe.data.document.rmm.software.DeviceSoftware;
import com.openframe.data.document.rmm.software.FleetSource;
import com.openframe.data.document.rmm.software.InstalledVersion;
import com.openframe.sdk.fleetmdm.model.HostSoftwareInstalledVersion;
import com.openframe.sdk.fleetmdm.model.HostSoftwareTitle;
import com.openframe.stream.handler.software.FleetHostResolver.FleetHostRef;
import com.openframe.stream.model.fleet.FleetSoftwareTitle;
import com.openframe.stream.model.fleet.FleetSoftwareVersion;
import com.openframe.stream.model.fleet.FleetWindowsDetailsRow;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.apache.commons.lang3.StringUtils.isBlank;

final class DeviceSoftwareRowMapper {

    private static final Pattern APP_PATH = Pattern.compile("(?:.*/)?([^/]+)\\.app", Pattern.CASE_INSENSITIVE);
    private static final Pattern TOP_LEVEL_APP_PATH = Pattern.compile(
            "(/Users/[^/]+)?/Applications/[^/]+\\.app", Pattern.CASE_INSENSITIVE);
    private static final Pattern USER_APPLICATIONS_APP_PATH = Pattern.compile(
            "/Users/[^/]+/Applications/[^/]+\\.app", Pattern.CASE_INSENSITIVE);

    private DeviceSoftwareRowMapper() {
    }

    static DeviceSoftware toRow(FleetHostRef host, HostSoftwareTitle title, List<InstalledVersion> installedVersions) {
        String source = title.getSource();
        boolean app = FleetSource.of(source) == FleetSource.APPS;
        List<String> appPaths = app ? installedPathsOf(title) : List.of();
        List<String> appFileNames = appFileNamesOf(appPaths);
        Boolean topLevelApp = topLevelAppOf(appPaths);
        Boolean userApplicationsOnly = userApplicationsOnlyOf(appPaths);

        DeviceSoftware row = newRow(host, source);
        row.setSoftwareTitleId(title.getId());
        row.setName(SoftwareNames.displayable(title.getName()));
        row.setUpgradeCode(title.getUpgradeCode());
        row.setBundleIdentifier(app ? title.getBundleIdentifier() : null);
        row.setAppFileNames(appFileNames);
        row.setTopLevelApp(topLevelApp);
        row.setUserApplicationsOnly(userApplicationsOnly);
        applyVersions(row, installedVersions);
        return row;
    }

    static DeviceSoftware toRow(FleetHostRef host, FleetSoftwareTitle title) {
        String source = title.getSource();
        boolean app = FleetSource.of(source) == FleetSource.APPS;

        DeviceSoftware row = newRow(host, source);
        row.setSoftwareTitleId(title.getId());
        row.setName(SoftwareNames.displayable(title.getName()));
        row.setUpgradeCode(title.getUpgradeCode());
        row.setBundleIdentifier(app ? title.getBundleIdentifier() : null);
        row.setAppFileNames(List.of());
        return row;
    }

    static InstalledVersion toInstalledVersion(FleetSoftwareVersion software) {
        return InstalledVersion.builder()
                .softwareId(software.getId())
                .version(software.getVersion())
                .vendor(software.getVendor())
                .vulnerabilities(List.of())
                .build();
    }

    static InstalledVersion toInstalledVersion(FleetSoftwareVersion software, HostSoftwareInstalledVersion reported) {
        List<String> vulnerabilities = Objects.requireNonNullElse(reported.getVulnerabilities(), List.of());
        return InstalledVersion.builder()
                .softwareId(software.getId())
                .version(software.getVersion())
                .vendor(software.getVendor())
                .arpKey(reported.getArpKey())
                .packageFamilyName(reported.getPackageFamilyName())
                .systemComponent(reported.getSystemComponent())
                .installerType(reported.getInstallerType())
                .wingetId(reported.getWingetId())
                .vulnerabilities(vulnerabilities)
                .build();
    }

    static InstalledVersion withDetails(InstalledVersion installedVersion, FleetWindowsDetailsRow details) {
        return installedVersion.toBuilder()
                .arpKey(details.getArpKey())
                .packageFamilyName(details.getPackageFamilyName())
                .systemComponent(details.getSystemComponent())
                .installerType(details.getInstallerType())
                .wingetId(details.getWingetId())
                .build();
    }

    static void applyVersions(DeviceSoftware row, List<InstalledVersion> installedVersions) {
        boolean program = FleetSource.of(row.getSource()) == FleetSource.PROGRAMS;
        row.setInstalledVersions(installedVersions);
        row.setVersions(versionsOf(row.getSource(), installedVersions));
        row.setVendor(program ? firstOf(installedVersions, InstalledVersion::getVendor) : null);
        row.setArpKeys(valuesOf(installedVersions, InstalledVersion::getArpKey));
        row.setPackageFamilyNames(valuesOf(installedVersions, InstalledVersion::getPackageFamilyName));
        row.setInstallerTypes(valuesOf(installedVersions, InstalledVersion::getInstallerType));
        row.setSystemComponent(systemComponentOf(installedVersions));
        row.setWingetId(firstOf(installedVersions, InstalledVersion::getWingetId));
        row.setVulnerabilities(vulnerabilitiesOf(installedVersions));
    }

    private static DeviceSoftware newRow(FleetHostRef host, String source) {
        DeviceSoftware row = new DeviceSoftware();
        row.setTenantId(host.tenantId());
        row.setMachineId(host.machineId());
        row.setSource(source);
        row.setMachineConnected(true);
        return row;
    }

    private static List<String> versionsOf(String source, List<InstalledVersion> installedVersions) {
        List<String> versions = installedVersions.stream()
                .map(InstalledVersion::getVersion)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        FleetSource fleetSource = FleetSource.of(source);
        boolean homebrew = fleetSource == FleetSource.HOMEBREW_PACKAGES || fleetSource == FleetSource.HOMEBREW_CASKS;
        return homebrew ? newestOf(versions) : versions;
    }

    private static List<String> newestOf(List<String> versions) {
        return versions.stream()
                .max(SoftwareVersions::compare)
                .map(List::of)
                .orElseGet(List::of);
    }

    private static String firstOf(List<InstalledVersion> installedVersions, Function<InstalledVersion, String> value) {
        return installedVersions.stream().map(value).filter(v -> !isBlank(v)).findFirst().orElse(null);
    }

    private static List<String> valuesOf(List<InstalledVersion> installedVersions, Function<InstalledVersion, String> value) {
        return installedVersions.stream().map(value).filter(v -> !isBlank(v)).distinct().toList();
    }

    private static Boolean systemComponentOf(List<InstalledVersion> installedVersions) {
        List<Boolean> flags = installedVersions.stream()
                .map(InstalledVersion::getSystemComponent).filter(Objects::nonNull).toList();
        return flags.isEmpty() ? null : flags.stream().allMatch(Boolean::booleanValue);
    }

    private static List<String> installedPathsOf(HostSoftwareTitle title) {
        return installedVersionsOf(title).stream()
                .map(HostSoftwareInstalledVersion::getInstalledPaths)
                .filter(Objects::nonNull)
                .flatMap(List::stream)
                .filter(path -> !isBlank(path))
                .toList();
    }

    private static List<String> appFileNamesOf(List<String> installedPaths) {
        return installedPaths.stream()
                .map(APP_PATH::matcher)
                .filter(Matcher::matches)
                .map(appPath -> appPath.group(1))
                .distinct()
                .sorted()
                .toList();
    }

    private static Boolean topLevelAppOf(List<String> installedPaths) {
        if (installedPaths.isEmpty()) {
            return null;
        }
        return installedPaths.stream().anyMatch(path -> TOP_LEVEL_APP_PATH.matcher(path).matches());
    }

    private static Boolean userApplicationsOnlyOf(List<String> installedPaths) {
        if (installedPaths.isEmpty()) {
            return null;
        }
        List<String> topLevelPaths = installedPaths.stream()
                .filter(path -> TOP_LEVEL_APP_PATH.matcher(path).matches())
                .toList();
        return !topLevelPaths.isEmpty()
                && topLevelPaths.stream().allMatch(path -> USER_APPLICATIONS_APP_PATH.matcher(path).matches());
    }

    static List<HostSoftwareInstalledVersion> installedVersionsOf(HostSoftwareTitle title) {
        return title.getInstalledVersions() == null ? List.of() : title.getInstalledVersions();
    }

    private static List<String> vulnerabilitiesOf(List<InstalledVersion> installedVersions) {
        return installedVersions.stream()
                .map(InstalledVersion::getVulnerabilities)
                .flatMap(List::stream)
                .filter(cve -> !isBlank(cve))
                .distinct()
                .toList();
    }
}
