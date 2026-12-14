package com.openframe.data.nats.connection;

import io.nats.client.Connection;
import io.nats.client.Nats;
import io.nats.client.Options;
import io.nats.cloud.stream.binder.NatsChannelBinder;
import io.nats.spring.boot.autoconfigure.NatsAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.autoconfigure.context.PropertyPlaceholderAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.integration.autoconfigure.IntegrationAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.cloud.function.cloudevent.CloudEventsFunctionExtensionConfiguration;
import org.springframework.cloud.function.context.config.ContextFunctionCatalogAutoConfiguration;
import org.springframework.cloud.stream.binder.BinderFactory;
import org.springframework.cloud.stream.config.BindingServiceConfiguration;
import org.springframework.cloud.stream.function.FunctionConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.MessageChannel;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class StreamBinderTokenLoginTest {

    private static final String NATS_IMAGE = "nats:2.10-alpine";
    private static final int NATS_PORT = 4222;
    private static final String SERVER_TOKEN = "server-token";
    private static final String USERNAME = "service";
    private static final String PASSWORD = "service-password";
    private static final String NOT_THE_PASSWORD = "not-the-password";
    private static final String SUBJECT = "machine.connected";
    private static final String EVENT = "machine-1";
    private static final Duration PATIENCE = Duration.ofSeconds(20);

    @Test
    void binding_serverTakesOnlyTheTokenAndSupplierBeanSet_eventArrivesThroughTheBinder() throws Exception {
        // setup
        try (GenericContainer<?> nats = tokenProtectedNats()) {
            nats.start();
            String server = serverOf(nats);
            try (ConfigurableApplicationContext context = started(server, NOT_THE_PASSWORD, ConsumesEvents.class, SuppliesToken.class);
                 Connection publisher = Nats.connect(Options.builder().server(server).token(SERVER_TOKEN.toCharArray()).build())) {
                binderConnectionOf(context).flush(PATIENCE);

                // execution
                publisher.publish(SUBJECT, EVENT.getBytes(StandardCharsets.UTF_8));

                // verifications
                assertThat(receivedBy(context).poll(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isEqualTo(EVENT);
            }
        }
    }

    @Test
    void binderConnection_supplierBeanSet_logsInWithTheTokenAndSendsNoUsernameOrPassword() throws Exception {
        // setup
        try (GenericContainer<?> nats = tokenProtectedNats()) {
            nats.start();
            String server = serverOf(nats);
            try (ConfigurableApplicationContext context = started(server, PASSWORD, ConsumesEvents.class, SuppliesToken.class)) {

                // execution
                Connection binderConnection = binderConnectionOf(context);

                // verifications
                assertThat(binderConnection.getStatus()).isEqualTo(Connection.Status.CONNECTED);
                assertThat(binderConnection.getOptions().buildProtocolConnectOptionsString(server, true, null).toString())
                        .contains("\"auth_token\":\"" + SERVER_TOKEN + "\"")
                        .doesNotContain("\"user\"", "\"pass\"", PASSWORD);
            }
        }
    }

    @Test
    void binderConnection_reconnects_asksForATokenAgainAndEventsKeepArriving() throws Exception {
        // setup
        try (GenericContainer<?> nats = tokenProtectedNats()) {
            nats.start();
            String server = serverOf(nats);
            try (ConfigurableApplicationContext context = started(server, NOT_THE_PASSWORD, ConsumesEvents.class, SuppliesToken.class);
                 Connection publisher = Nats.connect(Options.builder().server(server).token(SERVER_TOKEN.toCharArray()).build())) {
                Connection binderConnection = binderConnectionOf(context);
                AtomicInteger tokensIssued = context.getBean(AtomicInteger.class);
                int issuedBefore = tokensIssued.get();

                // execution
                binderConnection.forceReconnect();

                // verifications
                await().atMost(PATIENCE).untilAsserted(() -> assertThat(binderConnection.getStatus()).isEqualTo(Connection.Status.CONNECTED));
                assertThat(tokensIssued.get()).isEqualTo(issuedBefore + 1);
                binderConnection.flush(PATIENCE);
                publisher.publish(SUBJECT, EVENT.getBytes(StandardCharsets.UTF_8));
                assertThat(receivedBy(context).poll(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isEqualTo(EVENT);
            }
        }
    }

    @Test
    void binderConnection_noSupplierBean_logsInWithTheUsernameAndPasswordAsBefore() throws Exception {
        // setup
        try (GenericContainer<?> nats = passwordProtectedNats()) {
            nats.start();
            String server = serverOf(nats);
            try (ConfigurableApplicationContext context = started(server, PASSWORD, ConsumesEvents.class);
                 Connection publisher = Nats.connect(Options.builder().server(server).userInfo(USERNAME, PASSWORD).build())) {
                Connection binderConnection = binderConnectionOf(context);
                binderConnection.flush(PATIENCE);

                // execution
                publisher.publish(SUBJECT, EVENT.getBytes(StandardCharsets.UTF_8));

                // verifications
                assertThat(receivedBy(context).poll(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isEqualTo(EVENT);
                assertThat(binderConnection.getOptions().buildProtocolConnectOptionsString(server, true, null).toString())
                        .contains("\"user\":\"" + USERNAME + "\"", "\"pass\":\"" + PASSWORD + "\"")
                        .doesNotContain("auth_token");
            }
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({
            PropertyPlaceholderAutoConfiguration.class,
            ConfigurationPropertiesAutoConfiguration.class,
            JacksonAutoConfiguration.class,
            IntegrationAutoConfiguration.class,
            ContextFunctionCatalogAutoConfiguration.class,
            CloudEventsFunctionExtensionConfiguration.class,
            BindingServiceConfiguration.class,
            FunctionConfiguration.class,
            LazyNatsConnectionAutoConfiguration.class,
            NatsAutoConfiguration.class
    })
    static class ConsumesEvents {

        @Bean
        BlockingQueue<String> received() {
            return new LinkedBlockingQueue<>();
        }

        @Bean
        Consumer<String> machineConnected(BlockingQueue<String> received) {
            return received::add;
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class SuppliesToken {

        @Bean
        AtomicInteger tokensIssued() {
            return new AtomicInteger();
        }

        @Bean
        NatsAuthTokenSupplier natsAuthTokenSupplier(AtomicInteger tokensIssued) {
            return () -> {
                tokensIssued.incrementAndGet();
                return SERVER_TOKEN.toCharArray();
            };
        }
    }

    private static ConfigurableApplicationContext started(String server, String password, Class<?>... sources) {
        return new SpringApplicationBuilder(sources)
                .web(WebApplicationType.NONE)
                .properties(
                        "spring.cloud.config.enabled=false",
                        "spring.cloud.function.definition=machineConnected",
                        "spring.cloud.stream.bindings.machineConnected-in-0.destination=" + SUBJECT,
                        "spring.cloud.stream.binders.nats.type=nats",
                        "spring.cloud.stream.default-binder=nats",
                        "nats.spring.server=" + server,
                        "nats.spring.username=" + USERNAME,
                        "nats.spring.password=" + password)
                .run();
    }

    @SuppressWarnings("unchecked")
    private static BlockingQueue<String> receivedBy(ConfigurableApplicationContext context) {
        return context.getBean(BlockingQueue.class);
    }

    private static Connection binderConnectionOf(ConfigurableApplicationContext context) {
        BinderFactory binderFactory = context.getBean(BinderFactory.class);
        NatsChannelBinder binder = (NatsChannelBinder) binderFactory.getBinder("nats", MessageChannel.class);
        return binder.getConnection();
    }

    private static String serverOf(GenericContainer<?> nats) {
        return "nats://" + nats.getHost() + ":" + nats.getMappedPort(NATS_PORT);
    }

    private static GenericContainer<?> tokenProtectedNats() {
        return new GenericContainer<>(DockerImageName.parse(NATS_IMAGE))
                .withCommand("--auth", SERVER_TOKEN)
                .withExposedPorts(NATS_PORT)
                .waitingFor(Wait.forLogMessage(".*Server is ready.*", 1));
    }

    private static GenericContainer<?> passwordProtectedNats() {
        return new GenericContainer<>(DockerImageName.parse(NATS_IMAGE))
                .withCommand("--user", USERNAME, "--pass", PASSWORD)
                .withExposedPorts(NATS_PORT)
                .waitingFor(Wait.forLogMessage(".*Server is ready.*", 1));
    }
}
