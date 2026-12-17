package com.openframe.client.service.rmm;

import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.MachinePackageManagerDetails;
import com.openframe.data.document.packagesearch.PackageManagerState;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.nats.rmm.model.MachinePackageManagersMessage;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import static org.springframework.util.StringUtils.hasText;

@Component
public class PackageManagerDetailsTracker {

    private static final int MAX_VERSION_LENGTH = 64;
    private static final Set<PackageManagerState> ABSENT =
            EnumSet.of(PackageManagerState.MISSING, PackageManagerState.UNSUPPORTED);
    private static final MachinePackageManagerDetails NOTHING_KNOWN = new MachinePackageManagerDetails();

    public Map<PackageManagerType, MachinePackageManagerDetails> track(Machine machine, ReportedPackageManagers reported) {
        Map<PackageManagerType, MachinePackageManagerDetails> tracked = new EnumMap<>(PackageManagerType.class);
        Set<PackageManagerType> managers = reported.getStates().keySet();
        for (PackageManagerType manager : managers) {
            MachinePackageManagerDetails details = trackManager(manager, machine, reported);
            boolean nothingKnown = NOTHING_KNOWN.equals(details);
            if (!nothingKnown) {
                tracked.put(manager, details);
            }
        }
        return tracked;
    }

    private static MachinePackageManagerDetails trackManager(PackageManagerType manager, Machine machine,
                                                             ReportedPackageManagers reported) {
        MachinePackageManagerDetails stored = storedDetails(machine, manager);
        PackageManagerState state = reported.getStates().get(manager);
        MachinePackageManagersMessage.Details reportedDetails = reported.getDetails().get(manager.name());
        Boolean supported = supportedOf(reportedDetails, stored);
        String bootstrapExecutionId = reported.getBootstrapExecutionIds().get(manager);

        if (ABSENT.contains(state)) {
            return MachinePackageManagerDetails.builder()
                    .supported(supported)
                    .bootstrapExecutionId(bootstrapExecutionId)
                    .build();
        }

        String reportedVersion = reportedVersion(state, reportedDetails);
        Instant versionChangedAt = stored.getVersionChangedAt();
        String storedVersion = stored.getVersion();
        String version = reportedVersion != null ? reportedVersion : storedVersion;
        if (hasArrived(machine, manager, state) || isChanged(storedVersion, reportedVersion)) {
            versionChangedAt = reported.getReportedAt();
        }
        return MachinePackageManagerDetails.builder()
                .supported(supported)
                .version(version)
                .versionChangedAt(versionChangedAt)
                .bootstrapExecutionId(bootstrapExecutionId)
                .build();
    }

    private static MachinePackageManagerDetails storedDetails(Machine machine, PackageManagerType manager) {
        Map<PackageManagerType, MachinePackageManagerDetails> stored = machine.getPackageManagerDetails();
        if (stored == null) {
            return NOTHING_KNOWN;
        }
        return stored.getOrDefault(manager, NOTHING_KNOWN);
    }

    private static Boolean supportedOf(MachinePackageManagersMessage.Details reportedDetails,
                                       MachinePackageManagerDetails stored) {
        if (reportedDetails == null || reportedDetails.getSupported() == null) {
            return stored.getSupported();
        }
        return reportedDetails.getSupported();
    }

    private static String reportedVersion(PackageManagerState state, MachinePackageManagersMessage.Details reportedDetails) {
        if (state != PackageManagerState.PRESENT || reportedDetails == null) {
            return null;
        }
        String version = reportedDetails.getVersion();
        if (!hasText(version)) {
            return null;
        }
        String trimmed = version.trim();
        return isStorable(trimmed) ? trimmed : null;
    }

    private static boolean isStorable(String version) {
        return version.length() <= MAX_VERSION_LENGTH && version.chars().noneMatch(Character::isISOControl);
    }

    private static boolean hasArrived(Machine machine, PackageManagerType manager, PackageManagerState state) {
        Map<PackageManagerType, PackageManagerState> storedStates = machine.getPackageManagers();
        return state == PackageManagerState.PRESENT
                && storedStates != null
                && storedStates.get(manager) == PackageManagerState.MISSING;
    }

    private static boolean isChanged(String storedVersion, String reportedVersion) {
        return storedVersion != null && reportedVersion != null && !storedVersion.equals(reportedVersion);
    }
}
