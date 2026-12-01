package com.openframe.authz.config;

import org.springframework.security.config.annotation.web.builders.HttpSecurity;

/**
 * Lets an application add to the library's authorization-server security chain (the OAuth endpoints) instead of
 * declaring a second chain for the same endpoints. A second chain runs ahead of this one and silently keeps its
 * own copy of every endpoint setting, so a fix made here would never reach it.
 * <p>
 * Applied in {@link org.springframework.core.annotation.Order} order, after the library's own settings and
 * before the chain is built. Deliberately not a {@code Customizer<HttpSecurity>} bean: Spring Security applies
 * those to every chain, including the login chain.
 */
@FunctionalInterface
public interface AuthorizationServerChainCustomizer {

    void customize(HttpSecurity http);
}
