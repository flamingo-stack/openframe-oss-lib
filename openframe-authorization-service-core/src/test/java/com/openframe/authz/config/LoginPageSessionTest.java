package com.openframe.authz.config;

import com.openframe.authz.config.tenant.TenantContextFilter;
import com.openframe.authz.config.tenant.TenantFilterConfig;
import com.openframe.authz.controller.LoginController;
import com.openframe.data.redis.OpenframeRedisKeyConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.session.autoconfigure.SessionAutoConfiguration;
import org.springframework.boot.thymeleaf.autoconfigure.ThymeleafAutoConfiguration;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.session.Session;
import org.springframework.session.MapSessionRepository;
import org.springframework.session.config.annotation.web.http.EnableSpringHttpSession;

import java.net.http.HttpResponse;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static com.openframe.authz.config.SessionTestApplication.CONTEXT_PATH;
import static com.openframe.authz.config.SessionTestApplication.get;
import static com.openframe.authz.config.SessionTestApplication.sessionCookieHeaders;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The real login page ({@code login.html}) rendered on a real Tomcat behind the production security chain,
 * Spring Session and the tenant filter. The tenant filter creates no session; the page's session (which holds
 * the CSRF token and the tenant) has to exist before Tomcat starts sending the page, or its cookie is lost.
 * The page is far larger than Tomcat's 8 KB response buffer, so a session created while the form renders
 * would come too late; MockMvc has no such buffer and cannot show this.
 */
class LoginPageSessionTest {

    private static final Map<String, Session> SESSIONS = new ConcurrentHashMap<>();
    private static final int TOMCAT_RESPONSE_BUFFER = 8 * 1024;

    private static ConfigurableApplicationContext app;

    @BeforeAll
    static void start() {
        app = new SpringApplicationBuilder(LoginPageApp.class)
                .properties(Map.of(
                        "server.port", 0,
                        "server.servlet.context-path", CONTEXT_PATH,
                        "openframe.auth.error-url", "https://app.example/auth/error"))
                .run();
    }

    @AfterAll
    static void stop() {
        app.close();
    }

    @Test
    @DisplayName("Given a tenant's login page, when it is opened without a session, then one session cookie is set and the session holds the tenant and the CSRF token")
    void loginPage_setsSessionCookieWithTenant() throws Exception {
        SESSIONS.clear();

        HttpResponse<String> page = get(app, "/login?tenant=tenant-a", null);

        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(page.body().length()).as("the page outgrows Tomcat's buffer").isGreaterThan(TOMCAT_RESPONSE_BUFFER);
        assertThat(page.body()).contains("name=\"_csrf\"");
        assertThat(sessionCookieHeaders(page)).as("the session cookie reached the browser").hasSize(1);
        assertThat(SESSIONS.values()).singleElement().satisfies(session -> {
            assertThat((String) session.getAttribute(TenantContextFilter.TENANT_ID)).isEqualTo("tenant-a");
            assertThat(session.getAttributeNames()).anyMatch(name -> name.endsWith("CSRF_TOKEN"));
        });
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({
            TomcatServletWebServerAutoConfiguration.class,
            DispatcherServletAutoConfiguration.class,
            WebMvcAutoConfiguration.class,
            HttpMessageConvertersAutoConfiguration.class,
            ThymeleafAutoConfiguration.class,
            SessionAutoConfiguration.class,
            SecurityFilterAutoConfiguration.class
    })
    @EnableSpringHttpSession
    @Import({SessionConfig.class, OpenframeRedisKeyConfiguration.class, PasswordLoginFilterChainTest.Wiring.class,
            TenantContextFilter.class, TenantFilterConfig.class, LoginController.class})
    static class LoginPageApp {

        @Bean
        MapSessionRepository sessionRepository() {
            return new MapSessionRepository(SESSIONS);
        }
    }
}
