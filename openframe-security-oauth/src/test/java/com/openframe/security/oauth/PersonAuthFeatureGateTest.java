package com.openframe.security.oauth;

import com.openframe.security.oauth.controller.person.PersonAuthController;
import com.openframe.security.oauth.controller.person.PersonAuthExceptionHandler;
import com.openframe.security.oauth.headers.ForwardedHeadersContributor;
import com.openframe.security.oauth.service.person.DeviceBearerParser;
import com.openframe.security.oauth.service.person.DeviceTokenCheck;
import com.openframe.security.oauth.service.person.DeviceTokenClaimsRule;
import com.openframe.security.oauth.service.person.DeviceTokenProbe;
import com.openframe.security.oauth.service.person.PersonAuthService;
import com.openframe.security.oauth.service.person.PersonAuthTenantDirectory;
import com.openframe.security.oauth.service.person.PersonTokenClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PersonAuthFeatureGateTest {

    private static final String OAUTH_BFF_ON = "openframe.gateway.oauth.enable=true";
    private static final String OAUTH_BFF_OFF = "openframe.gateway.oauth.enable=false";
    private static final String CLIENT_SIGN_IN_ON = "openframe.features.client-sign-in.enabled=true";
    private static final String CLIENT_SIGN_IN_OFF = "openframe.features.client-sign-in.enabled=false";
    private static final List<Class<?>> PERSON_AUTH_BEANS = List.of(
            PersonAuthController.class,
            PersonAuthExceptionHandler.class,
            PersonAuthService.class,
            DeviceTokenCheck.class,
            DeviceBearerParser.class,
            DeviceTokenProbe.class,
            DeviceTokenClaimsRule.class,
            PersonTokenClient.class);

    private AnnotationConfigApplicationContext context;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigApplicationContext();
        context.registerBean(WebClient.Builder.class, WebClient::builder);
        context.registerBean(ForwardedHeadersContributor.class, () -> PersonAuthFeatureGateTest::contributeNothing);
        context.registerBean(PersonAuthTenantDirectory.class, () -> PersonAuthFeatureGateTest::findNoTenant);
        TestPropertyValues.of(
                "openframe.auth.server.url=http://auth-server:9013/sas",
                "openframe.auth.server.authorize-url=https://shared.example.com/sas",
                "openframe.gateway.oauth.client-id=openframe-gateway",
                "openframe.gateway.oauth.client-secret=secret").applyTo(context);
    }

    @AfterEach
    void closeContext() {
        context.close();
    }

    @Test
    void refresh_bothFlagsOn_everyPersonAuthBeanIsFoundByTheComponentScan() {
        // setup
        TestPropertyValues.of(OAUTH_BFF_ON, CLIENT_SIGN_IN_ON).applyTo(context);
        context.register(ScannedPersonAuth.class);

        // execution
        context.refresh();

        // verifications
        assertThat(presentPersonAuthBeans()).containsExactlyInAnyOrderElementsOf(PERSON_AUTH_BEANS);
    }

    @Test
    void refresh_clientSignInFlagAbsent_noPersonAuthBean() {
        // setup
        TestPropertyValues.of(OAUTH_BFF_ON).applyTo(context);
        context.register(ImportedPersonAuth.class);

        // execution
        context.refresh();

        // verifications
        assertThat(presentPersonAuthBeans()).isEmpty();
    }

    @Test
    void refresh_clientSignInFlagFalse_noPersonAuthBean() {
        // setup
        TestPropertyValues.of(OAUTH_BFF_ON, CLIENT_SIGN_IN_OFF).applyTo(context);
        context.register(ImportedPersonAuth.class);

        // execution
        context.refresh();

        // verifications
        assertThat(presentPersonAuthBeans()).isEmpty();
    }

    @Test
    void refresh_oauthBffAbsent_noPersonAuthBean() {
        // setup
        TestPropertyValues.of(CLIENT_SIGN_IN_ON).applyTo(context);
        context.register(ImportedPersonAuth.class);

        // execution
        context.refresh();

        // verifications
        assertThat(presentPersonAuthBeans()).isEmpty();
    }

    @Test
    void refresh_oauthBffOff_noPersonAuthBean() {
        // setup
        TestPropertyValues.of(OAUTH_BFF_OFF, CLIENT_SIGN_IN_ON).applyTo(context);
        context.register(ImportedPersonAuth.class);

        // execution
        context.refresh();

        // verifications
        assertThat(presentPersonAuthBeans()).isEmpty();
    }

    private List<Class<?>> presentPersonAuthBeans() {
        return PERSON_AUTH_BEANS.stream()
                .filter(type -> context.getBeanNamesForType(type).length > 0)
                .toList();
    }

    private static void contributeNothing(HttpHeaders headers, ServerHttpRequest request) {
    }

    private static <T> Mono<T> findNoTenant(String host) {
        return Mono.empty();
    }

    @Configuration
    @ComponentScan(basePackageClasses = {PersonAuthController.class, PersonAuthService.class})
    static class ScannedPersonAuth {
    }

    @Configuration
    @Import({
            PersonAuthController.class,
            PersonAuthExceptionHandler.class,
            PersonAuthService.class,
            DeviceTokenCheck.class,
            DeviceBearerParser.class,
            DeviceTokenProbe.class,
            DeviceTokenClaimsRule.class,
            PersonTokenClient.class
    })
    static class ImportedPersonAuth {
    }
}
