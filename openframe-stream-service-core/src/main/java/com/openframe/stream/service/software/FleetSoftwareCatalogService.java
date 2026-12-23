package com.openframe.stream.service.software;

import com.openframe.core.util.SoftwareNames;
import com.openframe.data.repository.rmm.software.DeviceSoftwareRepository;
import com.openframe.stream.model.fleet.FleetRowEvent;
import com.openframe.stream.model.fleet.FleetSoftwareTitle;
import com.openframe.stream.model.fleet.FleetSoftwareVersion;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

@Service
@ConditionalOnProperty(name = "openframe.fleet.software-cdc.enabled", havingValue = "true")
@RequiredArgsConstructor
public class FleetSoftwareCatalogService {

    private final FleetSoftwareRepository fleetSoftwareRepository;
    private final DeviceSoftwareRepository deviceSoftwareRepository;
    private final DeviceSoftwareService deviceSoftwareService;

    public void syncSoftware(FleetRowEvent<FleetSoftwareVersion> event) {
        FleetSoftwareVersion software = event.getRow();
        if (event.isDelete()) {
            fleetSoftwareRepository.delete(software);
            return;
        }
        Optional<FleetSoftwareVersion> stored = fleetSoftwareRepository.findSoftware(software.getId());
        fleetSoftwareRepository.save(software);
        if (stored.filter(previous -> isTitleMoved(previous, software)).isPresent()) {
            deviceSoftwareService.moveToTitle(software);
        }
    }

    public void syncSoftwareTitle(FleetRowEvent<FleetSoftwareTitle> event) {
        FleetSoftwareTitle title = event.getRow();
        if (event.isDelete()) {
            fleetSoftwareRepository.delete(title);
            return;
        }
        Optional<FleetSoftwareTitle> stored = fleetSoftwareRepository.findTitle(title.getId());
        fleetSoftwareRepository.save(title);
        if (stored.filter(previous -> isDescriptionChanged(previous, title)).isPresent()) {
            updateDevices(title);
        }
    }

    private void updateDevices(FleetSoftwareTitle title) {
        String name = SoftwareNames.displayable(title.getName());
        String upgradeCode = title.getUpgradeCode();
        Instant now = Instant.now();
        deviceSoftwareRepository.updateNameAndUpgradeCodeBySoftwareTitleId(title.getId(), name, upgradeCode, now);
    }

    private static boolean isTitleMoved(FleetSoftwareVersion previous, FleetSoftwareVersion current) {
        return current.getTitleId() != null && !current.getTitleId().equals(previous.getTitleId());
    }

    private static boolean isDescriptionChanged(FleetSoftwareTitle previous, FleetSoftwareTitle current) {
        return !Objects.equals(previous.getName(), current.getName())
                || !Objects.equals(previous.getUpgradeCode(), current.getUpgradeCode());
    }
}
