package com.openframe.api.mapper;

import com.openframe.api.dto.rmm.osupdate.OsVersionDeviceResponse;
import com.openframe.api.dto.rmm.osupdate.OsVersionResponse;
import com.openframe.api.service.rmm.osupdate.release.WindowsRelease;
import com.openframe.core.util.SoftwareVersions;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsVersionBuild;
import com.openframe.data.repository.rmm.osupdate.OsVersionBuildCount;
import com.openframe.data.repository.rmm.osupdate.OsVersionDeviceCounts;
import com.openframe.data.repository.rmm.osupdate.OsVersionProductNameCount;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.apache.commons.lang3.StringUtils.isBlank;
import static org.apache.commons.lang3.StringUtils.isNotBlank;

@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
public class OsVersionResponseMapper {

    // A release is null when endoflife has no row of the edition group for the version. osVersionBuild is the
    // stored latest security build of the version, null when none is stored: no devices behind then, and the
    // current build falls back to the base build of the release.
    public OsVersionResponse toResponse(OsVersionDeviceCounts osVersionDeviceCounts,
                                        WindowsRelease homeAndProWindowsRelease,
                                        WindowsRelease enterpriseWindowsRelease,
                                        OsVersionBuild osVersionBuild, LocalDate today, String cursor) {
        String latestBuild = osVersionBuild == null ? null : osVersionBuild.getLatestBuild();
        List<OsVersionBuildCount> osVersionBuildCounts = osVersionDeviceCounts.getOsVersionBuildCounts();
        long deviceCount = osVersionBuildCounts.stream()
                .mapToLong(OsVersionBuildCount::getDeviceCount)
                .sum();
        List<OsVersionProductNameCount> osVersionProductNameCounts =
                osVersionDeviceCounts.getOsVersionProductNameCounts();
        List<String> osProductNames = toOsProductNames(osVersionProductNameCounts);
        LocalDate endOfSupportAt = toEndOfSupportAt(homeAndProWindowsRelease);
        LocalDate enterpriseEndOfSupportAt = toEndOfSupportAt(enterpriseWindowsRelease);
        return OsVersionResponse.builder()
                .osVersion(osVersionDeviceCounts.getOsVersion())
                .deviceCount(Math.toIntExact(deviceCount))
                .osProductNames(osProductNames)
                .devicesBehindCount(toDevicesBehindCount(osVersionBuildCounts, osVersionBuild))
                .currentBuild(toCurrentBuild(latestBuild, homeAndProWindowsRelease, enterpriseWindowsRelease))
                .endOfSupportAt(endOfSupportAt)
                .supportEnded(toSupportEnded(endOfSupportAt, today))
                .enterpriseEndOfSupportAt(enterpriseEndOfSupportAt)
                .enterpriseSupportEnded(toSupportEnded(enterpriseEndOfSupportAt, today))
                .cursor(cursor)
                .build();
    }

    // windowsRelease is the row of the edition group of the device.
    public OsVersionDeviceResponse toDeviceResponse(DeviceOsState deviceOsState, WindowsRelease windowsRelease,
                                                    OsVersionBuild osVersionBuild, LocalDate today, String cursor) {
        LocalDate endOfSupportAt = toEndOfSupportAt(windowsRelease);
        return OsVersionDeviceResponse.builder()
                .machineId(deviceOsState.getMachineId())
                .osBuild(deviceOsState.getOsBuild())
                .osProductName(deviceOsState.getOsProductName())
                .upToDate(toUpToDate(deviceOsState.getOsBuild(), osVersionBuild))
                .endOfSupportAt(endOfSupportAt)
                .supportEnded(toSupportEnded(endOfSupportAt, today))
                .cursor(cursor)
                .build();
    }

    // The name most devices run first, the same number of devices by name. A device without a product name adds
    // nothing.
    private static List<String> toOsProductNames(List<OsVersionProductNameCount> osVersionProductNameCounts) {
        Map<String, Long> deviceCountByOsProductName = osVersionProductNameCounts.stream()
                .filter(osVersionProductNameCount -> isNotBlank(osVersionProductNameCount.getOsProductName()))
                .collect(Collectors.groupingBy(OsVersionProductNameCount::getOsProductName,
                        Collectors.summingLong(OsVersionProductNameCount::getDeviceCount)));
        Comparator<Map.Entry<String, Long>> mostDevicesFirst =
                Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey());
        return deviceCountByOsProductName.entrySet().stream()
                .sorted(mostDevicesFirst)
                .map(Map.Entry::getKey)
                .toList();
    }

    // A device without a reported build is not counted: it is not known to be behind.
    private static Integer toDevicesBehindCount(List<OsVersionBuildCount> osVersionBuildCounts,
                                                OsVersionBuild osVersionBuild) {
        if (osVersionBuild == null) {
            return null;
        }
        long devicesBehindCount = osVersionBuildCounts.stream()
                .filter(osVersionBuildCount -> Boolean.FALSE.equals(
                        toUpToDate(osVersionBuildCount.getOsBuild(), osVersionBuild)))
                .mapToLong(OsVersionBuildCount::getDeviceCount)
                .sum();
        return Math.toIntExact(devicesBehindCount);
    }

    // WARNING: the one rule behind both the flag of a device and the count of a version. Up to date = on the
    // latest security build or above it (a preview), or on its hotpatch: a hotpatched device has the same fixes
    // on a lower build.
    private static Boolean toUpToDate(String osBuild, OsVersionBuild osVersionBuild) {
        if (osVersionBuild == null || isBlank(osBuild)) {
            return null;
        }
        if (SoftwareVersions.compare(osBuild, osVersionBuild.getLatestBuild()) >= 0) {
            return true;
        }
        String hotpatchBuild = osVersionBuild.getHotpatchBuild();
        return hotpatchBuild != null && SoftwareVersions.compare(osBuild, hotpatchBuild) >= 0;
    }

    private static String toCurrentBuild(String latestBuild, WindowsRelease homeAndProWindowsRelease,
                                         WindowsRelease enterpriseWindowsRelease) {
        if (latestBuild != null) {
            return latestBuild;
        }
        if (homeAndProWindowsRelease != null) {
            return homeAndProWindowsRelease.getLatestBuild();
        }
        return enterpriseWindowsRelease == null ? null : enterpriseWindowsRelease.getLatestBuild();
    }

    private static LocalDate toEndOfSupportAt(WindowsRelease windowsRelease) {
        return windowsRelease == null ? null : windowsRelease.getEndOfSupportAt();
    }

    private static Boolean toSupportEnded(LocalDate endOfSupportAt, LocalDate today) {
        return endOfSupportAt == null ? null : endOfSupportAt.isBefore(today);
    }
}
