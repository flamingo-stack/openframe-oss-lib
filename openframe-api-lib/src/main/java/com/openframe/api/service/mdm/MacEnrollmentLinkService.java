package com.openframe.api.service.mdm;

import com.openframe.api.dto.mdm.MacEnrollmentLink;
import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.api.service.tenant.TenantDomainService;
import com.openframe.audit.Audited;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.net.URLEncoder;
import java.util.Locale;

import static com.openframe.data.document.audit.AuditAction.MAC_ENROLLMENT_LINK_VIEW;
import static java.nio.charset.StandardCharsets.UTF_8;

@Slf4j
@Service
@Validated
@RequiredArgsConstructor
public class MacEnrollmentLinkService {

    private static final String LINK_FORMAT = "https://%s/mdm/enroll?enroll_secret=%s";

    private final TenantDomainService tenantDomainService;
    private final FleetMdmClientProvider fleetMdmClientProvider;

    @Audited(action = MAC_ENROLLMENT_LINK_VIEW)
    public MacEnrollmentLink revealMacEnrollmentLink(@NotBlank String viewedBy) {
        String tenantDomain = tenantDomainService.getTenantDomain();
        String host = tenantDomain.strip().toLowerCase(Locale.ROOT);
        FleetMdmClient fleet = fleetMdmClientProvider.client();
        String enrollSecret = fleet.getEnrollSecret();
        String encodedSecret = URLEncoder.encode(enrollSecret, UTF_8);
        String url = LINK_FORMAT.formatted(host, encodedSecret);
        log.info("Mac enrollment link revealed to user {}", viewedBy);
        return MacEnrollmentLink.builder()
                .url(url)
                .build();
    }
}
