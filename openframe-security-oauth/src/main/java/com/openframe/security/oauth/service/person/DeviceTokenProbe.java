package com.openframe.security.oauth.service.person;

import com.openframe.security.oauth.config.ConditionalOnPersonAuth;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnPersonAuth
public class DeviceTokenProbe {

    private static final String SCHEME = "http://";
    private static final String PROBE_PATH = "/internal/authz/probe";
    private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(5);

    private final WebClient.Builder webClientBuilder;

    public Mono<Boolean> isAccepted(PersonAuthTenant tenant, String deviceToken) {
        String tenantId = tenant.getTenantId();
        String gatewayAuthority = tenant.getGatewayAuthority();
        String probeUrl = SCHEME + gatewayAuthority + PROBE_PATH;
        return webClientBuilder.build()
                .get()
                .uri(probeUrl)
                .headers(headers -> setProbeHeaders(headers, tenant, deviceToken))
                .exchangeToMono(response -> readVerdict(response, tenantId))
                .timeout(PROBE_TIMEOUT)
                .onErrorResume(failure -> refuseAfterFailure(tenantId, failure));
    }

    private void setProbeHeaders(HttpHeaders headers, PersonAuthTenant tenant, String deviceToken) {
        Map<String, String> gatewayHeaders = tenant.getGatewayHeaders();
        headers.setBearerAuth(deviceToken);
        gatewayHeaders.forEach(headers::set);
    }

    private Mono<Boolean> readVerdict(ClientResponse response, String tenantId) {
        HttpStatusCode status = response.statusCode();
        boolean accepted = status.isSameCodeAs(HttpStatus.OK);
        if (!accepted) {
            log.info("Tenant gateway refused the device token for tenant {} ({})", tenantId, status);
        }
        return response.releaseBody().thenReturn(accepted);
    }

    private Mono<Boolean> refuseAfterFailure(String tenantId, Throwable failure) {
        log.warn("Device token probe failed for tenant {}: {}", tenantId, failure.getClass().getSimpleName());
        return Mono.just(false);
    }
}
