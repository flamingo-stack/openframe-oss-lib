package com.openframe.stream.service.software;

import com.openframe.data.document.fleet.FleetHostSoftware;
import com.openframe.data.document.fleet.FleetHostSoftwareInstalledPath;
import com.openframe.data.document.fleet.FleetHostSoftwareWindowsDetails;
import com.openframe.data.document.fleet.FleetSoftware;
import com.openframe.data.document.fleet.FleetSoftwareTitle;
import com.openframe.data.repository.fleet.FleetHostSoftwareInstalledPathRepository;
import com.openframe.data.repository.fleet.FleetHostSoftwareRepository;
import com.openframe.data.repository.fleet.FleetHostSoftwareWindowsDetailsRepository;
import com.openframe.data.repository.fleet.FleetSoftwareRepository;
import com.openframe.data.repository.fleet.FleetSoftwareTitleRepository;
import com.openframe.stream.mapping.FleetSoftwareDocumentMapper;
import com.openframe.stream.model.fleet.FleetHostSoftwareInstalledPathRow;
import com.openframe.stream.model.fleet.FleetHostSoftwareRow;
import com.openframe.stream.model.fleet.FleetRowEvent;
import com.openframe.stream.model.fleet.FleetSoftwareRow;
import com.openframe.stream.model.fleet.FleetSoftwareTitleRow;
import com.openframe.stream.model.fleet.FleetWindowsDetailsRow;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(name = "openframe.fleet.software-cdc.enabled", havingValue = "true")
@RequiredArgsConstructor
public class FleetSoftwareService {

    private final FleetSoftwareDocumentMapper documentMapper;
    private final FleetHostSoftwareRepository hostSoftwareRepository;
    private final FleetHostSoftwareWindowsDetailsRepository windowsDetailsRepository;
    private final FleetSoftwareRepository softwareRepository;
    private final FleetHostSoftwareInstalledPathRepository installedPathRepository;
    private final FleetSoftwareTitleRepository softwareTitleRepository;
    private final FleetHostTenantResolver hostTenantResolver;

    public void syncHostSoftware(FleetRowEvent<FleetHostSoftwareRow> event) {
        FleetHostSoftware document = documentMapper.toDocument(event.getRow());
        hostTenantResolver.tenantIdOf(document.getHostId()).ifPresent(document::setTenantId);
        save(event, document, hostSoftwareRepository);
    }

    public void syncWindowsDetails(FleetRowEvent<FleetWindowsDetailsRow> event) {
        FleetHostSoftwareWindowsDetails document = documentMapper.toDocument(event.getRow());
        hostTenantResolver.tenantIdOf(document.getHostId()).ifPresent(document::setTenantId);
        save(event, document, windowsDetailsRepository);
    }

    public void syncInstalledPath(FleetRowEvent<FleetHostSoftwareInstalledPathRow> event) {
        FleetHostSoftwareInstalledPath document = documentMapper.toDocument(event.getRow());
        hostTenantResolver.tenantIdOf(document.getHostId()).ifPresent(document::setTenantId);
        save(event, document, installedPathRepository);
    }

    public void syncSoftware(FleetRowEvent<FleetSoftwareRow> event) {
        FleetSoftware software = documentMapper.toDocument(event.getRow());
        save(event, software, softwareRepository);
        if (event.isDelete()) {
            windowsDetailsRepository.deleteBySoftwareId(software.getId());
        }
    }

    public void syncSoftwareTitle(FleetRowEvent<FleetSoftwareTitleRow> event) {
        FleetSoftwareTitle document = documentMapper.toDocument(event.getRow());
        save(event, document, softwareTitleRepository);
    }

    private static <T> void save(FleetRowEvent<?> event, T document, MongoRepository<T, ?> repository) {
        if (event.isDelete()) {
            repository.delete(document);
        } else {
            repository.save(document);
        }
    }
}
