package com.openframe.api.schema;

import graphql.language.AstPrinter;
import graphql.language.InputObjectTypeDefinition;
import graphql.language.InputValueDefinition;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class ScriptExecutionFilterSchemaTest {

    private static TypeDefinitionRegistry registry;

    @BeforeAll
    static void parseSchema() throws Exception {
        registry = new SchemaParser().parse(read("schema/script-execution.graphqls"));
    }

    @Test
    void scriptExecutionFilterInput_declaresExecutionIdsAsOptionalStringList() {
        // setup
        String typeName = "ScriptExecutionFilterInput";

        // execution
        InputObjectTypeDefinition input = registry.getType(typeName, InputObjectTypeDefinition.class).orElseThrow();

        // verifications
        assertThat(input.getInputValueDefinitions())
                .extracting(InputValueDefinition::getName, value -> AstPrinter.printAst(value.getType()))
                .contains(tuple("executionIds", "[String!]"));
    }

    private static String read(String path) throws Exception {
        try (InputStream in = ScriptExecutionFilterSchemaTest.class.getClassLoader().getResourceAsStream(path)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
