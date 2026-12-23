package com.openframe.stream.handler.software;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.document.tool.IntegratedToolId;
import com.openframe.data.repository.tool.IntegratedToolRepository;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.model.FleetSoftware;
import com.openframe.sdk.fleetmdm.model.Host;
import com.openframe.sdk.fleetmdm.model.HostSoftwareResponse;
import com.openframe.sdk.fleetmdm.model.HostSoftwareTitle;
import com.openframe.stream.service.FleetBaseUrlResolver;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.apache.commons.lang3.StringUtils.isNotBlank;

@Service
@Slf4j
public class FleetHostSoftwareCache {

    private static final int PER_PAGE = 100;
    private static final Duration TTL = Duration.ofMinutes(2);

    private final IntegratedToolRepository integratedToolRepository;
    private final FleetBaseUrlResolver fleetBaseUrlResolver;

    @Value("${fleet.mdm.base-url:}")
    private String baseUrl;

    private final Cache<String, FleetHostSoftware> cache = Caffeine.newBuilder()
            .expireAfterWrite(TTL)
            .build();

    public FleetHostSoftwareCache(IntegratedToolRepository integratedToolRepository,
                                  @Autowired(required = false) FleetBaseUrlResolver fleetBaseUrlResolver) {
        this.integratedToolRepository = integratedToolRepository;
        this.fleetBaseUrlResolver = fleetBaseUrlResolver;
    }

    // keyed by the source commit as well: one Fleet commit writes many host_software rows, and each row is an event
    public FleetHostSoftware hostSoftware(String tenantId, long hostId, String commit) {
        String key = tenantId + ":" + hostId + ":" + commit;
        return cache.get(key, k -> load(tenantId, hostId));
    }

    public List<Long> installedSoftwareIds(String tenantId, long hostId) {
        FleetMdmClient client = clientFor(tenantId);
        Host host = client.getHostById(hostId);
        if (host == null || host.getSoftware() == null) {
            return List.of();
        }
        return host.getSoftware().stream()
                .map(FleetSoftware::getId)
                .toList();
    }

    private FleetHostSoftware load(String tenantId, long hostId) {
        FleetMdmClient client = clientFor(tenantId);
        FleetHostSoftware software = readAll(client, hostId);
        if (!software.complete()) {
            log.warn("[software-cdc] Fleet host {} (tenant {}) returned an incomplete software list, reading it again",
                    hostId, tenantId);
            software = readAll(client, hostId);
        }
        if (!software.complete()) {
            log.warn("[software-cdc] Fleet host {} (tenant {}) returned an incomplete software list again, keeping titles it did not list",
                    hostId, tenantId);
        }
        log.debug("[software-cdc] fetched {} software title(s) for Fleet host {} (tenant {})",
                software.titles().size(), hostId, tenantId);
        return software;
    }

    private static FleetHostSoftware readAll(FleetMdmClient client, long hostId) {
        Map<Long, HostSoftwareTitle> byId = new LinkedHashMap<>();
        boolean listedTwice = false;
        int page = 0;
        HostSoftwareResponse response;
        do {
            response = client.listHostSoftware(hostId, page, PER_PAGE);
            if (response == null) {
                boolean goneAfterFirstPage = page > 0;
                return new FleetHostSoftware(List.copyOf(byId.values()), !goneAfterFirstPage);
            }
            for (HostSoftwareTitle title : titlesOf(response)) {
                Long titleId = title.getId();
                if (titleId != null && byId.putIfAbsent(titleId, title) != null) {
                    listedTwice = true;
                }
            }
            page++;
        } while (hasNext(response));
        return new FleetHostSoftware(List.copyOf(byId.values()), !listedTwice);
    }

    private static List<HostSoftwareTitle> titlesOf(HostSoftwareResponse response) {
        List<HostSoftwareTitle> software = response.getSoftware();
        return software == null ? List.of() : software;
    }

    private static boolean hasNext(HostSoftwareResponse response) {
        return response.getMeta() != null && Boolean.TRUE.equals(response.getMeta().getHasNextResults());
    }

    FleetMdmClient clientFor(String tenantId) {
        String key = IntegratedToolId.FLEET_SERVER_ID.getValue();
        IntegratedTool tool = integratedToolRepository.findByTenantIdAndKey(tenantId, key)
                .orElseThrow(() -> new IllegalStateException(
                        "Fleet MDM tool not configured for tenant " + tenantId + ": " + key));
        return new FleetMdmClient(baseUrlFor(tenantId), tool.apiToken(), tenantId);
    }

    String baseUrlFor(String tenantId) {
        if (fleetBaseUrlResolver != null) {
            String resolved = fleetBaseUrlResolver.resolveBaseUrl(tenantId);
            if (isNotBlank(resolved)) {
                return resolved;
            }
            log.warn("[software-cdc] no per-tenant Fleet base URL for tenant {} — falling back to the static base url", tenantId);
        }
        return baseUrl;
    }
}
