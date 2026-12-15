package com.openframe.data.nats.connection;

import io.nats.client.Options;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TokenLoginNatsPropertiesTest {

    private static final String SERVER = "nats://127.0.0.1:1";
    private static final String USERNAME = "service";
    private static final String PASSWORD = "service-password";
    private static final String TOKEN_BEAN = "natsAuthTokenSupplier";

    private StaticListableBeanFactory beans;
    private TokenLoginNatsProperties properties;

    @BeforeEach
    void setUp() {
        beans = new StaticListableBeanFactory();
        ObjectProvider<NatsAuthTokenSupplier> authTokenSupplier = beans.getBeanProvider(NatsAuthTokenSupplier.class);
        properties = new TokenLoginNatsProperties(authTokenSupplier);
        properties.setServer(SERVER);
    }

    @Test
    void toOptionsBuilder_noTokenSupplier_usernameAndPasswordKept() throws Exception {
        // setup
        properties.setUsername(USERNAME);
        properties.setPassword(PASSWORD);

        // execution
        Options options = properties.toOptionsBuilder().build();

        // verifications
        assertThat(options.getUsernameChars()).containsExactly(USERNAME.toCharArray());
        assertThat(options.getPasswordChars()).containsExactly(PASSWORD.toCharArray());
        assertThat(options.getTokenChars()).isNull();
    }

    @Test
    void toOptionsBuilder_tokenSupplier_tokenSentWithoutUsernameAndPassword() throws Exception {
        // setup
        properties.setUsername(USERNAME);
        properties.setPassword(PASSWORD);
        NatsAuthTokenSupplier supplier = "token-1"::toCharArray;
        beans.addBean(TOKEN_BEAN, supplier);

        // execution
        Options options = properties.toOptionsBuilder().build();

        // verifications
        assertThat(options.buildProtocolConnectOptionsString(SERVER, true, null).toString())
                .contains("\"auth_token\":\"token-1\"")
                .doesNotContain("\"user\"", "\"pass\"", USERNAME);
    }

    @Test
    void toOptions_tokenSupplier_tokenSentWithoutUsernameAndPassword() throws Exception {
        // setup
        properties.setUsername(USERNAME);
        properties.setPassword(PASSWORD);
        NatsAuthTokenSupplier supplier = "token-1"::toCharArray;
        beans.addBean(TOKEN_BEAN, supplier);

        // execution
        Options options = properties.toOptions();

        // verifications
        assertThat(options.buildProtocolConnectOptionsString(SERVER, true, null).toString())
                .contains("\"auth_token\":\"token-1\"")
                .doesNotContain("\"user\"", "\"pass\"", USERNAME);
    }

    @Test
    void toOptionsBuilder_tokenSupplierAndConfiguredToken_suppliedTokenSent() throws Exception {
        // setup
        properties.setToken("configured-token");
        NatsAuthTokenSupplier supplier = "token-1"::toCharArray;
        beans.addBean(TOKEN_BEAN, supplier);

        // execution
        Options options = properties.toOptionsBuilder().build();

        // verifications
        assertThat(options.buildProtocolConnectOptionsString(SERVER, true, null).toString())
                .contains("\"auth_token\":\"token-1\"")
                .doesNotContain("configured-token");
    }

    @Test
    void toOptionsBuilder_tokenSupplierAndConfiguredNkey_noAuthHandler() throws Exception {
        // setup
        properties.setNkey("configured-nkey");
        NatsAuthTokenSupplier supplier = "token-1"::toCharArray;
        beans.addBean(TOKEN_BEAN, supplier);

        // execution
        Options options = properties.toOptionsBuilder().build();

        // verifications
        assertThat(options.getAuthHandler()).isNull();
    }

    @Test
    void toOptionsBuilder_noTokenSupplierAndConfiguredNkey_authHandlerKept() throws Exception {
        // setup
        properties.setNkey("configured-nkey");

        // execution
        Options options = properties.toOptionsBuilder().build();

        // verifications
        assertThat(options.getAuthHandler()).isNotNull();
    }

    @Test
    void toOptionsBuilder_tokenSupplier_askedAgainForEveryConnect() throws Exception {
        // setup
        AtomicInteger issued = new AtomicInteger();
        NatsAuthTokenSupplier supplier = () -> ("token-" + issued.incrementAndGet()).toCharArray();
        beans.addBean(TOKEN_BEAN, supplier);

        // execution
        Options options = properties.toOptionsBuilder().build();

        // verifications
        assertThat(options.buildProtocolConnectOptionsString(SERVER, true, null).toString()).contains("\"auth_token\":\"token-1\"");
        assertThat(options.buildProtocolConnectOptionsString(SERVER, true, null).toString()).contains("\"auth_token\":\"token-2\"");
    }

    @Test
    void toOptionsBuilder_tokenSupplierThatAppearsAfterThePropertiesWereMade_tokenSent() throws Exception {
        // setup
        properties.toOptionsBuilder();
        NatsAuthTokenSupplier supplier = "token-1"::toCharArray;
        beans.addBean(TOKEN_BEAN, supplier);

        // execution
        Options options = properties.toOptionsBuilder().build();

        // verifications
        assertThat(options.buildProtocolConnectOptionsString(SERVER, true, null).toString()).contains("\"auth_token\":\"token-1\"");
    }

    @ParameterizedTest
    @MethodSource("noTokens")
    void toOptionsBuilder_tokenSupplierGivesNoToken_connectStringFails(char[] noToken) throws Exception {
        // setup
        NatsAuthTokenSupplier supplier = () -> noToken;
        beans.addBean(TOKEN_BEAN, supplier);
        Options options = properties.toOptionsBuilder().build();

        // execution
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> options.buildProtocolConnectOptionsString(SERVER, true, null));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("NATS auth token supplier returned no token");
    }

    @Test
    void toOptionsBuilder_tokenSupplierFails_sameFailureRethrown() throws Exception {
        // setup
        IllegalStateException failure = new IllegalStateException("no token source");
        NatsAuthTokenSupplier supplier = () -> {
            throw failure;
        };
        beans.addBean(TOKEN_BEAN, supplier);
        Options options = properties.toOptionsBuilder().build();

        // execution
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> options.buildProtocolConnectOptionsString(SERVER, true, null));

        // verifications
        assertThat(ex).isSameAs(failure);
    }

    private static Stream<Arguments> noTokens() {
        return Stream.of(
                Arguments.of((Object) null),
                Arguments.of((Object) new char[0])
        );
    }
}
