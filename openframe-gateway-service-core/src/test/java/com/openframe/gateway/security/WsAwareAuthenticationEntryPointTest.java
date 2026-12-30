package com.openframe.gateway.security;

import com.nimbusds.jose.proc.BadJOSEException;
import com.openframe.gateway.audit.GatewayAudit;
import com.openframe.gateway.metrics.GatewayTrafficMetrics;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import reactor.test.publisher.PublisherProbe;

import java.util.List;

import static com.openframe.gateway.audit.GatewayAuditMocks.gatewayAudit;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Guards the observability contract for silently-rejected WS upgrades: an agent with an expired JWT
 * must produce a metric (tool + reason) and still receive the standard 401.
 */
class WsAwareAuthenticationEntryPointTest {

    private static final String MESH_PATH = "/ws/tools/agent/meshcentral-server/agent.ashx";

    private final GatewayTrafficMetrics metrics = mock(GatewayTrafficMetrics.class);
    private final GatewayAudit gatewayAudit = gatewayAudit();
    private final WsAwareAuthenticationEntryPoint entryPoint =
            new WsAwareAuthenticationEntryPoint(metrics, gatewayAudit);

    @Test
    void expiredTokenOnWsPath_countsExpiredToken_andStill401s() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get(MESH_PATH)
                        .header(HttpHeaders.UPGRADE, "websocket")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + unsignedJwt("agent_x")));

        entryPoint.commence(exchange, failedCheck("Jwt expired at 2026-07-01T22:56:55Z")).block();

        verify(metrics).recordUpgradeRejected("meshcentral-server", "expired_token");
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void noTokenOnWsPath_countsMissingToken() {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/ws/nats"));

        entryPoint.commence(exchange, oauthError("Not Authenticated")).block();

        verify(metrics).recordUpgradeRejected("nats", "missing_token");
    }

    @Test
    void badTokenOnWsPath_countsInvalidToken() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get(MESH_PATH)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer garbage"));
        PublisherProbe<Void> recorded = garbageIsRecorded(exchange, "Malformed token");

        entryPoint.commence(exchange, oauthError("Malformed token")).block();

        verify(metrics).recordUpgradeRejected("meshcentral-server", "invalid_token");
        assertThat(recorded.wasSubscribed()).isTrue();
    }

    @Test
    void plainHttpRequest_isNotCounted() {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/devices"));

        entryPoint.commence(exchange, oauthError("Jwt expired at 2026-07-01T22:56:55Z")).block();

        verifyNoInteractions(metrics);
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void commence_invalidTokenWithALowerCaseScheme_isRecordedWithThatToken() {
        // setup
        MockServerWebExchange exchange = exchangeWith("bearer garbage");
        PublisherProbe<Void> recorded = garbageIsRecorded(exchange, "Invalid signature");

        // execution
        entryPoint.commence(exchange, oauthError("Invalid signature")).block();

        // verifications
        assertThat(recorded.wasSubscribed()).isTrue();
    }

    @Test
    void commence_madeUpTokenWhoseErrorNamesAnExpiry_isRecorded() {
        // setup
        MockServerWebExchange exchange = exchangeWith("Bearer garbage");
        PublisherProbe<Void> recorded = garbageIsRecorded(exchange, "Invalid JWT header: expired");

        // execution
        entryPoint.commence(exchange, oauthError("Invalid JWT header: expired")).block();

        // verifications
        assertThat(recorded.wasSubscribed()).isTrue();
    }

    @Test
    void commence_signedTokenFailsACheckOtherThanTheExpiry_isRecorded() {
        // setup
        MockServerWebExchange exchange = exchangeWith("Bearer garbage");
        PublisherProbe<Void> recorded = garbageIsRecorded(exchange, "The iss claim is not valid");

        // execution
        entryPoint.commence(exchange, failedCheck("The iss claim is not valid")).block();

        // verifications
        assertThat(recorded.wasSubscribed()).isTrue();
    }

    @Test
    void commence_wrongSignature_isRecordedWithTheInnermostCause() {
        // setup
        MockServerWebExchange exchange = exchangeWith("Bearer garbage");
        BadJOSEException failedCheck = new BadJOSEException("Signed JWT rejected: Invalid signature");
        BadJwtException notValid = new BadJwtException("Failed to validate the token", failedCheck);
        InvalidBearerTokenException refusal = new InvalidBearerTokenException(notValid.getMessage(), notValid);
        PublisherProbe<Void> recorded = garbageIsRecorded(exchange, "Signed JWT rejected: Invalid signature");

        // execution
        entryPoint.commence(exchange, refusal).block();

        // verifications
        assertThat(recorded.wasSubscribed()).isTrue();
    }

    @Test
    void commence_revokedToken_isRecordedOnlyForItsOwner() {
        // setup
        MockServerWebExchange exchange = exchangeWith("Bearer token");
        Jwt token = Jwt.withTokenValue("token").header("alg", "RS256").subject("anna@acme.com").build();
        RevokedTokenException revoked = new RevokedTokenException(token, "The device is deleted");
        PublisherProbe<Void> recorded = PublisherProbe.empty();
        when(gatewayAudit.recordVerifiedTokenRefused(exchange.getRequest(), revoked)).thenReturn(recorded.mono());

        // execution
        entryPoint.commence(exchange, revoked).block();

        // verifications
        assertThat(recorded.wasSubscribed()).isTrue();
        verify(gatewayAudit, never())
                .recordInvalidTokenRefused(exchange.getRequest(), "token", "Token has been revoked");
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void commence_expiredToken_isNotRecorded() {
        // setup
        MockServerWebExchange exchange = exchangeWith("Bearer token");

        // execution
        entryPoint.commence(exchange, failedCheck("Jwt expired at 2026-07-01T22:56:55Z")).block();

        // verifications
        verifyNoInteractions(gatewayAudit);
    }

    @Test
    void commence_headerWithoutABearerToken_isNotRecorded() {
        // setup
        MockServerWebExchange exchange = exchangeWith("Basic dXNlcjpwYXNz");

        // execution
        entryPoint.commence(exchange, oauthError("Not Authenticated")).block();

        // verifications
        verifyNoInteractions(gatewayAudit);
    }

    private PublisherProbe<Void> garbageIsRecorded(MockServerWebExchange exchange, String failedCheck) {
        PublisherProbe<Void> recorded = PublisherProbe.empty();
        when(gatewayAudit.recordInvalidTokenRefused(exchange.getRequest(), "garbage", failedCheck))
                .thenReturn(recorded.mono());
        return recorded;
    }

    private static MockServerWebExchange exchangeWith(String authorization) {
        return MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/devices")
                .header(HttpHeaders.AUTHORIZATION, authorization));
    }

    private static OAuth2AuthenticationException oauthError(String description) {
        return new OAuth2AuthenticationException(new OAuth2Error("invalid_token", description, null), description);
    }

    private static InvalidBearerTokenException failedCheck(String description) {
        List<OAuth2Error> errors = List.of(new OAuth2Error("invalid_token", description, null));
        return new InvalidBearerTokenException(description, new JwtValidationException(description, errors));
    }

    // Unsecured JWT (alg=none) — the entry point reads sub without verifying the signature.
    private static String unsignedJwt(String sub) {
        return Jwts.builder().setSubject(sub).compact();
    }
}
