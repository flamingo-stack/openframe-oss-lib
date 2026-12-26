package com.openframe.stream.mapping;

import com.openframe.data.document.fleet.FleetHostSoftware;
import com.openframe.data.document.fleet.FleetHostSoftwareInstalledPath;
import com.openframe.data.document.fleet.FleetHostSoftwareWindowsDetails;
import com.openframe.data.document.fleet.FleetSoftware;
import com.openframe.data.document.fleet.FleetSoftwareTitle;
import com.openframe.stream.model.fleet.FleetHostSoftwareInstalledPathRow;
import com.openframe.stream.model.fleet.FleetHostSoftwareRow;
import com.openframe.stream.model.fleet.FleetSoftwareRow;
import com.openframe.stream.model.fleet.FleetSoftwareTitleRow;
import com.openframe.stream.model.fleet.FleetWindowsDetailsRow;
import org.springframework.stereotype.Component;

@Component
public class FleetSoftwareDocumentMapper {

    public FleetHostSoftware toDocument(FleetHostSoftwareRow row) {
        String id = FleetHostSoftware.idOf(row.getHostId(), row.getSoftwareId());
        return FleetHostSoftware.builder()
                .id(id)
                .hostId(row.getHostId())
                .softwareId(row.getSoftwareId())
                .build();
    }

    public FleetHostSoftwareWindowsDetails toDocument(FleetWindowsDetailsRow row) {
        String id = FleetHostSoftware.idOf(row.getHostId(), row.getSoftwareId());
        return FleetHostSoftwareWindowsDetails.builder()
                .id(id)
                .hostId(row.getHostId())
                .softwareId(row.getSoftwareId())
                .arpKey(row.getArpKey())
                .packageFamilyName(row.getPackageFamilyName())
                .systemComponent(row.getSystemComponent())
                .installerType(row.getInstallerType())
                .installScope(row.getInstallScope())
                .installArch(row.getInstallArch())
                .wingetId(row.getWingetId())
                .build();
    }

    public FleetHostSoftwareInstalledPath toDocument(FleetHostSoftwareInstalledPathRow row) {
        return FleetHostSoftwareInstalledPath.builder()
                .id(row.getId())
                .hostId(row.getHostId())
                .softwareId(row.getSoftwareId())
                .installedPath(row.getInstalledPath())
                .build();
    }

    public FleetSoftware toDocument(FleetSoftwareRow row) {
        return FleetSoftware.builder()
                .id(row.getId())
                .titleId(row.getTitleId())
                .name(row.getName())
                .version(row.getVersion())
                .source(row.getSource())
                .vendor(row.getVendor())
                .release(row.getRelease())
                .arch(row.getArch())
                .bundleIdentifier(row.getBundleIdentifier())
                .extensionId(row.getExtensionId())
                .extensionFor(row.getExtensionFor())
                .applicationId(row.getApplicationId())
                .upgradeCode(row.getUpgradeCode())
                .build();
    }

    public FleetSoftwareTitle toDocument(FleetSoftwareTitleRow row) {
        return FleetSoftwareTitle.builder()
                .id(row.getId())
                .name(row.getName())
                .source(row.getSource())
                .extensionFor(row.getExtensionFor())
                .bundleIdentifier(row.getBundleIdentifier())
                .applicationId(row.getApplicationId())
                .upgradeCode(row.getUpgradeCode())
                .kernel(row.getKernel())
                .build();
    }
}
