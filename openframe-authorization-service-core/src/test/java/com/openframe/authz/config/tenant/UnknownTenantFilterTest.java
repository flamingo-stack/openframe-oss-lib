package com.openframe.authz.config.tenant;

import com.openframe.authz.exception.UnknownTenantException;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UnknownTenantFilterTest {

    private final UnknownTenantFilter filter = new UnknownTenantFilter();
    private final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/made-up/oauth2/jwks");
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @Test
    void shouldAnswerNotFoundWhenJwkSetEndpointWrapsUnknownTenant() throws Exception {
        FilterChain chain = (req, res) -> {
            throw new IllegalStateException("Failed to select the JWK(s)", new UnknownTenantException("made-up"));
        };

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(404);
    }

    @Test
    void shouldRethrowOtherFailures() {
        FilterChain chain = (req, res) -> {
            throw new IllegalStateException("boom");
        };

        assertThatThrownBy(() -> filter.doFilter(request, response, chain)).hasMessage("boom");
    }

    @Test
    void shouldPassThroughWhenNothingFails() throws Exception {
        filter.doFilter(request, response, (req, res) -> ((MockHttpServletResponse) res).setStatus(200));

        assertThat(response.getStatus()).isEqualTo(200);
    }
}
