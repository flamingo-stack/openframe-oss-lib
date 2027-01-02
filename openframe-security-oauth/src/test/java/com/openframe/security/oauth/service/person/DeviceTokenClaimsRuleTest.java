package com.openframe.security.oauth.service.person;

import com.nimbusds.jose.util.JSONObjectUtils;
import com.openframe.security.oauth.exception.person.PersonAuthRefusedException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DeviceTokenClaimsRuleTest {

    private static final String DEVICE_ISSUER = "https://auth.openframe.com";
    private static final String STAFF_ISSUER = "https://shared.example.com/sas/tenant-1";
    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String SIGNATURE = "c2lnbmF0dXJl";

    private DeviceTokenClaimsRule deviceTokenClaimsRule;
    private Map<String, Object> claims;

    @BeforeEach
    void setUp() {
        deviceTokenClaimsRule = new DeviceTokenClaimsRule(DEVICE_ISSUER);
        claims = deviceClaims();
    }

    @Test
    void machineIdOf_deviceTokenOfTheSharedDeviceIssuer_machineIdOfTheToken() {
        // setup
        String deviceToken = tokenOf(claims);

        // execution
        String machineId = deviceTokenClaimsRule.machineIdOf(deviceToken, TENANT_ID);

        // verifications
        assertThat(machineId).isEqualTo(MACHINE_ID);
    }

    @Test
    void machineIdOf_deviceTokenOfTheMspsOwnDeviceIssuer_machineIdOfTheToken() {
        // setup
        claims.put("iss", DEVICE_ISSUER + "/" + TENANT_ID);
        String deviceToken = tokenOf(claims);

        // execution
        String machineId = deviceTokenClaimsRule.machineIdOf(deviceToken, TENANT_ID);

        // verifications
        assertThat(machineId).isEqualTo(MACHINE_ID);
    }

    @Test
    void machineIdOf_agentAmongSeveralRoles_machineIdOfTheToken() {
        // setup
        claims.put("roles", List.of("OTHER", "AGENT"));
        String deviceToken = tokenOf(claims);

        // execution
        String machineId = deviceTokenClaimsRule.machineIdOf(deviceToken, TENANT_ID);

        // verifications
        assertThat(machineId).isEqualTo(MACHINE_ID);
    }

    @Test
    void machineIdOf_anotherDeviceIssuerConfigured_acceptsTheConfiguredIssuer() {
        // setup
        DeviceTokenClaimsRule ruleOfAnotherIssuer = new DeviceTokenClaimsRule("https://agents.example.com");
        claims.put("iss", "https://agents.example.com/" + TENANT_ID);
        String deviceToken = tokenOf(claims);

        // execution
        String machineId = ruleOfAnotherIssuer.machineIdOf(deviceToken, TENANT_ID);

        // verifications
        assertThat(machineId).isEqualTo(MACHINE_ID);
    }

    @Test
    void machineIdOf_anotherDeviceIssuerConfigured_refusesTheDefaultIssuer() {
        // setup
        DeviceTokenClaimsRule ruleOfAnotherIssuer = new DeviceTokenClaimsRule("https://agents.example.com");
        String deviceToken = tokenOf(claims);

        // execution
        PersonAuthRefusedException refusal = assertThrows(PersonAuthRefusedException.class,
                () -> ruleOfAnotherIssuer.machineIdOf(deviceToken, TENANT_ID));

        // verifications
        assertThat(refusal)
                .hasMessage("DEVICE_TOKEN_REQUIRED")
                .extracting(PersonAuthRefusedException::getStatus)
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void machineIdOf_staffToken_refusesWithDeviceTokenRequired() {
        // setup
        Map<String, Object> staffClaims = new LinkedHashMap<>();
        staffClaims.put("iss", STAFF_ISSUER);
        staffClaims.put("sub", "admin@msp.example");
        staffClaims.put("tenant_id", TENANT_ID);
        staffClaims.put("userId", "user-1");
        staffClaims.put("roles", List.of("ADMIN"));
        String staffToken = tokenOf(staffClaims);

        // execution
        PersonAuthRefusedException refusal = assertThrows(PersonAuthRefusedException.class,
                () -> deviceTokenClaimsRule.machineIdOf(staffToken, TENANT_ID));

        // verifications
        assertThat(refusal)
                .hasMessage("DEVICE_TOKEN_REQUIRED")
                .extracting(PersonAuthRefusedException::getStatus)
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void machineIdOf_personToken_refusesWithDeviceTokenRequired() {
        // setup
        Map<String, Object> personClaims = new LinkedHashMap<>();
        personClaims.put("iss", STAFF_ISSUER);
        personClaims.put("sub", "account-1");
        personClaims.put("tenant_id", TENANT_ID);
        personClaims.put("token_use", "client-person");
        personClaims.put("sid", "session-1");
        personClaims.put("machine_id", MACHINE_ID);
        personClaims.put("person_id", "profile-1");
        String personToken = tokenOf(personClaims);

        // execution
        PersonAuthRefusedException refusal = assertThrows(PersonAuthRefusedException.class,
                () -> deviceTokenClaimsRule.machineIdOf(personToken, TENANT_ID));

        // verifications
        assertThat(refusal)
                .hasMessage("DEVICE_TOKEN_REQUIRED")
                .extracting(PersonAuthRefusedException::getStatus)
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("claimsThatAreNotADeviceTokenOfTheMsp")
    void machineIdOf_notADeviceTokenOfTheMsp_refusesWithDeviceTokenRequired(String reason, Map<String, Object> otherClaims) {
        // setup
        String token = tokenOf(otherClaims);

        // execution
        PersonAuthRefusedException refusal = assertThrows(PersonAuthRefusedException.class,
                () -> deviceTokenClaimsRule.machineIdOf(token, TENANT_ID));

        // verifications
        assertThat(refusal)
                .hasMessage("DEVICE_TOKEN_REQUIRED")
                .extracting(PersonAuthRefusedException::getStatus)
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "not-a-token",
            "aaa.bbb.ccc",
            "eyJhbGciOiJSUzI1NiJ9.bm90LWpzb24.c2lnbmF0dXJl",
            "eyJhbGciOiJSUzI1NiJ9.!!!.c2lnbmF0dXJl"
    })
    void machineIdOf_unreadableToken_refusesWithDeviceTokenRequired(String token) {
        // setup
        String unreadableToken = token;

        // execution
        PersonAuthRefusedException refusal = assertThrows(PersonAuthRefusedException.class,
                () -> deviceTokenClaimsRule.machineIdOf(unreadableToken, TENANT_ID));

        // verifications
        assertThat(refusal)
                .hasMessage("DEVICE_TOKEN_REQUIRED")
                .extracting(PersonAuthRefusedException::getStatus)
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    private static Map<String, Object> deviceClaims() {
        Map<String, Object> deviceClaims = new LinkedHashMap<>();
        deviceClaims.put("iss", DEVICE_ISSUER);
        deviceClaims.put("sub", "client-1");
        deviceClaims.put("machine_id", MACHINE_ID);
        deviceClaims.put("grant_type", "client_credentials");
        deviceClaims.put("roles", List.of("AGENT"));
        deviceClaims.put("iat", 1798056000L);
        deviceClaims.put("exp", 1798056900L);
        return deviceClaims;
    }

    private static Map<String, Object> deviceClaimsWith(String name, Object value) {
        Map<String, Object> changed = deviceClaims();
        changed.put(name, value);
        return changed;
    }

    private static Map<String, Object> deviceClaimsWithout(String name) {
        Map<String, Object> changed = deviceClaims();
        changed.remove(name);
        return changed;
    }

    private static String tokenOf(Map<String, Object> tokenClaims) {
        String header = base64Url("{\"alg\":\"RS256\",\"typ\":\"JWT\"}");
        String payload = base64Url(JSONObjectUtils.toJSONString(tokenClaims));
        return header + "." + payload + "." + SIGNATURE;
    }

    private static String base64Url(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static Stream<Arguments> claimsThatAreNotADeviceTokenOfTheMsp() {
        return Stream.of(
                Arguments.of("no issuer", deviceClaimsWithout("iss")),
                Arguments.of("foreign issuer", deviceClaimsWith("iss", "https://evil.example.com")),
                Arguments.of("staff issuer with device claims", deviceClaimsWith("iss", STAFF_ISSUER)),
                Arguments.of("device issuer of another MSP", deviceClaimsWith("iss", DEVICE_ISSUER + "/tenant-2")),
                Arguments.of("device issuer with a longer MSP id", deviceClaimsWith("iss", DEVICE_ISSUER + "/tenant-10")),
                Arguments.of("device issuer with a path below the MSP", deviceClaimsWith("iss", DEVICE_ISSUER + "/tenant-1/x")),
                Arguments.of("device issuer with a trailing slash", deviceClaimsWith("iss", DEVICE_ISSUER + "/")),
                Arguments.of("look-alike issuer host", deviceClaimsWith("iss", DEVICE_ISSUER + ".evil.example.com/tenant-1")),
                Arguments.of("device issuer in another case", deviceClaimsWith("iss", "HTTPS://AUTH.OPENFRAME.COM")),
                Arguments.of("no roles", deviceClaimsWithout("roles")),
                Arguments.of("empty roles", deviceClaimsWith("roles", List.of())),
                Arguments.of("roles without AGENT", deviceClaimsWith("roles", List.of("ADMIN"))),
                Arguments.of("role agent in lower case", deviceClaimsWith("roles", List.of("agent"))),
                Arguments.of("roles as one string", deviceClaimsWith("roles", "AGENT")),
                Arguments.of("no machine_id", deviceClaimsWithout("machine_id")),
                Arguments.of("empty machine_id", deviceClaimsWith("machine_id", "")),
                Arguments.of("blank machine_id", deviceClaimsWith("machine_id", " ")),
                Arguments.of("machine_id that is not a string", deviceClaimsWith("machine_id", 42)),
                Arguments.of("userId present", deviceClaimsWith("userId", "user-1")),
                Arguments.of("empty userId present", deviceClaimsWith("userId", "")),
                Arguments.of("token_use client-person", deviceClaimsWith("token_use", "client-person")),
                Arguments.of("token_use internal-service", deviceClaimsWith("token_use", "internal-service")),
                Arguments.of("empty token_use present", deviceClaimsWith("token_use", "")));
    }
}
