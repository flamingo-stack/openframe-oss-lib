package com.openframe.notification.mail.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.env.MapPropertySource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.function.Consumer;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Timeout(10)
@ExtendWith(OutputCaptureExtension.class)
class HubspotApiEmailServiceTest {

    private static final String TO = "ada@acme.com";
    private static final String FROM = "noreply@flamingo.run";
    private static final String REPLY_TO = "support@flamingo.cx";
    private static final String DOWNLOAD_ID = "0b9f3c2e-5d1a-4c7e-9f60-2a8d4e1b7c35";
    private static final String ACCEPTED = "{\"status\":\"PENDING\"}";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<Map<String, Object>> PAYLOAD = new TypeReference<>() {
    };

    private final BlockingQueue<HubspotRequest> requests = new LinkedBlockingQueue<>();
    private volatile HubspotAnswer answer;
    private HttpServer hubspot;

    @BeforeEach
    void startHubspot() throws IOException {
        hubspot = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        hubspot.createContext("/", this::handle);
        hubspot.start();
    }

    @AfterEach
    void stopHubspot() {
        hubspot.stop(0);
    }

    @Test
    void sendDownloadLinkEmail_hubspotAccepts_postsSingleSendWithDownloadId() {
        hubspotAnswers(200, ACCEPTED);

        send(service -> service.sendDownloadLinkEmail(TO, DOWNLOAD_ID));

        assertThat(requests).containsExactly(new HubspotRequest("POST", "/marketing/v4/email/single-send",
                "Bearer hs-token", "application/json", downloadLinkPayload()));
    }

    @Test
    void send_hubspotAccepts_logsSentWithoutRecipientAddress(CapturedOutput output) {
        hubspotAnswers(200, ACCEPTED);

        send(service -> service.sendDownloadLinkEmail(TO, DOWNLOAD_ID));

        assertThat(output).contains("[HubSpot API]", "email sent").doesNotContain(TO);
    }

    @Test
    void send_debugLogging_neverLogsRecipientOrResetLink(CapturedOutput output) {
        hubspotAnswers(200, ACCEPTED);
        Logger logger = (Logger) LoggerFactory.getLogger(HubspotApiEmailService.class);
        Level before = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        try {
            send(service -> service.sendPasswordResetEmail(TO, "secret-reset-token"));
        } finally {
            logger.setLevel(before);
        }

        assertThat(output).contains("[HubSpot API]").doesNotContain(TO).doesNotContain("secret-reset-token");
    }

    @Test
    void sendDownloadLinkEmail_hubspotRejects_throwsWithStatusAndBody() {
        hubspotAnswers(400, "{\"category\":\"VALIDATION_ERROR\"}");

        assertThatThrownBy(() -> send(service -> service.sendDownloadLinkEmail(TO, DOWNLOAD_ID)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("HubSpot API error: status=400")
                .hasMessageEndingWith(" body={\"category\":\"VALIDATION_ERROR\"}");
    }

    @Test
    void sendDownloadLinkEmail_hubspotFailsWithoutBody_throwsWithEmptyBody() {
        hubspotAnswers(503, "");

        assertThatThrownBy(() -> send(service -> service.sendDownloadLinkEmail(TO, DOWNLOAD_ID)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("HubSpot API error: status=503")
                .hasMessageEndingWith(" body=");
    }

    @Test
    void send_hubspotAccepts_postsSingleSendWithTemplateRecipientSubjectAndProperties() {
        hubspotAnswers(200, ACCEPTED);

        send(service -> service.send("paused-template", TO, "Auto top-up is paused",
                Map.of("resumes_at", "Nov 20, 2026, 12:00 UTC", "spend_limit_usd", "100")));

        assertThat(requests).containsExactly(new HubspotRequest("POST", "/marketing/v4/email/single-send",
                "Bearer hs-token", "application/json", Map.of(
                        "emailId", "paused-template",
                        "message", Map.of("to", TO, "from", FROM, "subject", "Auto top-up is paused"),
                        "customProperties", Map.of("resumes_at", "Nov 20, 2026, 12:00 UTC",
                                "spend_limit_usd", "100"))));
    }

    @Test
    void send_replyToConfigured_postsSingleSendWithReplyTo() {
        hubspotAnswers(200, ACCEPTED);

        send(service -> service.sendDownloadLinkEmail(TO, DOWNLOAD_ID), "openframe.mail.reply-to=" + REPLY_TO);

        assertThat(requests).containsExactly(new HubspotRequest("POST", "/marketing/v4/email/single-send",
                "Bearer hs-token", "application/json", Map.of(
                        "emailId", "download-link-template",
                        "message", Map.of("to", TO, "from", FROM, "subject", "Your OpenFrame download link",
                                "replyTo", List.of(REPLY_TO)),
                        "customProperties", Map.of("download_id", DOWNLOAD_ID))));
    }

    @Test
    void send_replyToWithSurroundingSpaces_postsTrimmedReplyTo() {
        hubspotAnswers(200, ACCEPTED);

        // A raw property source, so the padding reaches the service untrimmed
        runner().withInitializer(context -> context.getEnvironment().getPropertySources().addFirst(
                        new MapPropertySource("raw", Map.of("openframe.mail.reply-to", "\t" + REPLY_TO + " \t"))))
                .run(context -> context.getBean(HubspotApiEmailService.class).sendDownloadLinkEmail(TO, DOWNLOAD_ID));

        assertThat(requests).singleElement()
                .extracting(request -> ((Map<?, ?>) request.payload().get("message")).get("replyTo"))
                .isEqualTo(List.of(REPLY_TO));
    }

    @Test
    void send_replyToBlank_postsSingleSendWithoutReplyTo() {
        hubspotAnswers(200, ACCEPTED);

        send(service -> service.sendDownloadLinkEmail(TO, DOWNLOAD_ID), "openframe.mail.reply-to= ");

        assertThat(requests).containsExactly(new HubspotRequest("POST", "/marketing/v4/email/single-send",
                "Bearer hs-token", "application/json", downloadLinkPayload()));
    }

    private void send(Consumer<HubspotApiEmailService> call, String... extraProperties) {
        runner().withPropertyValues(extraProperties)
                .run(context -> call.accept(context.getBean(HubspotApiEmailService.class)));
    }

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withPropertyValues(
                        "openframe.mail.provider=hubspot-api",
                        "openframe.mail.from=" + FROM,
                        "openframe.mail.hubspot.access-token=hs-token",
                        "openframe.mail.hubspot.base-url=http://127.0.0.1:" + hubspot.getAddress().getPort(),
                        "openframe.mail.hubspot.download-link-email-id=download-link-template")
                .withUserConfiguration(HubspotApiEmailService.class);
    }

    private void hubspotAnswers(int status, String body) {
        answer = new HubspotAnswer(status, body);
    }

    private void handle(HttpExchange exchange) throws IOException {
        requests.add(new HubspotRequest(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                exchange.getRequestHeaders().getFirst("Authorization"),
                exchange.getRequestHeaders().getFirst("Content-Type"),
                JSON.readValue(exchange.getRequestBody().readAllBytes(), PAYLOAD)));
        exchange.sendResponseHeaders(answer.status(), 0);
        exchange.getResponseBody().write(answer.body().getBytes(UTF_8));
        exchange.close();
    }

    private static Map<String, Object> downloadLinkPayload() {
        return Map.of(
                "emailId", "download-link-template",
                "message", Map.of("to", TO, "from", FROM, "subject", "Your OpenFrame download link"),
                "customProperties", Map.of("download_id", DOWNLOAD_ID));
    }

    private record HubspotRequest(String method, String path, String authorization, String contentType,
                                  Map<String, Object> payload) {
    }

    private record HubspotAnswer(int status, String body) {
    }
}
