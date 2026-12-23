package com.openframe.security.oauth.service.person;

import com.openframe.security.oauth.config.ConditionalOnPersonAuth;
import com.openframe.security.oauth.exception.person.PersonAuthRefusal;
import com.openframe.security.oauth.exception.person.PersonAuthRefusedException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import static com.openframe.security.oauth.exception.person.PersonAuthRefusal.DEVICE_TOKEN_REQUIRED;
import static com.openframe.security.oauth.exception.person.PersonAuthRefusal.UNKNOWN_ADDRESS;
import static org.springframework.http.HttpHeaders.HOST;
import static org.springframework.util.StringUtils.hasText;

@Service
@RequiredArgsConstructor
@ConditionalOnPersonAuth
public class DeviceTokenCheck {

    private static final char PORT_SEPARATOR = ':';
    private static final int NOT_FOUND = -1;
    private static final int HOST_START = 0;

    private final DeviceBearerParser deviceBearerParser;
    private final PersonAuthTenantDirectory personAuthTenantDirectory;
    private final DeviceTokenProbe deviceTokenProbe;
    private final DeviceTokenClaimsRule deviceTokenClaimsRule;

    public Mono<CheckedDevice> check(ServerHttpRequest request) {
        HttpHeaders headers = request.getHeaders();
        return Mono.fromSupplier(() -> deviceBearerParser.parse(headers))
                .flatMap(deviceToken -> checkAtTenantOfHost(headers, deviceToken));
    }

    private Mono<CheckedDevice> checkAtTenantOfHost(HttpHeaders headers, String deviceToken) {
        return findTenantOfHost(headers)
                .flatMap(tenant -> checkAtTenant(tenant, deviceToken));
    }

    private Mono<PersonAuthTenant> findTenantOfHost(HttpHeaders headers) {
        String hostHeader = headers.getFirst(HOST);
        if (!hasText(hostHeader)) {
            return refused(UNKNOWN_ADDRESS);
        }
        String host = withoutPort(hostHeader);
        Mono<PersonAuthTenant> unknownAddress = refused(UNKNOWN_ADDRESS);
        return personAuthTenantDirectory.findByHost(host)
                .switchIfEmpty(unknownAddress);
    }

    private Mono<CheckedDevice> checkAtTenant(PersonAuthTenant tenant, String deviceToken) {
        Mono<Boolean> deviceTokenRequired = refused(DEVICE_TOKEN_REQUIRED);
        return deviceTokenProbe.isAccepted(tenant, deviceToken)
                .filter(Boolean.TRUE::equals)
                .switchIfEmpty(deviceTokenRequired)
                .map(accepted -> readDevice(tenant, deviceToken));
    }

    private CheckedDevice readDevice(PersonAuthTenant tenant, String deviceToken) {
        String tenantId = tenant.getTenantId();
        String machineId = deviceTokenClaimsRule.machineIdOf(deviceToken, tenantId);
        return new CheckedDevice(tenantId, machineId);
    }

    private static String withoutPort(String hostHeader) {
        int portStart = hostHeader.indexOf(PORT_SEPARATOR);
        return portStart == NOT_FOUND ? hostHeader : hostHeader.substring(HOST_START, portStart);
    }

    private static <T> Mono<T> refused(PersonAuthRefusal refusal) {
        return Mono.error(() -> PersonAuthRefusedException.of(refusal));
    }
}
