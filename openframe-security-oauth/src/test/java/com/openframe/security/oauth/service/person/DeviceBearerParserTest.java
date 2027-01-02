package com.openframe.security.oauth.service.person;

import com.openframe.security.oauth.exception.person.PersonAuthRefusedException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;

class DeviceBearerParserTest {

    private static final String DEVICE_TOKEN = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJkZXZpY2UifQ.c2lnbmF0dXJl";
    private static final String OTHER_TOKEN = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJvdGhlciJ9.b3RoZXI";

    private final DeviceBearerParser deviceBearerParser = new DeviceBearerParser();

    @Test
    void parse_bearerWithAThreePartToken_theToken() {
        // setup
        HttpHeaders headers = new HttpHeaders();
        headers.add(AUTHORIZATION, "Bearer " + DEVICE_TOKEN);

        // execution
        String token = deviceBearerParser.parse(headers);

        // verifications
        assertThat(token).isEqualTo(DEVICE_TOKEN);
    }

    @Test
    void parse_noAuthorizationHeader_refusesWithDeviceTokenRequired() {
        // setup
        HttpHeaders headers = new HttpHeaders();

        // execution
        PersonAuthRefusedException refusal = assertThrows(PersonAuthRefusedException.class,
                () -> deviceBearerParser.parse(headers));

        // verifications
        assertThat(refusal)
                .hasMessage("DEVICE_TOKEN_REQUIRED")
                .extracting(PersonAuthRefusedException::getStatus)
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            " ",
            "Bearer",
            "Bearer ",
            "Basic ZGV2aWNlOnNlY3JldA==",
            "Token aaa.bbb.ccc",
            "bearer aaa.bbb.ccc",
            "BEARER aaa.bbb.ccc",
            "aaa.bbb.ccc",
            "Bearer aaa",
            "Bearer aaa.bbb",
            "Bearer aaa.bbb.ccc.ddd",
            "Bearer .bbb.ccc",
            "Bearer aaa..ccc",
            "Bearer aaa.bbb.",
            "Bearer ..",
            "Bearer  aaa.bbb.ccc",
            " Bearer aaa.bbb.ccc",
            "Bearer aaa.bbb.ccc ",
            "Bearer\taaa.bbb.ccc",
            "Bearer aaa.b b.ccc",
            "Bearer aaa.bbb.ccc ddd.eee.fff",
            "Bearer aaa.bbb.ccc,Bearer ddd.eee.fff",
            "Bearer aaa.bbb.ccc, Bearer ddd.eee.fff",
            "Bearer aaa.b+b.ccc",
            "Bearer aaa.b/b.ccc",
            "Bearer aaa.bbb=.ccc"
    })
    void parse_valueIsNotBearerPlusAThreePartToken_refusesWithDeviceTokenRequired(String value) {
        // setup
        HttpHeaders headers = new HttpHeaders();
        headers.add(AUTHORIZATION, value);

        // execution
        PersonAuthRefusedException refusal = assertThrows(PersonAuthRefusedException.class,
                () -> deviceBearerParser.parse(headers));

        // verifications
        assertThat(refusal)
                .hasMessage("DEVICE_TOKEN_REQUIRED")
                .extracting(PersonAuthRefusedException::getStatus)
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @ParameterizedTest
    @ValueSource(strings = {DEVICE_TOKEN, OTHER_TOKEN})
    void parse_doubledAuthorizationHeader_refusesWithDeviceTokenRequired(String secondToken) {
        // setup
        HttpHeaders headers = new HttpHeaders();
        headers.add(AUTHORIZATION, "Bearer " + DEVICE_TOKEN);
        headers.add(AUTHORIZATION, "Bearer " + secondToken);

        // execution
        PersonAuthRefusedException refusal = assertThrows(PersonAuthRefusedException.class,
                () -> deviceBearerParser.parse(headers));

        // verifications
        assertThat(refusal)
                .hasMessage("DEVICE_TOKEN_REQUIRED")
                .extracting(PersonAuthRefusedException::getStatus)
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void parse_emptySecondAuthorizationHeader_refusesWithDeviceTokenRequired() {
        // setup
        HttpHeaders headers = new HttpHeaders();
        headers.add(AUTHORIZATION, "Bearer " + DEVICE_TOKEN);
        headers.add(AUTHORIZATION, "");

        // execution
        PersonAuthRefusedException refusal = assertThrows(PersonAuthRefusedException.class,
                () -> deviceBearerParser.parse(headers));

        // verifications
        assertThat(refusal)
                .hasMessage("DEVICE_TOKEN_REQUIRED")
                .extracting(PersonAuthRefusedException::getStatus)
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }
}
