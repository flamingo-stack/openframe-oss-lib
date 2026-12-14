package com.openframe.client.service.rmm.osupdate.parser;

import com.openframe.client.exception.MalformedDeviceOsReportException;
import com.openframe.client.service.rmm.osupdate.DeviceOsAppCrash;
import com.openframe.client.service.rmm.osupdate.DeviceOsReport;
import com.openframe.client.service.rmm.osupdate.DeviceOsStabilityReport;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.DeviceOsPendingUpdate;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.DeviceOsUpdateHistoryEntry;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.nats.rmm.model.MachineOsUpdatesMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

@Component
@RequiredArgsConstructor
public class DeviceOsReportParser {

    private final ObjectMapper objectMapper;
    private final ReportedEnumParser reportedEnumParser;
    private final DeviceOsStateParser deviceOsStateParser;
    private final ReportedPendingUpdatesParser reportedPendingUpdatesParser;
    private final OsUpdateParser osUpdateParser;
    private final DeviceOsPendingUpdateParser deviceOsPendingUpdateParser;
    private final DeviceOsUpdateHistoryParser deviceOsUpdateHistoryParser;

    public DeviceOsReport parse(Machine machine, byte[] payload, Instant receivedAt) {
        MachineOsUpdatesMessage message = readMessage(payload);
        ReportingDevice reportingDevice = toReportingDevice(machine, message, receivedAt);

        DeviceOsState deviceOsState = deviceOsStateParser.parse(reportingDevice, message);
        boolean pendingUpdatesReadable = reportedPendingUpdatesParser.isReadable(message.getUpdates());
        List<MachineOsUpdatesMessage.UpdateItem> pendingItems = reportedPendingUpdatesParser.parse(message.getUpdates());
        List<OsUpdate> osUpdates = osUpdateParser.parse(reportingDevice, pendingItems);
        List<DeviceOsPendingUpdate> pendingUpdates = deviceOsPendingUpdateParser.parse(reportingDevice, pendingItems);
        List<DeviceOsUpdateHistoryEntry> historyEntries =
                deviceOsUpdateHistoryParser.parse(reportingDevice, message.getWindows());

        return DeviceOsReport.builder()
                .deviceOsState(deviceOsState)
                .pendingUpdatesReadable(pendingUpdatesReadable)
                .osUpdates(osUpdates)
                .pendingUpdates(pendingUpdates)
                .historyEntries(historyEntries)
                .stabilityReport(parseStability(message.getStability()))
                .build();
    }

    private static DeviceOsStabilityReport parseStability(MachineOsUpdatesMessage.Stability stability) {
        if (stability == null) {
            return null;
        }
        return DeviceOsStabilityReport.builder()
                .windowsIndex(stability.getWindowsIndex())
                .since(stability.getSince())
                .blueScreens(sortedOrNull(stability.getBlueScreens()))
                .unexpectedShutdowns(sortedOrNull(stability.getUnexpectedShutdowns()))
                .appCrashesSince(stability.getAppCrashesSince())
                .appCrashes(toAppCrashes(stability.getAppCrashes()))
                .lastBootAt(stability.getLastBootAt())
                .build();
    }

    private static List<DeviceOsAppCrash> toAppCrashes(List<MachineOsUpdatesMessage.AppCrash> appCrashes) {
        if (appCrashes == null) {
            return null;
        }
        return appCrashes.stream()
                .filter(Objects::nonNull)
                .filter(appCrash -> appCrash.getAt() != null)
                .map(appCrash -> new DeviceOsAppCrash(appCrash.getAt(), appCrash.getProgram()))
                .sorted(Comparator.comparing(DeviceOsAppCrash::getAt))
                .toList();
    }

    // A null list stays null: the device could not read it, which is not the same as no failure.
    private static List<Instant> sortedOrNull(List<Instant> moments) {
        if (moments == null) {
            return null;
        }
        return moments.stream()
                .filter(Objects::nonNull)
                .sorted()
                .toList();
    }

    private MachineOsUpdatesMessage readMessage(byte[] payload) {
        try {
            MachineOsUpdatesMessage message = objectMapper.readValue(payload, MachineOsUpdatesMessage.class);
            if (message == null) {
                throw new MalformedDeviceOsReportException("OS report is empty");
            }
            return message;
        } catch (JacksonException unreadable) {
            throw new MalformedDeviceOsReportException("OS report is not readable JSON", unreadable);
        }
    }

    private ReportingDevice toReportingDevice(Machine machine, MachineOsUpdatesMessage message, Instant receivedAt) {
        OsPlatform platform = reportedEnumParser.parse(OsPlatform.class, message.getPlatform());
        if (platform == null) {
            throw new MalformedDeviceOsReportException("OS report names no known platform: " + message.getPlatform());
        }
        return ReportingDevice.builder()
                .tenantId(machine.getTenantId())
                .machineId(machine.getMachineId())
                .organizationId(machine.getOrganizationId())
                .platform(platform)
                .receivedAt(receivedAt)
                .build();
    }
}
