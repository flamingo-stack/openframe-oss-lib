package com.openframe.security.oauth.service.person;

import com.openframe.security.oauth.exception.person.PersonAuthRefusal;
import com.openframe.security.oauth.exception.person.PersonAuthRefusedException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static org.springframework.http.HttpHeaders.HOST;

@ExtendWith(MockitoExtension.class)
class DeviceTokenCheckTest {

    private static final String TENANT_HOST = "acme.example.com";
    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String DEVICE_TOKEN = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJkZXZpY2UifQ.c2lnbmF0dXJl";

    @Mock
    private DeviceBearerParser deviceBearerParser;
    @Mock
    private PersonAuthTenantDirectory personAuthTenantDirectory;
    @Mock
    private DeviceTokenProbe deviceTokenProbe;
    @Mock
    private DeviceTokenClaimsRule deviceTokenClaimsRule;

    @InjectMocks
    private DeviceTokenCheck deviceTokenCheck;

    private PersonAuthTenant tenant;
    private ServerHttpRequest request;
    private HttpHeaders headers;

    @BeforeEach
    void setUp() {
        tenant = PersonAuthTenant.builder()
                .tenantId(TENANT_ID)
                .gatewayAuthority("openframe-gateway.tenant-1.svc.cluster.local:8100")
                .gatewayHeaders(Map.of("X-Tenant-Id", TENANT_ID))
                .build();
        request = MockServerHttpRequest.post("https://acme.example.com/person-auth/sign-in")
                .header(HOST, TENANT_HOST)
                .header(AUTHORIZATION, "Bearer " + DEVICE_TOKEN)
                .build();
        headers = request.getHeaders();
    }

    @Test
    void check_deviceTokenOfTheHostsMsp_deviceWithTheMspAndTheMachineOfTheToken() {
        // setup
        when(deviceBearerParser.parse(headers)).thenReturn(DEVICE_TOKEN);
        when(personAuthTenantDirectory.findByHost(TENANT_HOST)).thenReturn(Mono.just(tenant));
        when(deviceTokenProbe.isAccepted(tenant, DEVICE_TOKEN)).thenReturn(Mono.just(true));
        when(deviceTokenClaimsRule.machineIdOf(DEVICE_TOKEN, TENANT_ID)).thenReturn(MACHINE_ID);

        // execution
        Mono<CheckedDevice> checked = deviceTokenCheck.check(request);

        // verifications
        StepVerifier.create(checked)
                .expectNext(new CheckedDevice(TENANT_ID, MACHINE_ID))
                .verifyComplete();
    }

    @Test
    void check_hostWithAPort_looksUpTheHostWithoutThePort() {
        // setup
        ServerHttpRequest requestWithPort = MockServerHttpRequest.post("https://acme.example.com/person-auth/sign-in")
                .header(HOST, TENANT_HOST + ":443")
                .header(AUTHORIZATION, "Bearer " + DEVICE_TOKEN)
                .build();
        HttpHeaders headersWithPort = requestWithPort.getHeaders();
        when(deviceBearerParser.parse(headersWithPort)).thenReturn(DEVICE_TOKEN);
        when(personAuthTenantDirectory.findByHost(TENANT_HOST)).thenReturn(Mono.just(tenant));
        when(deviceTokenProbe.isAccepted(tenant, DEVICE_TOKEN)).thenReturn(Mono.just(true));
        when(deviceTokenClaimsRule.machineIdOf(DEVICE_TOKEN, TENANT_ID)).thenReturn(MACHINE_ID);

        // execution
        deviceTokenCheck.check(requestWithPort).block();

        // verifications
        verify(personAuthTenantDirectory).findByHost(TENANT_HOST);
    }

    @Test
    void check_bearerRefused_refusedBeforeTheMspTheProbeAndTheClaimsAreAsked() {
        // setup
        PersonAuthRefusedException refused = PersonAuthRefusedException.of(PersonAuthRefusal.DEVICE_TOKEN_REQUIRED);
        when(deviceBearerParser.parse(headers)).thenThrow(refused);

        // execution
        Mono<CheckedDevice> checked = deviceTokenCheck.check(request);

        // verifications
        StepVerifier.create(checked)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode)
                        .containsExactly(HttpStatus.UNAUTHORIZED, "DEVICE_TOKEN_REQUIRED"))
                .verify();
        verifyNoInteractions(personAuthTenantDirectory, deviceTokenProbe, deviceTokenClaimsRule);
    }

    @Test
    void check_noHostHeader_unknownAddressWithoutALookup() {
        // setup
        ServerHttpRequest requestWithoutHost = MockServerHttpRequest.post("/person-auth/sign-in")
                .header(AUTHORIZATION, "Bearer " + DEVICE_TOKEN)
                .build();
        HttpHeaders headersWithoutHost = requestWithoutHost.getHeaders();
        when(deviceBearerParser.parse(headersWithoutHost)).thenReturn(DEVICE_TOKEN);

        // execution
        Mono<CheckedDevice> checked = deviceTokenCheck.check(requestWithoutHost);

        // verifications
        StepVerifier.create(checked)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode)
                        .containsExactly(HttpStatus.NOT_FOUND, "UNKNOWN_ADDRESS"))
                .verify();
        verifyNoInteractions(personAuthTenantDirectory, deviceTokenProbe, deviceTokenClaimsRule);
    }

    @Test
    void check_unknownHost_unknownAddressWithoutAskingTheProbe() {
        // setup
        PersonAuthRefusedException unknown = PersonAuthRefusedException.of(PersonAuthRefusal.UNKNOWN_ADDRESS);
        when(deviceBearerParser.parse(headers)).thenReturn(DEVICE_TOKEN);
        when(personAuthTenantDirectory.findByHost(TENANT_HOST)).thenReturn(Mono.error(unknown));

        // execution
        Mono<CheckedDevice> checked = deviceTokenCheck.check(request);

        // verifications
        StepVerifier.create(checked)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode)
                        .containsExactly(HttpStatus.NOT_FOUND, "UNKNOWN_ADDRESS"))
                .verify();
        verifyNoInteractions(deviceTokenProbe, deviceTokenClaimsRule);
    }

    @Test
    void check_directoryAnswersNothing_unknownAddressWithoutAskingTheProbe() {
        // setup
        when(deviceBearerParser.parse(headers)).thenReturn(DEVICE_TOKEN);
        when(personAuthTenantDirectory.findByHost(TENANT_HOST)).thenReturn(Mono.empty());

        // execution
        Mono<CheckedDevice> checked = deviceTokenCheck.check(request);

        // verifications
        StepVerifier.create(checked)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode)
                        .containsExactly(HttpStatus.NOT_FOUND, "UNKNOWN_ADDRESS"))
                .verify();
        verifyNoInteractions(deviceTokenProbe, deviceTokenClaimsRule);
    }

    @Test
    void check_blockedMsp_mspBlockedWithoutAskingTheProbe() {
        // setup
        PersonAuthRefusedException blocked = PersonAuthRefusedException.of(PersonAuthRefusal.MSP_BLOCKED);
        when(deviceBearerParser.parse(headers)).thenReturn(DEVICE_TOKEN);
        when(personAuthTenantDirectory.findByHost(TENANT_HOST)).thenReturn(Mono.error(blocked));

        // execution
        Mono<CheckedDevice> checked = deviceTokenCheck.check(request);

        // verifications
        StepVerifier.create(checked)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode)
                        .containsExactly(HttpStatus.FORBIDDEN, "MSP_BLOCKED"))
                .verify();
        verifyNoInteractions(deviceTokenProbe, deviceTokenClaimsRule);
    }

    @Test
    void check_tenantGatewayDoesNotAcceptTheToken_deviceTokenRequiredWithoutReadingTheClaims() {
        // setup
        when(deviceBearerParser.parse(headers)).thenReturn(DEVICE_TOKEN);
        when(personAuthTenantDirectory.findByHost(TENANT_HOST)).thenReturn(Mono.just(tenant));
        when(deviceTokenProbe.isAccepted(tenant, DEVICE_TOKEN)).thenReturn(Mono.just(false));

        // execution
        Mono<CheckedDevice> checked = deviceTokenCheck.check(request);

        // verifications
        StepVerifier.create(checked)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode)
                        .containsExactly(HttpStatus.UNAUTHORIZED, "DEVICE_TOKEN_REQUIRED"))
                .verify();
        verifyNoInteractions(deviceTokenClaimsRule);
    }

    @Test
    void check_tenantGatewayCannotBeAsked_upstreamUnreachableWithoutReadingTheClaims() {
        // setup
        PersonAuthRefusedException unreachable = PersonAuthRefusedException.of(PersonAuthRefusal.UPSTREAM_UNREACHABLE);
        when(deviceBearerParser.parse(headers)).thenReturn(DEVICE_TOKEN);
        when(personAuthTenantDirectory.findByHost(TENANT_HOST)).thenReturn(Mono.just(tenant));
        when(deviceTokenProbe.isAccepted(tenant, DEVICE_TOKEN)).thenReturn(Mono.error(unreachable));

        // execution
        Mono<CheckedDevice> checked = deviceTokenCheck.check(request);

        // verifications
        StepVerifier.create(checked)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode)
                        .containsExactly(HttpStatus.SERVICE_UNAVAILABLE, "UPSTREAM_UNREACHABLE"))
                .verify();
        verifyNoInteractions(deviceTokenClaimsRule);
    }

    @Test
    void check_claimsAreNotADeviceTokenOfTheMsp_deviceTokenRequired() {
        // setup
        PersonAuthRefusedException refused = PersonAuthRefusedException.of(PersonAuthRefusal.DEVICE_TOKEN_REQUIRED);
        when(deviceBearerParser.parse(headers)).thenReturn(DEVICE_TOKEN);
        when(personAuthTenantDirectory.findByHost(TENANT_HOST)).thenReturn(Mono.just(tenant));
        when(deviceTokenProbe.isAccepted(tenant, DEVICE_TOKEN)).thenReturn(Mono.just(true));
        when(deviceTokenClaimsRule.machineIdOf(DEVICE_TOKEN, TENANT_ID)).thenThrow(refused);

        // execution
        Mono<CheckedDevice> checked = deviceTokenCheck.check(request);

        // verifications
        StepVerifier.create(checked)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode)
                        .containsExactly(HttpStatus.UNAUTHORIZED, "DEVICE_TOKEN_REQUIRED"))
                .verify();
    }
}
