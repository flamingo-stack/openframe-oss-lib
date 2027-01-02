package com.openframe.security.oauth.controller.person;

import com.openframe.security.oauth.service.person.PersonAuthService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.reactive.server.WebTestClient;

import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class PersonAuthControllerMediaTypeTest {

    private static final String SIGN_IN_BODY = "{\"address\":\"pat@customer.example\",\"password\":\"correct horse battery staple\"}";

    @Mock
    private PersonAuthService personAuthService;

    @InjectMocks
    private PersonAuthController personAuthController;

    private WebTestClient webTestClient;

    @BeforeEach
    void setUp() {
        webTestClient = WebTestClient.bindToController(personAuthController)
                .controllerAdvice(new PersonAuthExceptionHandler())
                .build();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/person-auth/sign-in", "/person-auth/refresh", "/person-auth/sign-out"})
    void anyRoute_bodySentAsPlainText_unsupportedMediaTypeWithItsNameAsTheCode(String route) {
        // setup
        WebTestClient.RequestHeadersSpec<?> call = webTestClient.post().uri(route)
                .contentType(MediaType.TEXT_PLAIN)
                .bodyValue(SIGN_IN_BODY);

        // execution
        WebTestClient.ResponseSpec response = call.exchange();

        // verifications
        response.expectStatus().isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                .expectBody().json("{\"code\":\"UNSUPPORTED_MEDIA_TYPE\"}", JsonCompareMode.STRICT);
        verifyNoInteractions(personAuthService);
    }
}
