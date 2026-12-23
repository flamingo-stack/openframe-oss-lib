package com.openframe.security.authentication;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AuthPrincipalPersonTest {

    private static final String MACHINE_ID = "machine-1";
    private static final String PERSON_ID = "profile-1";
    private static final String SESSION_ID = "session-1";

    @Test
    void fromJwt_deviceTokenThatCarriesPersonLookingClaims_personNeverTakenFromTheToken() {
        // setup
        Jwt deviceToken = Jwt.withTokenValue("device-token")
                .header("alg", "RS256")
                .subject(MACHINE_ID)
                .claim("machine_id", MACHINE_ID)
                .claim("roles", List.of("AGENT"))
                .claim("person_id", PERSON_ID)
                .claim("personId", PERSON_ID)
                .claim("personSessionId", SESSION_ID)
                .claim("sid", SESSION_ID)
                .build();

        // execution
        AuthPrincipal principal = AuthPrincipal.fromJwt(deviceToken);

        // verifications
        assertThat(principal)
                .extracting(AuthPrincipal::getPersonId, AuthPrincipal::getPersonSessionId)
                .containsExactly(null, null);
    }

    @Test
    void withSignedInPerson_somebody_copyCarriesPersonAndSessionBesideEverythingElse() {
        // setup
        AuthPrincipal device = AuthPrincipal.builder()
                .id("agent-1")
                .machineId(MACHINE_ID)
                .tenantId("acme")
                .roles(List.of("AGENT"))
                .actorType(ActorType.AGENT)
                .build();
        SignedInPerson person = SignedInPerson.of(PERSON_ID, SESSION_ID);

        // execution
        AuthPrincipal signedIn = device.withSignedInPerson(person);

        // verifications
        assertThat(signedIn)
                .extracting(AuthPrincipal::getId, AuthPrincipal::getMachineId, AuthPrincipal::getTenantId,
                        AuthPrincipal::getRoles, AuthPrincipal::getActorType, AuthPrincipal::getPersonId,
                        AuthPrincipal::getPersonSessionId)
                .containsExactly("agent-1", MACHINE_ID, "acme", List.of("AGENT"), ActorType.AGENT, PERSON_ID,
                        SESSION_ID);
        assertThat(device.getPersonId()).isNull();
    }

    @Test
    void withSignedInPerson_nobody_principalWithoutAPerson() {
        // setup
        AuthPrincipal device = AuthPrincipal.builder().machineId(MACHINE_ID).actorType(ActorType.AGENT).build();

        // execution
        AuthPrincipal stillNobody = device.withSignedInPerson(SignedInPerson.nobody());

        // verifications
        assertThat(stillNobody)
                .extracting(AuthPrincipal::getMachineId, AuthPrincipal::getPersonId,
                        AuthPrincipal::getPersonSessionId)
                .containsExactly(MACHINE_ID, null, null);
    }

    @Test
    void toString_principalOfASignedInPerson_personAndSessionNotShown() {
        // setup
        AuthPrincipal signedIn = AuthPrincipal.builder()
                .machineId(MACHINE_ID)
                .actorType(ActorType.AGENT)
                .personId(PERSON_ID)
                .personSessionId(SESSION_ID)
                .build();

        // execution
        String text = signedIn.toString();

        // verifications
        assertThat(text).contains(MACHINE_ID).doesNotContain(PERSON_ID, SESSION_ID);
    }
}
