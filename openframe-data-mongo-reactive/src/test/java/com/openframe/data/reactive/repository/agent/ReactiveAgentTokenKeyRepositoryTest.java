package com.openframe.data.reactive.repository.agent;

import com.openframe.data.document.agent.AgentTokenKey;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.data.repository.query.parser.PartTree;

import java.lang.reflect.Method;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class ReactiveAgentTokenKeyRepositoryTest {

    @ParameterizedTest
    @MethodSource("declaredQueries")
    void declaredQuery_itsName_readsAsAQueryOverTheDocument(String queryName) {
        // setup

        // execution
        PartTree query = new PartTree(queryName, AgentTokenKey.class);

        // verifications
        assertThat(query.getParts()).isNotEmpty();
    }

    private static Stream<String> declaredQueries() {
        return Stream.of(ReactiveAgentTokenKeyRepository.class.getDeclaredMethods()).map(Method::getName);
    }
}
