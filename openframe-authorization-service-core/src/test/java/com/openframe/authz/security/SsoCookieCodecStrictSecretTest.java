package com.openframe.authz.security;

import com.openframe.authz.support.SsoTestFixtures;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

import static com.openframe.authz.support.SsoTestFixtures.inTenMinutes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Criteria 1, 3 and 5 of CU-17tkuw6g458. */
class SsoCookieCodecStrictSecretTest {

    private static final String STRICT_ON = "openframe.security.strict-secrets.enabled=true";
    private static final String STRICT_OFF = "openframe.security.strict-secrets.enabled=false";
    private static final String SECRET = "openframe.sso.registration-cookie.secret=";
    private static final long EXP = inTenMinutes();

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(ObjectMapper.class, SsoTestFixtures::objectMapper)
            .withUserConfiguration(SsoCookieCodec.class);

    @Test
    void strictOn_secretNotSet_contextFails() {
        runner.withPropertyValues(STRICT_ON)
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void strictOn_blankSecret_contextFails() {
        runner.withPropertyValues(STRICT_ON, SECRET + "   ")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void strictOn_defaultSecret_contextFails() {
        runner.withPropertyValues(STRICT_ON, SECRET + "change-me-in-config")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void strictOn_31ByteSecret_contextFails() {
        runner.withPropertyValues(STRICT_ON, SECRET + "a".repeat(31))
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void strictOn_32SpacesSecret_isRefused() {
        SsoCookieCodec codec = new SsoCookieCodec(SsoTestFixtures.objectMapper());
        ReflectionTestUtils.setField(codec, "strictSecrets", true);
        ReflectionTestUtils.setField(codec, "hmacSecret", " ".repeat(32));

        assertThatThrownBy(codec::requireRealSecret).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void strictOn_32ByteSecret_contextStartsAndRoundTrips() {
        runner.withPropertyValues(STRICT_ON, SECRET + "a".repeat(32))
                .run(SsoCookieCodecStrictSecretTest::assertStartsAndRoundTrips);
    }

    @Test
    void strictOn_16CyrillicChars_countsUtf8Bytes_starts() {
        runner.withPropertyValues(STRICT_ON, SECRET + "ж".repeat(16))
                .run(SsoCookieCodecStrictSecretTest::assertStartsAndRoundTrips);
    }

    @Test
    void strictOn_failure_errorCarriesNoSecret() {
        String secret = "short-secret-xyz";

        runner.withPropertyValues(STRICT_ON, SECRET + secret)
                .run(context -> {
                    assertThat(context).hasFailed();
                    for (Throwable t = context.getStartupFailure(); t != null; t = t.getCause()) {
                        assertThat(String.valueOf(t.getMessage())).doesNotContain(secret);
                    }
                });
    }

    @Test
    void strictOff_secretNotSet_startsWithLegacyDefault() {
        runner.withPropertyValues(STRICT_OFF)
                .run(context -> {
                    assertStartsAndRoundTrips(context);
                    String legacy = SsoTestFixtures.cookieCodec("change-me-in-config").encodeLogin(login());
                    assertThat(context.getBean(SsoCookieCodec.class).decodeLogin(legacy)).contains(login());
                });
    }

    private static void assertStartsAndRoundTrips(AssertableApplicationContext context) {
        assertThat(context).hasNotFailed();
        SsoCookieCodec codec = context.getBean(SsoCookieCodec.class);

        assertThat(codec.decodeLogin(codec.encodeLogin(login()))).contains(login());
    }

    private static SsoLoginCookiePayload login() {
        return new SsoLoginCookiePayload("state-1", "google", "/dashboard", false, 1L, EXP);
    }

}
