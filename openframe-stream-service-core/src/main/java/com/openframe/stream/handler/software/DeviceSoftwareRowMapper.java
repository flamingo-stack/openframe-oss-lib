package com.openframe.stream.handler.software;

import com.openframe.core.util.SoftwareNames;
import com.openframe.core.util.SoftwareVersions;
import com.openframe.data.document.rmm.software.DeviceSoftware;
import com.openframe.data.document.rmm.software.FleetSource;
import com.openframe.sdk.fleetmdm.model.HostSoftwareInstalledVersion;
import com.openframe.sdk.fleetmdm.model.HostSoftwareTitle;
import com.openframe.stream.handler.software.FleetHostResolver.FleetHostRef;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.apache.commons.lang3.StringUtils.isBlank;

/** Turns a title Fleet reports for a host into the {@code device_software} row of that device. */
final class DeviceSoftwareRowMapper {

    private static final Pattern APP_PATH = Pattern.compile("(?:.*/)?([^/]+)\\.app", Pattern.CASE_INSENSITIVE);
    private static final Pattern TOP_LEVEL_APP_PATH = Pattern.compile(
            "(/Users/[^/]+)?/Applications/[^/]+\\.app", Pattern.CASE_INSENSITIVE);
    private static final Pattern USER_APPLICATIONS_APP_PATH = Pattern.compile(
            "/Users/[^/]+/Applications/[^/]+\\.app", Pattern.CASE_INSENSITIVE);

    private DeviceSoftwareRowMapper() {
    }

    static DeviceSoftware toRow(FleetHostRef host, HostSoftwareTitle title) {
        String tenantId = host.tenantId();
        String machineId = host.machineId();
        Long titleId = title.getId();
        String reportedName = title.getName();
        String name = SoftwareNames.displayable(reportedName);
        String source = title.getSource();
        List<String> versions = versionsOf(title);
        String upgradeCode = title.getUpgradeCode();
        String vendor = firstOf(title, HostSoftwareInstalledVersion::getVendor);
        List<String> arpKeys = valuesOf(title, HostSoftwareInstalledVersion::getArpKey);
        List<String> packageFamilyNames = valuesOf(title, HostSoftwareInstalledVersion::getPackageFamilyName);
        List<String> installerTypes = valuesOf(title, HostSoftwareInstalledVersion::getInstallerType);
        Boolean systemComponent = systemComponentOf(title);
        String wingetId = firstOf(title, HostSoftwareInstalledVersion::getWingetId);
        boolean app = FleetSource.of(source) == FleetSource.APPS;
        List<String> appPaths = app ? installedPathsOf(title) : List.of();
        String bundleIdentifier = app ? title.getBundleIdentifier() : null;
        List<String> appFileNames = appFileNamesOf(appPaths);
        Boolean topLevelApp = topLevelAppOf(appPaths);
        Boolean userApplicationsOnly = userApplicationsOnlyOf(appPaths);
        List<String> vulnerabilities = vulnerabilitiesOf(title);

        DeviceSoftware row = new DeviceSoftware();
        row.setTenantId(tenantId);
        row.setMachineId(machineId);
        row.setSoftwareTitleId(titleId);
        row.setName(name);
        row.setSource(source);
        row.setVersions(versions);
        row.setUpgradeCode(upgradeCode);
        row.setVendor(vendor);
        row.setArpKeys(arpKeys);
        row.setPackageFamilyNames(packageFamilyNames);
        row.setInstallerTypes(installerTypes);
        row.setSystemComponent(systemComponent);
        row.setWingetId(wingetId);
        row.setBundleIdentifier(bundleIdentifier);
        row.setAppFileNames(appFileNames);
        row.setTopLevelApp(topLevelApp);
        row.setUserApplicationsOnly(userApplicationsOnly);
        row.setVulnerabilities(vulnerabilities);
        row.setMachineConnected(true);
        return row;
    }

    private static List<String> versionsOf(HostSoftwareTitle title) {
        if (title.getInstalledVersions() == null) {
            return List.of();
        }
        List<String> versions = title.getInstalledVersions().stream()
                .map(HostSoftwareInstalledVersion::getVersion)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        FleetSource fleetSource = FleetSource.of(title.getSource());
        boolean homebrew = fleetSource == FleetSource.HOMEBREW_PACKAGES || fleetSource == FleetSource.HOMEBREW_CASKS;
        return homebrew ? newestOf(versions) : versions;
    }

    // Homebrew keeps the versions it upgraded from in the Cellar: only the newest one is installed
    private static List<String> newestOf(List<String> versions) {
        return versions.stream()
                .max(SoftwareVersions::compare)
                .map(List::of)
                .orElseGet(List::of);
    }

    private static String firstOf(HostSoftwareTitle title, Function<HostSoftwareInstalledVersion, String> value) {
        return installedVersionsOf(title).stream().map(value).filter(v -> !isBlank(v)).findFirst().orElse(null);
    }

    private static List<String> valuesOf(HostSoftwareTitle title, Function<HostSoftwareInstalledVersion, String> value) {
        return installedVersionsOf(title).stream().map(value).filter(v -> !isBlank(v)).distinct().toList();
    }

    // null until a version reports the flag; true only when every reporting version has it set
    private static Boolean systemComponentOf(HostSoftwareTitle title) {
        List<Boolean> flags = installedVersionsOf(title).stream()
                .map(HostSoftwareInstalledVersion::getSystemComponent).filter(Objects::nonNull).toList();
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

    // null when Fleet sent no path: unknown, which is not the same as nested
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

    private static List<HostSoftwareInstalledVersion> installedVersionsOf(HostSoftwareTitle title) {
        return title.getInstalledVersions() == null ? List.of() : title.getInstalledVersions();
    }

    private static List<String> vulnerabilitiesOf(HostSoftwareTitle title) {
        if (title.getInstalledVersions() == null) {
            return List.of();
        }
        return title.getInstalledVersions().stream()
                .map(HostSoftwareInstalledVersion::getVulnerabilities)
                .filter(Objects::nonNull)
                .flatMap(List::stream)
                .filter(cve -> !isBlank(cve))
                .distinct()
                .toList();
    }
}
