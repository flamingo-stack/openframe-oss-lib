package com.openframe.data.nats.connection;

import io.nats.client.AuthenticationException;
import io.nats.client.Connection;
import io.nats.client.ConnectionListener;
import io.nats.client.ErrorListener;
import io.nats.client.Options;
import io.nats.spring.boot.autoconfigure.NatsProperties;
import io.nats.spring.boot.autoconfigure.NatsAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import java.io.UncheckedIOException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.junit.jupiter.api.Assertions.assertThrows;

class LazyNatsConnectionAutoConfigurationTest {

    // Nothing listens on port 1
    private static final String UNREACHABLE = "nats://127.0.0.1:1";
    private static final String SERVER_TOKEN = "server-token";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(LazyNatsConnectionAutoConfiguration.class, NatsAutoConfiguration.class))
            .withPropertyValues("nats.spring.connection-timeout=500ms", "nats.spring.max-reconnect=0");

    @Test
    void create_noNatsReachable_doesNotConnectUntilUsed() {
        AtomicInteger connects = new AtomicInteger();
        Connection connection = LazyNatsConnection.create(() -> {
            connects.incrementAndGet();
            return Options.builder().server(UNREACHABLE).build();
        });

        assertThat(connection.toString()).isEqualTo(LazyNatsConnection.NOT_CONNECTED);
        assertThatCode(connection::close).doesNotThrowAnyException();
        assertThat(connects).hasValue(0);
    }

    @Test
    void refresh_noNatsReachable_onlyTheStarterFails() {
        // Every bean, the connection included, is created without NATS; only the start in the lowest phase connects
        runner.withPropertyValues("nats.spring.server=" + UNREACHABLE).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                    .hasMessageContaining("Failed to start bean 'natsConnectionStarter'")
                    .hasRootCauseInstanceOf(java.io.IOException.class)
                    .cause().isInstanceOf(UncheckedIOException.class);
        });
    }

    @Test
    void start_natsUp_connects() {
        try (GenericContainer<?> nats = new GenericContainer<>(DockerImageName.parse("nats:2.10-alpine"))
                .withExposedPorts(4222)
                .waitingFor(Wait.forLogMessage(".*Server is ready.*", 1))) {
            nats.start();
            String server = "nats://" + nats.getHost() + ":" + nats.getMappedPort(4222);

            runner.withPropertyValues("nats.spring.server=" + server).run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context.getBean(Connection.class).getStatus()).isEqualTo(Connection.Status.CONNECTED);
            });
        }
    }

    @Test
    void natsAutoConfigurationExcluded_noConnectionEvenWithAServerSet() {
        new ApplicationContextRunner()
                .withUserConfiguration(ExcludesNats.class)
                .withPropertyValues("nats.spring.server=" + UNREACHABLE)
                .run(context -> {
                    assertThat(context).hasNotFailed().doesNotHaveBean(Connection.class).doesNotHaveBean(NatsConnectionStarter.class);
                });
    }

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration(classes = {LazyNatsConnectionAutoConfiguration.class, NatsAutoConfiguration.class},
            exclude = NatsAutoConfiguration.class)
    static class ExcludesNats {
    }

    @Test
    void buildOptions_noTokenSupplier_usernameAndPasswordKept() throws Exception {
        // setup
        NatsProperties properties = new NatsProperties();
        properties.setServer(UNREACHABLE);
        properties.setUsername("service");
        properties.setPassword("service-password");

        // execution
        Options options = LazyNatsConnectionAutoConfiguration.buildOptions(properties, null, null, null);

        // verifications
        assertThat(options.getUsernameChars()).containsExactly("service".toCharArray());
        assertThat(options.getPasswordChars()).containsExactly("service-password".toCharArray());
        assertThat(options.getTokenChars()).isNull();
    }

    @Test
    void buildOptions_listeners_bothKept() throws Exception {
        // setup
        NatsProperties properties = new NatsProperties();
        properties.setServer(UNREACHABLE);
        ConnectionListener connectionListener = (connection, event) -> { };
        ErrorListener errorListener = new ErrorListener() { };

        // execution
        Options options = LazyNatsConnectionAutoConfiguration.buildOptions(properties, connectionListener, errorListener, null);

        // verifications
        assertThat(options.getConnectionListener()).isSameAs(connectionListener);
        assertThat(options.getErrorListener()).isSameAs(errorListener);
    }

    @Test
    void buildOptions_tokenSupplier_tokenSentWithoutUsernameAndPassword() throws Exception {
        // setup
        NatsProperties properties = new NatsProperties();
        properties.setServer(UNREACHABLE);
        properties.setUsername("service");
        properties.setPassword("service-password");
        NatsAuthTokenSupplier supplier = "token-1"::toCharArray;

        // execution
        Options options = LazyNatsConnectionAutoConfiguration.buildOptions(properties, null, null, supplier);

        // verifications
        assertThat(options.buildProtocolConnectOptionsString(UNREACHABLE, true, null).toString())
                .contains("\"auth_token\":\"token-1\"")
                .doesNotContain("\"user\"", "\"pass\"", "service");
    }

    @Test
    void buildOptions_tokenSupplierAndConfiguredToken_suppliedTokenSent() throws Exception {
        // setup
        NatsProperties properties = new NatsProperties();
        properties.setServer(UNREACHABLE);
        properties.setToken("configured-token");
        NatsAuthTokenSupplier supplier = "token-1"::toCharArray;

        // execution
        Options options = LazyNatsConnectionAutoConfiguration.buildOptions(properties, null, null, supplier);

        // verifications
        assertThat(options.buildProtocolConnectOptionsString(UNREACHABLE, true, null).toString())
                .contains("\"auth_token\":\"token-1\"")
                .doesNotContain("configured-token");
    }

    @Test
    void buildOptions_tokenSupplierAndConfiguredNkey_noAuthHandler() throws Exception {
        // setup
        NatsProperties properties = new NatsProperties();
        properties.setServer(UNREACHABLE);
        properties.setNkey("configured-nkey");
        NatsAuthTokenSupplier supplier = "token-1"::toCharArray;

        // execution
        Options options = LazyNatsConnectionAutoConfiguration.buildOptions(properties, null, null, supplier);

        // verifications
        assertThat(options.getAuthHandler()).isNull();
    }

    @Test
    void buildOptions_tokenSupplier_askedAgainForEveryConnect() throws Exception {
        // setup
        NatsProperties properties = new NatsProperties();
        properties.setServer(UNREACHABLE);
        AtomicInteger issued = new AtomicInteger();
        NatsAuthTokenSupplier supplier = () -> ("token-" + issued.incrementAndGet()).toCharArray();

        // execution
        Options options = LazyNatsConnectionAutoConfiguration.buildOptions(properties, null, null, supplier);

        // verifications
        assertThat(options.buildProtocolConnectOptionsString(UNREACHABLE, true, null).toString()).contains("\"auth_token\":\"token-1\"");
        assertThat(options.buildProtocolConnectOptionsString(UNREACHABLE, true, null).toString()).contains("\"auth_token\":\"token-2\"");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "")
    void buildOptions_tokenSupplierGivesNoToken_connectStringFails(String suppliedToken) throws Exception {
        // setup
        NatsProperties properties = new NatsProperties();
        properties.setServer(UNREACHABLE);
        char[] noToken = suppliedToken == null ? null : suppliedToken.toCharArray();
        NatsAuthTokenSupplier supplier = () -> noToken;
        Options options = LazyNatsConnectionAutoConfiguration.buildOptions(properties, null, null, supplier);

        // execution
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> options.buildProtocolConnectOptionsString(UNREACHABLE, true, null));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("NATS auth token supplier returned no token");
    }

    @Test
    void buildOptions_tokenSupplierFails_sameFailureRethrown() throws Exception {
        // setup
        NatsProperties properties = new NatsProperties();
        properties.setServer(UNREACHABLE);
        IllegalStateException failure = new IllegalStateException("no token source");
        NatsAuthTokenSupplier supplier = () -> {
            throw failure;
        };
        Options options = LazyNatsConnectionAutoConfiguration.buildOptions(properties, null, null, supplier);

        // execution
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> options.buildProtocolConnectOptionsString(UNREACHABLE, true, null));

        // verifications
        assertThat(ex).isSameAs(failure);
    }

    @Test
    void start_serverRequiresTokenAndSupplierBeanSet_connects() {
        // setup
        try (GenericContainer<?> nats = tokenProtectedNats()) {
            nats.start();
            String server = "nats://" + nats.getHost() + ":" + nats.getMappedPort(4222);

            // execution
            runner.withUserConfiguration(SuppliesToken.class)
                    .withPropertyValues("nats.spring.server=" + server, "nats.spring.username=service", "nats.spring.password=wrong")
                    .run(context -> {

                        // verifications
                        assertThat(context).hasNotFailed();
                        assertThat(context.getBean(Connection.class).getStatus()).isEqualTo(Connection.Status.CONNECTED);
                    });
        }
    }

    @Test
    void start_serverRequiresTokenAndNoSupplierBean_startFailsOnAuthentication() {
        // setup
        try (GenericContainer<?> nats = tokenProtectedNats()) {
            nats.start();
            String server = "nats://" + nats.getHost() + ":" + nats.getMappedPort(4222);

            // execution
            runner.withPropertyValues("nats.spring.server=" + server).run(context -> {

                // verifications
                assertThat(context).hasFailed();
                assertThat(context.getStartupFailure())
                        .hasMessageContaining("Failed to start bean 'natsConnectionStarter'")
                        .hasRootCauseInstanceOf(AuthenticationException.class);
            });
        }
    }

    @Test
    void noServerSet_noConnectionAndNothingFails() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBeanProvider(Connection.class).getIfAvailable()).isNull();
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class SuppliesToken {

        @Bean
        NatsAuthTokenSupplier natsAuthTokenSupplier() {
            return SERVER_TOKEN::toCharArray;
        }
    }

    private static GenericContainer<?> tokenProtectedNats() {
        return new GenericContainer<>(DockerImageName.parse("nats:2.10-alpine"))
                .withCommand("--auth", SERVER_TOKEN)
                .withExposedPorts(4222)
                .waitingFor(Wait.forLogMessage(".*Server is ready.*", 1));
    }
}
