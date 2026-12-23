package com.openframe.data.model;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ClientOwnerScopeThreeArgumentAllowsRemovedTest {

    private static final List<Class<?>> DEVICE_CUSTOMER_AND_DATE = List.of(String.class, String.class, Instant.class);

    @Test
    void allows_ownerGivenWithoutItsPerson_noSuchMethodSoNoCallerCanSkipThePersonBranch() {
        // setup
        Method[] methods = ClientOwnerScope.class.getMethods();

        // execution
        List<List<Class<?>>> allowsSignatures = Arrays.stream(methods)
                .filter(method -> method.getName().equals("allows"))
                .map(method -> List.of(method.getParameterTypes()))
                .toList();

        // verifications
        assertThat(allowsSignatures).isNotEmpty().doesNotContain(DEVICE_CUSTOMER_AND_DATE);
    }
}
