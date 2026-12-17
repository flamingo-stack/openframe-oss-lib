package com.openframe.external.security;

import lombok.experimental.UtilityClass;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/** The paths only an API key may call: the REST API and the tool passthrough; the OpenAPI docs stay open. */
@UtilityClass
class ExternalApiPaths {

    static final RequestMatcher KEY_ONLY = new OrRequestMatcher(
            PathPatternRequestMatcher.withDefaults().matcher("/api/**"),
            PathPatternRequestMatcher.withDefaults().matcher("/tools/**"));
}
