package com.openframe.security.oauth.service.person;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.openframe.security.oauth.exception.person.PersonAuthRefusedException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;

class DeviceTokenProbeTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String GATEWAY_AUTHORITY = "openframe-gateway.tenant-1.svc.cluster.local:8100";
    private static final String DEVICE_TOKEN = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJkZXZpY2UifQ.c2lnbmF0dXJl";
    private static final String X_TENANT_ID = "X-Tenant-Id";
    private static final String X_TENANT_NS = "X-Tenant-Ns";
    private static final String X_SHARED_DOMAIN = "X-Shared-Domain";

    private final ListAppender<ILoggingEvent> logAppender = new ListAppender<>();
    private final Logger probeLogger = (Logger) LoggerFactory.getLogger(DeviceTokenProbe.class);
    private PersonAuthTenant tenant;

    @BeforeEach
    void setUp() {
        logAppender.start();
        probeLogger.addAppender(logAppender);
        Map<String, String> gatewayHeaders = new LinkedHashMap<>();
        gatewayHeaders.put(X_TENANT_ID, TENANT_ID);
        gatewayHeaders.put(X_TENANT_NS, "tenant-1-ns");
        gatewayHeaders.put(X_SHARED_DOMAIN, "dev");
        tenant = PersonAuthTenant.builder()
                .tenantId(TENANT_ID)
                .gatewayAuthority(GATEWAY_AUTHORITY)
                .gatewayHeaders(gatewayHeaders)
                .build();
    }

    @AfterEach
    void detachAppender() {
        probeLogger.detachAppender(logAppender);
    }

    @Test
    void isAccepted_tenantGatewayAnswersOk_true() {
        // setup
        StubUpstream tenantGateway = StubUpstream.answering(HttpStatus.OK);
        DeviceTokenProbe deviceTokenProbe = new DeviceTokenProbe(tenantGateway.webClientBuilder());

        // execution
        Mono<Boolean> accepted = deviceTokenProbe.isAccepted(tenant, DEVICE_TOKEN);

        // verifications
        StepVerifier.create(accepted)
                .expectNext(true)
                .verifyComplete();
    }

    @ParameterizedTest
    @ValueSource(strings = {"CREATED", "NO_CONTENT", "MOVED_PERMANENTLY", "BAD_REQUEST", "UNAUTHORIZED", "FORBIDDEN",
            "NOT_FOUND"})
    void isAccepted_tenantGatewayAnswersAnotherStatus_false(HttpStatus status) {
        // setup
        StubUpstream tenantGateway = StubUpstream.answering(status);
        DeviceTokenProbe deviceTokenProbe = new DeviceTokenProbe(tenantGateway.webClientBuilder());

        // execution
        Mono<Boolean> accepted = deviceTokenProbe.isAccepted(tenant, DEVICE_TOKEN);

        // verifications
        StepVerifier.create(accepted)
                .expectNext(false)
                .verifyComplete();
    }

    @ParameterizedTest
    @ValueSource(strings = {"INTERNAL_SERVER_ERROR", "BAD_GATEWAY", "SERVICE_UNAVAILABLE", "GATEWAY_TIMEOUT"})
    void isAccepted_tenantGatewayFails_upstreamUnreachable(HttpStatus status) {
        // setup
        StubUpstream tenantGateway = StubUpstream.answering(status);
        DeviceTokenProbe deviceTokenProbe = new DeviceTokenProbe(tenantGateway.webClientBuilder());

        // execution
        Mono<Boolean> accepted = deviceTokenProbe.isAccepted(tenant, DEVICE_TOKEN);

        // verifications
        StepVerifier.create(accepted)
                .expectErrorSatisfies(DeviceTokenProbeTest::assertUpstreamUnreachable)
                .verify();
    }

    @Test
    void isAccepted_tenantOfTheHost_probesItsGatewayWithTheDeviceTokenAndTheTenantHeadersOnly() {
        // setup
        StubUpstream tenantGateway = StubUpstream.answering(HttpStatus.OK);
        DeviceTokenProbe deviceTokenProbe = new DeviceTokenProbe(tenantGateway.webClientBuilder());

        // execution
        deviceTokenProbe.isAccepted(tenant, DEVICE_TOKEN).block();

        // verifications
        assertThat(tenantGateway.sentMethod()).isEqualTo(HttpMethod.GET);
        assertThat(tenantGateway.sentUrl())
                .hasToString("http://openframe-gateway.tenant-1.svc.cluster.local:8100/internal/authz/probe");
        assertThat(tenantGateway.sentHeaders()).containsOnly(
                entry(AUTHORIZATION, "Bearer " + DEVICE_TOKEN),
                entry(X_TENANT_ID, TENANT_ID),
                entry(X_TENANT_NS, "tenant-1-ns"),
                entry(X_SHARED_DOMAIN, "dev"));
    }

    @Test
    void isAccepted_tenantGatewayUnreachable_upstreamUnreachable() {
        // setup
        StubUpstream tenantGateway = StubUpstream.unreachable();
        DeviceTokenProbe deviceTokenProbe = new DeviceTokenProbe(tenantGateway.webClientBuilder());

        // execution
        Mono<Boolean> accepted = deviceTokenProbe.isAccepted(tenant, DEVICE_TOKEN);

        // verifications
        StepVerifier.create(accepted)
                .expectErrorSatisfies(DeviceTokenProbeTest::assertUpstreamUnreachable)
                .verify();
    }

    @Test
    void isAccepted_tenantGatewayNeverAnswers_upstreamUnreachableAfterFiveSeconds() {
        // setup
        StubUpstream tenantGateway = StubUpstream.silent();
        DeviceTokenProbe deviceTokenProbe = new DeviceTokenProbe(tenantGateway.webClientBuilder());

        // execution
        StepVerifier.FirstStep<Boolean> accepted =
                StepVerifier.withVirtualTime(() -> deviceTokenProbe.isAccepted(tenant, DEVICE_TOKEN));

        // verifications
        accepted.expectSubscription()
                .expectNoEvent(Duration.ofMillis(4900))
                .thenAwait(Duration.ofMillis(200))
                .expectErrorSatisfies(DeviceTokenProbeTest::assertUpstreamUnreachable)
                .verify();
    }

    @Test
    void isAccepted_tenantGatewayRefuses_logsTheMspAndTheStatusOnly() {
        // setup
        StubUpstream tenantGateway = StubUpstream.answering(HttpStatus.UNAUTHORIZED);
        DeviceTokenProbe deviceTokenProbe = new DeviceTokenProbe(tenantGateway.webClientBuilder());

        // execution
        deviceTokenProbe.isAccepted(tenant, DEVICE_TOKEN).block();

        // verifications
        assertThat(logAppender.list)
                .extracting(ILoggingEvent::getLevel, ILoggingEvent::getFormattedMessage)
                .containsExactly(tuple(Level.INFO,
                        "Tenant gateway refused the device token for tenant tenant-1 (401 UNAUTHORIZED)"));
    }

    @Test
    void isAccepted_tenantGatewayUnreachable_logsTheFailureWithoutTheToken() {
        // setup
        StubUpstream tenantGateway = StubUpstream.unreachable();
        DeviceTokenProbe deviceTokenProbe = new DeviceTokenProbe(tenantGateway.webClientBuilder());

        // execution
        deviceTokenProbe.isAccepted(tenant, DEVICE_TOKEN).onErrorComplete().block();

        // verifications
        assertThat(logAppender.list)
                .extracting(ILoggingEvent::getLevel, ILoggingEvent::getFormattedMessage)
                .containsExactly(tuple(Level.WARN,
                        "Device token probe failed for tenant tenant-1: WebClientRequestException"));
    }

    @Test
    void isAccepted_tenantGatewayFails_logsTheFailureNotARefusal() {
        // setup
        StubUpstream tenantGateway = StubUpstream.answering(HttpStatus.SERVICE_UNAVAILABLE);
        DeviceTokenProbe deviceTokenProbe = new DeviceTokenProbe(tenantGateway.webClientBuilder());

        // execution
        deviceTokenProbe.isAccepted(tenant, DEVICE_TOKEN).onErrorComplete().block();

        // verifications
        assertThat(logAppender.list)
                .extracting(ILoggingEvent::getLevel, ILoggingEvent::getFormattedMessage)
                .containsExactly(tuple(Level.WARN,
                        "Device token probe failed for tenant tenant-1: ServiceUnavailable"));
    }

    private static void assertUpstreamUnreachable(Throwable failure) {
        assertThat(failure)
                .isInstanceOf(PersonAuthRefusedException.class)
                .extracting(PersonAuthRefusedException.class::cast)
                .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode)
                .containsExactly(HttpStatus.SERVICE_UNAVAILABLE, "UPSTREAM_UNREACHABLE");
    }
}
