package com.openframe.security.authentication;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthPrincipalFactoryTest {

    private static final String MACHINE_ID = "machine-1";
    private static final String PERSON_ID = "profile-1";
    private static final String SESSION_ID = "session-1";

    @Mock private ObjectProvider<SignedInPersonSource> signedInPersonSourceProvider;
    @Mock private SignedInPersonSource signedInPersonSource;

    @Captor private ArgumentCaptor<AuthPrincipal> agentCaptor;

    @InjectMocks private AuthPrincipalFactory factory;

    @Test
    void fromJwt_deviceTokenAndSomebodySignedIn_principalCarriesThePersonAndTheSession() {
        // setup
        when(signedInPersonSourceProvider.getIfAvailable()).thenReturn(signedInPersonSource);
        when(signedInPersonSource.signedInFor(any(AuthPrincipal.class)))
                .thenReturn(SignedInPerson.of(PERSON_ID, SESSION_ID));

        // execution
        AuthPrincipal principal = factory.fromJwt(deviceToken());

        // verifications
        assertThat(principal)
                .extracting(AuthPrincipal::getMachineId, AuthPrincipal::getActorType, AuthPrincipal::getPersonId,
                        AuthPrincipal::getPersonSessionId)
                .containsExactly(MACHINE_ID, ActorType.AGENT, PERSON_ID, SESSION_ID);
    }

    @Test
    void fromJwt_deviceToken_sourceAskedForThatDevice() {
        // setup
        when(signedInPersonSourceProvider.getIfAvailable()).thenReturn(signedInPersonSource);
        when(signedInPersonSource.signedInFor(any(AuthPrincipal.class))).thenReturn(SignedInPerson.nobody());

        // execution
        factory.fromJwt(deviceToken());

        // verifications
        verify(signedInPersonSource).signedInFor(agentCaptor.capture());
        assertThat(agentCaptor.getValue())
                .extracting(AuthPrincipal::getMachineId, AuthPrincipal::getActorType)
                .containsExactly(MACHINE_ID, ActorType.AGENT);
    }

    @Test
    void fromJwt_deviceTokenAndNobodySignedIn_principalWithoutAPerson() {
        // setup
        when(signedInPersonSourceProvider.getIfAvailable()).thenReturn(signedInPersonSource);
        when(signedInPersonSource.signedInFor(any(AuthPrincipal.class))).thenReturn(SignedInPerson.nobody());

        // execution
        AuthPrincipal principal = factory.fromJwt(deviceToken());

        // verifications
        assertThat(principal)
                .extracting(AuthPrincipal::getMachineId, AuthPrincipal::getPersonId,
                        AuthPrincipal::getPersonSessionId)
                .containsExactly(MACHINE_ID, null, null);
    }

    @Test
    void fromJwt_deviceTokenAndNoSourceInThisService_principalWithoutAPerson() {
        // setup
        when(signedInPersonSourceProvider.getIfAvailable()).thenReturn(null);

        // execution
        AuthPrincipal principal = factory.fromJwt(deviceToken());

        // verifications
        assertThat(principal)
                .extracting(AuthPrincipal::getMachineId, AuthPrincipal::getPersonId,
                        AuthPrincipal::getPersonSessionId)
                .containsExactly(MACHINE_ID, null, null);
    }

    @Test
    void fromJwt_staffToken_sourceNeverAskedAndNoPerson() {
        // setup
        Jwt staffToken = Jwt.withTokenValue("staff-token")
                .header("alg", "RS256")
                .subject("anna@acme.example")
                .claim("userId", "user-1")
                .claim("roles", List.of("ADMIN"))
                .build();

        // execution
        AuthPrincipal principal = factory.fromJwt(staffToken);

        // verifications
        assertThat(principal)
                .extracting(AuthPrincipal::getId, AuthPrincipal::getActorType, AuthPrincipal::getPersonId)
                .containsExactly("user-1", ActorType.ADMIN, null);
        verifyNoInteractions(signedInPersonSourceProvider, signedInPersonSource);
    }

    @Test
    void fromJwt_sourceCannotReadWhoIsSignedIn_failurePassedOnNotTurnedIntoNobody() {
        // setup
        when(signedInPersonSourceProvider.getIfAvailable()).thenReturn(signedInPersonSource);
        when(signedInPersonSource.signedInFor(any(AuthPrincipal.class)))
                .thenThrow(new IllegalStateException("the session store is down"));
        Jwt deviceToken = deviceToken();

        // execution
        IllegalStateException failure = assertThrows(IllegalStateException.class, () -> factory.fromJwt(deviceToken));

        // verifications
        assertThat(failure.getMessage()).isEqualTo("the session store is down");
    }

    @Test
    void fromJwt_personTokenInTheBearerPosition_refusedAsToday() {
        // setup
        Jwt personToken = Jwt.withTokenValue("person-token")
                .header("alg", "RS256")
                .subject("account-1")
                .claim("token_use", "client-person")
                .build();

        // execution
        BadCredentialsException refusal =
                assertThrows(BadCredentialsException.class, () -> factory.fromJwt(personToken));

        // verifications
        assertThat(refusal.getMessage()).isEqualTo("A person token is not an access token");
        verifyNoInteractions(signedInPersonSourceProvider, signedInPersonSource);
    }

    @Test
    void withoutSignIn_deviceToken_principalWithoutAPerson() {
        // setup
        AuthPrincipalFactory withoutSignIn = AuthPrincipalFactory.withoutSignIn();

        // execution
        AuthPrincipal principal = withoutSignIn.fromJwt(deviceToken());

        // verifications
        assertThat(principal)
                .extracting(AuthPrincipal::getMachineId, AuthPrincipal::getPersonId,
                        AuthPrincipal::getPersonSessionId)
                .containsExactly(MACHINE_ID, null, null);
    }

    @Test
    void withSignedInPerson_devicePrincipalBuiltOutsideARequestFilterAndSomebodySignedIn_copyCarriesThePerson() {
        // setup
        AuthPrincipal device = AuthPrincipal.builder().machineId(MACHINE_ID).actorType(ActorType.AGENT).build();
        when(signedInPersonSourceProvider.getIfAvailable()).thenReturn(signedInPersonSource);
        when(signedInPersonSource.signedInFor(device)).thenReturn(SignedInPerson.of(PERSON_ID, SESSION_ID));

        // execution
        AuthPrincipal signedIn = factory.withSignedInPerson(device);

        // verifications
        assertThat(signedIn)
                .extracting(AuthPrincipal::getMachineId, AuthPrincipal::getActorType, AuthPrincipal::getPersonId,
                        AuthPrincipal::getPersonSessionId)
                .containsExactly(MACHINE_ID, ActorType.AGENT, PERSON_ID, SESSION_ID);
    }

    @Test
    void withSignedInPerson_devicePrincipalAndNoSourceInThisService_principalWithoutAPerson() {
        // setup
        AuthPrincipal device = AuthPrincipal.builder().machineId(MACHINE_ID).actorType(ActorType.AGENT).build();
        when(signedInPersonSourceProvider.getIfAvailable()).thenReturn(null);

        // execution
        AuthPrincipal stillNobody = factory.withSignedInPerson(device);

        // verifications
        assertThat(stillNobody)
                .extracting(AuthPrincipal::getMachineId, AuthPrincipal::getPersonId,
                        AuthPrincipal::getPersonSessionId)
                .containsExactly(MACHINE_ID, null, null);
    }

    @Test
    void withSignedInPerson_staffPrincipal_sameObjectAndSourceNeverAsked() {
        // setup
        AuthPrincipal staff = AuthPrincipal.builder().id("user-1").actorType(ActorType.ADMIN).build();

        // execution
        AuthPrincipal answered = factory.withSignedInPerson(staff);

        // verifications
        assertThat(answered).isSameAs(staff);
        verifyNoInteractions(signedInPersonSourceProvider, signedInPersonSource);
    }

    @Test
    void withSignedInPerson_devicePrincipalThatAlreadyCarriesAPerson_answerOfTheSourceReplacesIt() {
        // setup
        AuthPrincipal forged = AuthPrincipal.builder()
                .machineId(MACHINE_ID)
                .actorType(ActorType.AGENT)
                .personId("profile-forged")
                .personSessionId("session-forged")
                .build();
        when(signedInPersonSourceProvider.getIfAvailable()).thenReturn(signedInPersonSource);
        when(signedInPersonSource.signedInFor(forged)).thenReturn(SignedInPerson.nobody());

        // execution
        AuthPrincipal answered = factory.withSignedInPerson(forged);

        // verifications
        assertThat(answered)
                .extracting(AuthPrincipal::getMachineId, AuthPrincipal::getPersonId,
                        AuthPrincipal::getPersonSessionId)
                .containsExactly(MACHINE_ID, null, null);
    }

    private static Jwt deviceToken() {
        return Jwt.withTokenValue("device-token")
                .header("alg", "RS256")
                .subject(MACHINE_ID)
                .claim("machine_id", MACHINE_ID)
                .claim("roles", List.of("AGENT"))
                .build();
    }
}
