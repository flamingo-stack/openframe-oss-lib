package com.openframe.api.config;

import com.netflix.graphql.dgs.context.GraphQLContextContributor;
import com.netflix.graphql.dgs.internal.DgsRequestData;
import com.netflix.graphql.dgs.internal.method.ArgumentResolver;
import com.openframe.security.authentication.AuthPrincipal;
import graphql.GraphQLContext;
import graphql.schema.DataFetchingEnvironment;
import org.springframework.core.MethodParameter;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Carries the authenticated request principal to DGS data fetchers across asynchronous execution.
 */
@Component
public class DgsAuthPrincipalArgumentResolver implements ArgumentResolver, GraphQLContextContributor {

    private static final Object AUTH_PRINCIPAL_KEY = new Object();

    @Override
    public void contribute(GraphQLContext.Builder context, Map<String, ?> extensions, DgsRequestData requestData) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwtAuth) {
            context.put(AUTH_PRINCIPAL_KEY, AuthPrincipal.fromJwt(jwtAuth.getToken()));
        }
    }

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.hasParameterAnnotation(AuthenticationPrincipal.class)
                && AuthPrincipal.class.isAssignableFrom(parameter.getParameterType());
    }

    @Override
    public Object resolveArgument(MethodParameter parameter, DataFetchingEnvironment dfe) {
        return dfe.getGraphQlContext().get(AUTH_PRINCIPAL_KEY);
    }
}
