package com.openframe.security.oauth.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ConditionalOnProperty(
        name = {"openframe.gateway.oauth.enable", "openframe.features.client-sign-in.enabled"},
        havingValue = "true")
public @interface ConditionalOnPersonAuth {
}
