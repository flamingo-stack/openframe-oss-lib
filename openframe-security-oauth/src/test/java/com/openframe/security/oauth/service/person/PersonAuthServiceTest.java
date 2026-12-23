package com.openframe.security.oauth.service.person;

import com.openframe.security.oauth.dto.person.PersonSignInRequest;
import com.openframe.security.oauth.dto.person.PersonTokens;
import com.openframe.security.oauth.exception.person.PersonAuthRefusal;
import com.openframe.security.oauth.exception.person.PersonAuthRefusedException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PersonAuthServiceTest {

    private static final String REFRESH_TOKEN = "sent-refresh-token-value";

    @Mock
    private DeviceTokenCheck deviceTokenCheck;
    @Mock
    private PersonTokenClient personTokenClient;

    @InjectMocks
    private PersonAuthService personAuthService;

    private ServerHttpRequest request;
    private CheckedDevice device;
    private PersonSignInRequest credentials;
    private PersonTokens tokens;
    private PersonAuthRefusedException deviceRefused;

    @BeforeEach
    void setUp() {
        request = MockServerHttpRequest.post("https://acme.example.com/person-auth/sign-in").build();
        device = new CheckedDevice("tenant-1", "machine-1");
        credentials = new PersonSignInRequest();
        credentials.setAddress("pat@customer.example");
        credentials.setPassword("correct horse battery staple");
        tokens = new PersonTokens("person-token-value", "refresh-token-value", 900);
        deviceRefused = PersonAuthRefusedException.of(PersonAuthRefusal.DEVICE_TOKEN_REQUIRED);
    }

    @Test
    void signIn_deviceChecked_redeemsTheGrantForTheCheckedDevice() {
        // setup
        when(deviceTokenCheck.check(request)).thenReturn(Mono.just(device));
        when(personTokenClient.signIn(device, credentials, request)).thenReturn(Mono.just(tokens));

        // execution
        Mono<PersonTokens> signIn = personAuthService.signIn(credentials, request);

        // verifications
        StepVerifier.create(signIn)
                .expectNext(tokens)
                .verifyComplete();
    }

    @Test
    void signIn_deviceRefused_authServerNotAsked() {
        // setup
        when(deviceTokenCheck.check(request)).thenReturn(Mono.error(deviceRefused));

        // execution
        Mono<PersonTokens> signIn = personAuthService.signIn(credentials, request);

        // verifications
        StepVerifier.create(signIn)
                .expectErrorSatisfies(failure -> assertThat(failure).isSameAs(deviceRefused))
                .verify();
        verifyNoInteractions(personTokenClient);
    }

    @Test
    void refresh_deviceChecked_redeemsTheRefreshForTheCheckedDevice() {
        // setup
        when(deviceTokenCheck.check(request)).thenReturn(Mono.just(device));
        when(personTokenClient.refresh(device, REFRESH_TOKEN, request)).thenReturn(Mono.just(tokens));

        // execution
        Mono<PersonTokens> refresh = personAuthService.refresh(REFRESH_TOKEN, request);

        // verifications
        StepVerifier.create(refresh)
                .expectNext(tokens)
                .verifyComplete();
    }

    @Test
    void refresh_deviceRefused_authServerNotAsked() {
        // setup
        when(deviceTokenCheck.check(request)).thenReturn(Mono.error(deviceRefused));

        // execution
        Mono<PersonTokens> refresh = personAuthService.refresh(REFRESH_TOKEN, request);

        // verifications
        StepVerifier.create(refresh)
                .expectErrorSatisfies(failure -> assertThat(failure).isSameAs(deviceRefused))
                .verify();
        verifyNoInteractions(personTokenClient);
    }

    @Test
    void signOut_deviceChecked_endsTheSessionForTheCheckedDevice() {
        // setup
        when(deviceTokenCheck.check(request)).thenReturn(Mono.just(device));
        when(personTokenClient.signOut(device, REFRESH_TOKEN, request)).thenReturn(Mono.empty());

        // execution
        Mono<Void> signOut = personAuthService.signOut(REFRESH_TOKEN, request);

        // verifications
        StepVerifier.create(signOut).verifyComplete();
        verify(personTokenClient).signOut(device, REFRESH_TOKEN, request);
    }

    @Test
    void signOut_deviceRefused_authServerNotAsked() {
        // setup
        when(deviceTokenCheck.check(request)).thenReturn(Mono.error(deviceRefused));

        // execution
        Mono<Void> signOut = personAuthService.signOut(REFRESH_TOKEN, request);

        // verifications
        StepVerifier.create(signOut)
                .expectErrorSatisfies(failure -> assertThat(failure).isSameAs(deviceRefused))
                .verify();
        verifyNoInteractions(personTokenClient);
    }
}
