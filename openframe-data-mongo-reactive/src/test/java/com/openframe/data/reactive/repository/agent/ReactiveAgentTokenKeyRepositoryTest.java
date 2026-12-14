package com.openframe.data.reactive.repository.agent;

import com.openframe.data.document.agent.AgentTokenKey;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.data.mongodb.repository.ReadPreference;
import org.springframework.data.repository.query.parser.PartTree;

import java.lang.reflect.Method;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class ReactiveAgentTokenKeyRepositoryTest {

    private static final String PRIMARY = "primary";

    @ParameterizedTest
    @MethodSource("declaredQueries")
    void declaredQuery_itsName_readsAsAQueryOverTheDocument(String queryName) {
        // setup

        // execution
        PartTree query = new PartTree(queryName, AgentTokenKey.class);

        // verifications
        assertThat(query.getParts()).isNotEmpty();
    }

    @ParameterizedTest
    @MethodSource("declaredQueryMethods")
    void declaredQuery_itsReadPreference_isThePrimary(Method query) {
        // setup

        // execution
        ReadPreference readPreference = query.getAnnotation(ReadPreference.class);

        // verifications
        assertThat(readPreference).isNotNull().extracting(ReadPreference::value).isEqualTo(PRIMARY);
    }

    private static Stream<String> declaredQueries() {
        return declaredQueryMethods().map(Method::getName);
    }

    private static Stream<Method> declaredQueryMethods() {
        return Stream.of(ReactiveAgentTokenKeyRepository.class.getDeclaredMethods());
    }
}
