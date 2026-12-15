package com.openframe.management.service;

import com.openframe.data.document.tenant.Tenant;
import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.repository.tenant.TenantRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

@Slf4j
@Service
@RequiredArgsConstructor
public class FleetWindowsMdmAddressService {

    static final String MDM_PATH = "/mdm";

    private final TenantIdProvider tenantIdProvider;
    private final TenantRepository tenantRepository;
    private final AtomicReference<String> written = new AtomicReference<>();

    public void syncIfNeeded(IntegratedTool tool) {
        if (!FleetApiKeyResolver.hasApiToken(tool)) {
            log.debug("Fleet API token not set up yet; Fleet's Windows MDM address waits for it");
            return;
        }
        if (!tenantIdProvider.isTenantRegistered()) {
            log.debug("Tenant not registered yet; Fleet's Windows MDM address waits for it");
            return;
        }
        String tenantId = tenantIdProvider.getTenantId();
        String domain = tenantRepository.findById(tenantId).map(Tenant::getDomain).orElse(null);
        if (!StringUtils.hasText(domain)) {
            log.warn("Tenant {} has no domain yet; Fleet's Windows MDM address is not set", tenantId);
            return;
        }
        write(tool, FleetApiKeyResolver.apiTokenOf(tool), tenantId, addressOf(domain));
    }

    private void write(IntegratedTool tool, String apiToken, String tenantId, String address) {
        if (address.equals(written.get())) {
            return;
        }
        FleetMdmClient client = newClient(FleetApiKeyResolver.apiUrlOf(tool), apiToken, tenantId);
        client.setWindowsMdmServerUrl(address);
        written.set(address);
        log.info("Fleet Windows MDM address set to {}", address);
    }

    static String addressOf(String domain) {
        return "https://" + domain.trim().toLowerCase(Locale.ROOT) + MDM_PATH;
    }

    FleetMdmClient newClient(String apiUrl, String apiToken, String tenantId) {
        return new FleetMdmClient(apiUrl, apiToken, tenantId);
    }
}
